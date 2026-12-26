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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 进程级全屏照片壁纸缓存：在主页、行高预览、设置页之间切换时直接命中，
// 避免每次进入页面都重新走磁盘 BitmapRegionDecoder 解码。按实际像素字节计容，上限约 32MB。
private val wallpaperBitmapCache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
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
        is WallpaperState.Generated -> GeneratedWallpaperBackground(state.design, modifier)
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
    val cached = remember(key) { key?.let(wallpaperBitmapCache::get) }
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
            decodeWallpaper(path, targetSize.width, targetSize.height)
                ?.also { wallpaperBitmapCache.put(key, it) }
        }
    }
    // 位图交给 Image 后会由渲染线程在后续帧继续读取，销毁时机与最后一次绘制
    // 没有先后保证。主动 recycle 会让渲染线程访问已释放的像素内存并 abort，
    // 因此这里不回收，改由 LRU 与 GC 释放。
    val displayBitmap = cached ?: bitmap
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
 * 只解码屏幕可见的那部分原图，返回与屏幕尺寸接近 1:1 的位图。
 *
 * 使用 [BitmapRegionDecoder] 而不是先整图解码再交给 Image 缩放，是为了让超大壁纸的
 * 内存占用只跟屏幕大小相关。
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
    if (regionBitmap != null) return regionBitmap

    // 区域解码失败时退回整图解码，尺寸仍受 sampleSize 约束。
    return runCatching { BitmapFactory.decodeFile(path, options) }.getOrNull()
}
