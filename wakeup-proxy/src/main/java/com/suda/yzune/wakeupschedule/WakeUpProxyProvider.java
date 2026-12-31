package com.suda.yzune.wakeupschedule;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class WakeUpProxyProvider extends ContentProvider {
    public static final int PROXY_VERSION = 2;

    private static final String TAG = "WakeUpProxyProvider";
    private static final String SOURCE_AUTHORITY = "com.star.schedule.export";
    private static final String[] COLUMNS = {"code", "data"};
    private static final long CACHE_TTL_MS = 500L;
    private static final long SOURCE_TIMEOUT_MS = 400L;
    private static final long PING_TIMEOUT_MS = 500L;
    private static final long COLD_START_WINDOW_MS = 3_000L;
    private static final long RETRY_EXIT_DELAY_MS = 150L;
    private static final int MAX_SNAPSHOTS = 16;
    private static final int MAX_SOURCE_THREADS = 4;
    private static final int MAX_SOURCE_QUEUE = 16;
    private static final Uri REFRESH_URI =
            Uri.parse("content://com.suda.yzune.wakeupschedule.provider/refresh");
    private static final Uri SOURCE_PING_URI =
            Uri.parse("content://" + SOURCE_AUTHORITY + "/ping");

    // 用来区分本次探测是「刚被冷启动唤醒」还是「进程原本就在运行」，辅助主应用校验关联启动是否生效。
    private static final long PROCESS_CREATED_AT_MS = SystemClock.elapsedRealtime();
    private static final AtomicBoolean PROCESS_WARMED = new AtomicBoolean(false);
    private static final AtomicBoolean EXIT_SCHEDULED = new AtomicBoolean(false);

    // ponytail: a small process-local snapshot is enough; persistence would make stale data harder to reason about.
    private static final ConcurrentHashMap<String, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    private static final ExecutorService SOURCE_EXECUTOR = createSourceExecutor();

    private static ExecutorService createSourceExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                MAX_SOURCE_THREADS,
                MAX_SOURCE_THREADS,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_SOURCE_QUEUE),
                new ThreadFactory() {
                    private final AtomicInteger nextId = new AtomicInteger();

                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(
                                runnable, "wakeup-source-" + nextId.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    public static void markProcessWarmed() {
        PROCESS_WARMED.set(true);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        List<String> segments = uri.getPathSegments();
        String path = segments.isEmpty() ? "" : segments.get(0);
        if ("star_probe".equals(path)) {
            boolean coldOnly = segments.size() > 1 && "cold".equals(segments.get(1));
            return handleProbe(coldOnly);
        }
        PROCESS_WARMED.set(true);
        if ("refresh".equals(path)) {
            return null;
        }
        if (!isSupported(path)) {
            return null;
        }

        long startedAt = SystemClock.elapsedRealtime();
        String key = cacheKey(uri, path);
        Snapshot cached = SNAPSHOTS.get(key);
        long now = SystemClock.elapsedRealtime();
        if (cached != null && now - cached.createdAtMs <= CACHE_TTL_MS) {
            Log.d(TAG, "缓存命中 path=" + uri.getPath() + " jsonLength="
                    + cached.data.length() + " costMs=" + (now - startedAt));
            return oneRow(cached.code, cached.data);
        }

        SourceResponse response = readSourceWithRetry(uri, path);
        if (response.isUsable(path)) {
            Snapshot fresh = new Snapshot(response.code, response.data,
                    SystemClock.elapsedRealtime());
            putBoundedSnapshot(key, fresh);
            long cost = SystemClock.elapsedRealtime() - startedAt;
            Log.d(TAG, "实时取源成功 path=" + uri.getPath() + " jsonLength="
                    + response.data.length() + " costMs=" + cost);
            return oneRow(fresh.code, fresh.data);
        }

        if (cached != null) {
            Log.w(TAG, "实时取源失败，回退快照 path=" + uri.getPath() + " reason="
                    + response.reason + " jsonLength=" + cached.data.length()
                    + " costMs=" + (SystemClock.elapsedRealtime() - startedAt));
            return oneRow(cached.code, cached.data);
        }

        Log.w(TAG, "实时取源失败，无可用快照 path=" + uri.getPath() + " reason="
                + response.reason + " costMs=" + (SystemClock.elapsedRealtime() - startedAt));
        return fallback(path);
    }

    private Cursor handleProbe(boolean coldOnly) {
        boolean firstRequest = !PROCESS_WARMED.getAndSet(true);
        boolean coldStart = firstRequest
                && (SystemClock.elapsedRealtime() - PROCESS_CREATED_AT_MS <= COLD_START_WINDOW_MS);
        if (coldOnly && !coldStart) {
            Log.d(TAG, "冷启动探测命中运行中进程，返回 retry 并准备退出进程");
            scheduleProcessExit();
            return oneRow(0, buildProbeJson("retry", false, "unknown"));
        }
        String sourceStatus = probeSourceAccess();
        Log.d(TAG, "探活响应 coldOnly=" + coldOnly + " coldStart=" + coldStart
                + " version=" + PROXY_VERSION + " sourceStatus=" + sourceStatus);
        return oneRow(0, buildProbeJson("ok", coldStart, sourceStatus));
    }

    private String probeSourceAccess() {
        CancellationSignal cancellation = new CancellationSignal();
        Future<String> future;
        try {
            future = SOURCE_EXECUTOR.submit(() -> probeSourceOnce(cancellation));
        } catch (RejectedExecutionException error) {
            return "unreachable";
        }
        try {
            return future.get(PING_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException error) {
            cancellation.cancel();
            future.cancel(true);
            return "unreachable";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            cancellation.cancel();
            future.cancel(true);
            return "unreachable";
        } catch (CancellationException error) {
            return "unreachable";
        } catch (ExecutionException error) {
            if (error.getCause() instanceof SecurityException) {
                return "permission_denied";
            }
            return "unreachable";
        }
    }

    private String probeSourceOnce(CancellationSignal cancellation) {
        Context context = getContext();
        if (context == null) {
            return "unreachable";
        }
        ContentResolver resolver = context.getContentResolver();
        try (Cursor source = resolver.query(
                SOURCE_PING_URI, null, null, null, null, cancellation)) {
            if (source == null || !source.moveToFirst()) {
                return "unreachable";
            }
            int codeColumn = source.getColumnIndex("code");
            int dataColumn = source.getColumnIndex("data");
            if (codeColumn < 0 || dataColumn < 0) {
                return "unreachable";
            }
            int code = source.getInt(codeColumn);
            String data = source.getString(dataColumn);
            if (code == 0 && data != null && data.contains("\"ok\":true")) {
                return "ok";
            }
            return "unreachable";
        } catch (SecurityException error) {
            return "permission_denied";
        } catch (Exception error) {
            Log.w(TAG, "反查主应用 ping 失败", error);
            return "unreachable";
        }
    }

    private static void scheduleProcessExit() {
        if (!EXIT_SCHEDULED.compareAndSet(false, true)) {
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(
                () -> Process.killProcess(Process.myPid()),
                RETRY_EXIT_DELAY_MS
        );
    }

    private static String buildProbeJson(String status, boolean coldStart, String sourceStatus) {
        return "{\"status\":\"" + status
                + "\",\"proxyVersion\":" + PROXY_VERSION
                + ",\"coldStart\":" + coldStart
                + ",\"sourceStatus\":\"" + sourceStatus + "\"}";
    }

    private SourceResponse readSourceWithRetry(Uri uri, String path) {
        Uri sourceUri = uri.buildUpon().authority(SOURCE_AUTHORITY).build();
        SourceResponse last = SourceResponse.failure("未执行");
        for (int attempt = 1; attempt <= 2; attempt++) {
            CancellationSignal cancellation = new CancellationSignal();
            Future<SourceResponse> future;
            try {
                future = SOURCE_EXECUTOR.submit(
                        () -> readSourceOnce(sourceUri, cancellation));
            } catch (RejectedExecutionException error) {
                last = SourceResponse.failure("查询队列已满");
                Log.w(TAG, "源查询队列已满 path=" + uri.getPath() + " attempt=" + attempt);
                break;
            }
            try {
                SourceResponse response = future.get(SOURCE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                if (response.isUsable(path)) {
                    return response;
                }
                last = response;
                Log.w(TAG, "源返回不可用 path=" + uri.getPath() + " attempt=" + attempt
                        + " reason=" + response.reason + " jsonLength="
                        + (response.data == null ? 0 : response.data.length()));
            } catch (TimeoutException error) {
                cancellation.cancel();
                future.cancel(true);
                last = SourceResponse.failure("超时");
                Log.w(TAG, "源查询超时 path=" + uri.getPath() + " attempt=" + attempt);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                cancellation.cancel();
                future.cancel(true);
                return SourceResponse.failure("线程中断");
            } catch (CancellationException error) {
                last = SourceResponse.failure("已取消");
            } catch (ExecutionException error) {
                last = SourceResponse.failure(error.getCause() == null
                        ? "执行失败" : String.valueOf(error.getCause().getMessage()));
                Log.w(TAG, "源查询异常 path=" + uri.getPath() + " attempt=" + attempt,
                        error.getCause());
            }
        }
        return last;
    }

    private SourceResponse readSourceOnce(Uri sourceUri, CancellationSignal cancellation)
            throws Exception {
        Context context = getContext();
        if (context == null) {
            return SourceResponse.failure("Provider 上下文为空");
        }
        ContentResolver resolver = context.getContentResolver();
        try (Cursor source = resolver.query(sourceUri, null, null, null, null, cancellation)) {
            if (source == null || !source.moveToFirst()) {
                return SourceResponse.failure("源 Cursor 为空");
            }
            int codeColumn = source.getColumnIndex("code");
            int dataColumn = source.getColumnIndex("data");
            if (codeColumn < 0 || dataColumn < 0) {
                return SourceResponse.failure("源 Cursor 缺少字段");
            }
            String data = source.getString(dataColumn);
            if (data == null || data.trim().isEmpty()) {
                return SourceResponse.failure("源 data 为空");
            }
            return new SourceResponse(source.getInt(codeColumn), data, "");
        }
    }

    private static void putBoundedSnapshot(String key, Snapshot snapshot) {
        SNAPSHOTS.put(key, snapshot);
        if (SNAPSHOTS.size() <= MAX_SNAPSHOTS) {
            return;
        }
        String oldestKey = null;
        long oldestTime = Long.MAX_VALUE;
        for (Map.Entry<String, Snapshot> entry : SNAPSHOTS.entrySet()) {
            long createdAt = entry.getValue().createdAtMs;
            if (createdAt < oldestTime) {
                oldestTime = createdAt;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) {
            SNAPSHOTS.remove(oldestKey);
        }
    }

    private static String cacheKey(Uri uri, String path) {
        if (!("course_list".equals(path) || "next_course_list".equals(path))) {
            return path;
        }
        List<String> segments = uri.getPathSegments();
        if (segments.size() > 1) {
            String suffix = segments.get(segments.size() - 1);
            if (isValidDateSuffix(suffix)) {
                return path + "|" + suffix;
            }
        }
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        return path + "|" + ("next_course_list".equals(path)
                ? today.plusDays(1) : today);
    }

    private static boolean isValidDateSuffix(String suffix) {
        int len = suffix.length();
        if (len != 8 && len != 10 && len != 13) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isSupported(String path) {
        return "has_init".equals(path)
                || "show_table_id".equals(path)
                || "table_list".equals(path)
                || "course_list".equals(path)
                || "next_course_list".equals(path);
    }

    private static Cursor fallback(String path) {
        switch (path) {
            case "has_init":
                return oneRow(0, "{\"has_init\":true}");
            case "show_table_id":
                return oneRow(0, "{\"table_id\":1}");
            case "table_list":
                return oneRow(0, "[{\"id\":1,\"tableName\":\"星课程表\"}]");
            case "course_list":
            case "next_course_list":
                return oneRow(0, "[]");
            default:
                return null;
        }
    }

    private static Cursor oneRow(int code, String data) {
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        cursor.addRow(new Object[]{code, data});
        return cursor;
    }

    public static void notifySystem(Context context) {
        ContentResolver resolver = context.getContentResolver();
        resolver.notifyChange(REFRESH_URI, null);
        new Handler(Looper.getMainLooper()).postDelayed(
                () -> resolver.notifyChange(REFRESH_URI, null), 1_000L);
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }

    private static final class Snapshot {
        final int code;
        final String data;
        final long createdAtMs;

        Snapshot(int code, String data, long createdAtMs) {
            this.code = code;
            this.data = data;
            this.createdAtMs = createdAtMs;
        }
    }

    private static final class SourceResponse {
        final int code;
        final String data;
        final String reason;

        SourceResponse(int code, String data, String reason) {
            this.code = code;
            this.data = data;
            this.reason = reason;
        }

        static SourceResponse failure(String reason) {
            return new SourceResponse(-1, null, reason);
        }

        boolean isUsable(String path) {
            if (code != 0 || data == null || data.trim().isEmpty()) {
                return false;
            }
            return true;
        }
    }
}
