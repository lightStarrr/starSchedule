@file:SuppressLint("RestrictedApi")

package com.star.schedule.feature.wallpaper.data

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.Score
import com.star.schedule.feature.wallpaper.domain.wallpaperSampleSize
import java.io.File
import kotlin.math.sqrt

/**
 * 从照片壁纸提取最多 [MAX_ACCENT_COLORS] 个色相拉开的高分代表色，供 Sweep 光波调色板构建多色虹彩过渡。
 * 按缓存键（如 contentHash）做进程内 LRU 缓存，同一张壁纸在设置页与主页之间切换无需重复解码量化。
 */
internal object WallpaperAccentColorExtractor {
    private const val MAX_ACCENT_COLORS = 4
    private const val SAMPLE_AREA = 112 * 112
    private val cache = LruCache<String, List<Int>>(64)

    fun peekCached(cacheKey: String): List<Int>? = cache.get(cacheKey)

    fun extract(file: File, cacheKey: String = file.absolutePath): List<Int> {
        cache.get(cacheKey)?.let { return it }
        if (!file.isFile) return emptyList()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return emptyList()

        val scale = sqrt(SAMPLE_AREA.toDouble() / (bounds.outWidth.toDouble() * bounds.outHeight))
        val sampleWidth = (bounds.outWidth * scale).toInt().coerceAtLeast(1)
        val sampleHeight = (bounds.outHeight * scale).toInt().coerceAtLeast(1)

        val source = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = wallpaperSampleSize(
                    bounds.outWidth,
                    bounds.outHeight,
                    sampleWidth,
                    sampleHeight,
                )
            },
        ) ?: return emptyList()
        val sample = Bitmap.createScaledBitmap(source, sampleWidth, sampleHeight, true)
        if (sample !== source) source.recycle()

        val pixels = IntArray(sample.width * sample.height)
        sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
        sample.recycle()

        val quantized = QuantizerCelebi.quantize(pixels, 128)
        // filter = false 保留低饱和黑白灰图像本身的代表色，交由调色板生成器识别无彩色模式。
        val scored = Score.score(quantized, MAX_ACCENT_COLORS, 0xFF4285F4.toInt(), false)
            .take(MAX_ACCENT_COLORS)
        if (scored.isNotEmpty()) {
            cache.put(cacheKey, scored)
        }
        return scored
    }
}
