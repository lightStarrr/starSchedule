package com.star.schedule.integration.wakeup

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri
import kotlinx.coroutines.delay

object WakeUpSupport {
    const val PROXY_PACKAGE = "com.suda.yzune.wakeupschedule"
    const val PROXY_AUTHORITY = "$PROXY_PACKAGE.provider"
    private const val PROXY_VERSION_CODE = 999999L
    private const val PROXY_VERSION_NAME = "99.99.99"
    private val PROBE_URI = "content://$PROXY_AUTHORITY/star_probe".toUri()
    private val PROBE_COLD_URI = "content://$PROXY_AUTHORITY/star_probe/cold".toUri()
    private val LEGACY_HAS_INIT_URI = "content://$PROXY_AUTHORITY/has_init".toUri()

    fun isColorOs(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        if (manufacturer in COLOR_OS_BRANDS || brand in COLOR_OS_BRANDS) return true
        return runCatching {
            val properties = Class.forName("android.os.SystemProperties")
            val get = properties.getMethod("get", String::class.java)
            (get.invoke(null, "ro.build.version.opporom") as? String).orEmpty().isNotBlank()
        }.getOrDefault(false)
    }

    /**
     * 通过向模拟程序发起实际探测请求判定当前状态，不再依赖 PackageManager.checkSignatures()。
     * [verifyAssociatedLaunch] 为 true 时执行冷启动探测（运行中返回 retry 并自退出后重探），
     * 用于顺带检测关联启动是否放行。必须在后台 IO 线程调用。
     */
    suspend fun inspectProxyState(
        context: Context,
        verifyAssociatedLaunch: Boolean = false,
    ): WakeUpProxyState {
        val packageInfo = findProxyPackageInfo(context)
            ?: return WakeUpProxyState.NotInstalled
        val looksLikeProxy = looksLikeOurProxyPackage(context, packageInfo)
        return if (verifyAssociatedLaunch) {
            WakeUpProxyProbeParser.inspectWithColdStartVerification(
                packageInstalled = true,
                looksLikeOurProxyPackage = looksLikeProxy,
                probeCold = { probeProxy(context, coldOnly = true) },
                probeNormal = { probeProxy(context, coldOnly = false) },
                probeLegacyHasInit = { probeLegacyHasInit(context) },
                delayMs = { delay(it) },
            )
        } else {
            val reply = probeProxy(context, coldOnly = false)
            WakeUpProxyProbeParser.resolveQuickState(
                packageInstalled = true,
                looksLikeOurProxyPackage = looksLikeProxy,
                probeReply = reply,
                legacyHasInitResponded = reply == null && looksLikeProxy && probeLegacyHasInit(context),
            )
        }
    }

    fun probeProxy(context: Context, coldOnly: Boolean = false): WakeUpProxyProbeReply? {
        val uri = if (coldOnly) PROBE_COLD_URI else PROBE_URI
        val resolver = context.contentResolver
        // 必须使用 unstable 客户端：冷启动检测会让远端进程在返回 retry 后自退出，
        // 普通稳定客户端会导致系统把调用方（星课表）连带杀掉。
        val client = runCatching {
            resolver.acquireUnstableContentProviderClient(PROXY_AUTHORITY)
        }.getOrNull() ?: return null
        return try {
            client.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val dataColumn = cursor.getColumnIndex("data")
                if (dataColumn < 0) return null
                WakeUpProxyProbeParser.parse(cursor.getString(dataColumn))
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { client.close() }
        }
    }

    private fun probeLegacyHasInit(context: Context): Boolean {
        val client = runCatching {
            context.contentResolver.acquireUnstableContentProviderClient(PROXY_AUTHORITY)
        }.getOrNull() ?: return false
        return try {
            client.query(LEGACY_HAS_INIT_URI, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return false
                val codeColumn = cursor.getColumnIndex("code")
                val dataColumn = cursor.getColumnIndex("data")
                codeColumn >= 0 &&
                    dataColumn >= 0 &&
                    cursor.getInt(codeColumn) == 0 &&
                    !cursor.getString(dataColumn).isNullOrBlank()
            } ?: false
        } catch (_: Exception) {
            false
        } finally {
            runCatching { client.close() }
        }
    }

    private fun findProxyPackageInfo(context: Context): PackageInfo? = try {
        context.packageManager.getPackageInfo(
            PROXY_PACKAGE,
            PackageManager.PackageInfoFlags.of(0),
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun looksLikeOurProxyPackage(context: Context, info: PackageInfo): Boolean {
        val providerAvailable =
            context.packageManager.resolveContentProvider(PROXY_AUTHORITY, 0) != null
        return providerAvailable &&
            info.longVersionCode == PROXY_VERSION_CODE &&
            info.versionName == PROXY_VERSION_NAME
    }

    private val COLOR_OS_BRANDS = setOf("oppo", "realme", "oneplus")
}
