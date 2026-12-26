package com.star.schedule.feature.wallpaper.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 进程级全屏照片壁纸缓存：在主页、行高预览、设置页及 Sweep 新旧双画面过渡之间直接命中，
// 避免每次进入页面都重新走磁盘 BitmapRegionDecoder 解码，也避免新旧两张全屏壁纸互相挤出缓存。
// 解码后已按目标屏幕尺寸等比收口，单张 1080p/1.5K 全屏壁纸约 10–15MB，64MB 可稳定共存 4–6 张。
private val wallpaperBitmapCache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}

internal fun wallpaperBitmapCacheKey(
    cacheKey: String,
    targetWidth: Int,
    targetHeight: Int,
): String = "$cacheKey@${targetWidth}x$targetHeight"

internal fun peekCachedWallpaperBitmap(
    cacheKey: String,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap? {
    if (targetWidth <= 0 || targetHeight <= 0) return null
    return wallpaperBitmapCache[wallpaperBitmapCacheKey(cacheKey, targetWidth, targetHeight)]
}

/** 供无遮罩文字明暗采样复用的低分辨率区域解码（仅在主图尚未进入缓存时触发）。 */
internal fun decodeWallpaperBitmapForSampling(
    path: String,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap? = decodeWallpaper(path, targetWidth, targetHeight)

/** 预解码全屏照片壁纸并写入进程级 LRU 缓存，确保 Sweep 双画面离屏录制首帧即命中清晰壁纸。 */
internal suspend fun warmFullScreenWallpaperBitmap(
    path: String,
    cacheKey: String,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap? {
    if (targetWidth <= 0 || targetHeight <= 0) return null
    val key = wallpaperBitmapCacheKey(cacheKey, targetWidth, targetHeight)
    wallpaperBitmapCache[key]?.let { return it }
    return withContext(Dispatchers.IO) {
        wallpaperBitmapCache[key]
            ?: decodeWallpaper(path, targetWidth, targetHeight)
                ?.also { wallpaperBitmapCache.put(key, it) }
    }
}

@Composable
fun WallpaperBackground(
    state: WallpaperState,
    modifier: Modifier = Modifier,
) {
    when (state) {
        WallpaperState.None -> Unit
        is WallpaperState.Ready -> WallpaperBackground(
            path = state.localPath,
            blurRadius = 0f,
            modifier = modifier,
            cacheKey = state.contentHash,
        )
        is WallpaperState.Generated -> {
            val windowSize = LocalWindowInfo.current.containerSize
            GeneratedWallpaperBackground(
                design = state.design,
                modifier = modifier,
                preferredSizePx = windowSize.takeIf { it.width > 0 && it.height > 0 },
            )
        }
    }
}

/**
 * 按路径直接画壁纸（预览页还没写成 [WallpaperState] 时用）；
 * [blurRadius] > 0 时对整图加 RenderEffect 模糊，只供预览页实时预览——
 * 正式应用时模糊会烘焙进文件，这里永远传 0。
 */
@Composable
fun WallpaperBackground(
    path: String?,
    blurRadius: Float,
    modifier: Modifier = Modifier,
    cacheKey: String? = null,
) {
    // 首次布局前尺寸可能为 0，等待真实窗口尺寸后再解码，避免估算尺寸造成重复裁切。
    val targetSize = LocalWindowInfo.current.containerSize
    val key = if (path != null && targetSize.width > 0 && targetSize.height > 0) {
        wallpaperBitmapCacheKey(cacheKey ?: path, targetSize.width, targetSize.height)
    } else {
        null
    }
    // 直接查询 O(1) 进程缓存而不套 remember(key)，防止预热前首次组合把 null 永久固化在 remember 槽位中。
    val cached = key?.let(wallpaperBitmapCache::get)
    val bitmap by produceState<Bitmap?>(
        initialValue = cached,
        key1 = key,
        key2 = path,
    ) {
        if (key == null || path == null) {
            value = null
            return@produceState
        }
        val hit = wallpaperBitmapCache[key]
        if (hit != null) {
            value = hit
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            wallpaperBitmapCache[key]
                ?: decodeWallpaper(path, targetSize.width, targetSize.height)
                    ?.also { wallpaperBitmapCache.put(key, it) }
        }
    }
    // 位图交给 Image 后会由渲染线程在后续帧继续读取，销毁时机与最后一次绘制
    // 没有先后保证。主动 recycle 会让渲染线程访问已释放的像素内存并 abort，
    // 因此这里不回收，改由 LRU 与 GC 释放。
    val displayBitmap = cached ?: bitmap
    ReportSweepContentReady(isReady = path == null || displayBitmap != null)

    displayBitmap?.let { image ->
        val imageBitmap = remember(image) { image.asImageBitmap() }
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .fillMaxSize()
                .then(
                    if (blurRadius > 0f) {
                        Modifier.blur(blurRadius.dp, BlurredEdgeTreatment.Rectangle)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/**
 * 只解码屏幕可见的那部分原图，并将超出目标尺寸 2 倍幂余量的位图收敛至贴合屏幕尺寸。
 *
 * [BitmapFactory.Options.inSampleSize] 只能按 2 的幂降采样：当原图裁切区处于屏幕分辨率的 `1.01x–1.99x` 时，
 * 原始解码结果像素量最高可达屏幕的近 4 倍（在 1.5K 屏上单图超过 50MB，会直接触发 LRU 缓存自我驱逐）。
 * 在写入缓存前做一次等比 Cover 收口可把单图稳定控制在屏幕像素 1:1，既不损失清晰度也杜绝缓存颠簸。
 */
private fun decodeWallpaper(
    path: String,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)

    val spec = calculateWallpaperCrop(
        sourceWidth = bounds.outWidth,
        sourceHeight = bounds.outHeight,
        targetWidth = targetWidth,
        targetHeight = targetHeight,
    )
    val options = BitmapFactory.Options().apply { inSampleSize = spec.sampleSize }
    val region = Rect(spec.left, spec.top, spec.left + spec.width, spec.top + spec.height)

    val regionBitmap = runCatching {
        val decoder = BitmapRegionDecoder.newInstance(path)
        try {
            decoder.decodeRegion(region, options)
        } finally {
            decoder.recycle()
        }
    }.getOrNull()
    if (regionBitmap != null) {
        return clampDecodedCoverSize(regionBitmap, targetWidth, targetHeight)
    }

    // 区域解码失败时退回整图解码，尺寸仍受 sampleSize 与目标尺寸收口约束。
    val fullBitmap = runCatching { BitmapFactory.decodeFile(path, options) }.getOrNull()
        ?: return null
    return clampDecodedCoverSize(fullBitmap, targetWidth, targetHeight)
}

internal fun clampDecodedCoverSize(
    decoded: Bitmap,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap {
    if (targetWidth <= 0 || targetHeight <= 0 ||
        decoded.width <= 0 || decoded.height <= 0
    ) {
        return decoded
    }
    val coverScale = maxOf(
        targetWidth.toFloat() / decoded.width.toFloat(),
        targetHeight.toFloat() / decoded.height.toFloat(),
    )
    if (coverScale >= 0.9f) return decoded
    val scaledW = (decoded.width * coverScale).roundToInt().coerceAtLeast(1)
    val scaledH = (decoded.height * coverScale).roundToInt().coerceAtLeast(1)
    val scaled = runCatching {
        Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
    }.getOrNull() ?: return decoded
    if (scaled !== decoded) {
        decoded.recycle()
    }
    return scaled
}
