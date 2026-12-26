@file:SuppressLint("RestrictedApi")

package com.star.schedule.feature.wallpaper.domain

import android.annotation.SuppressLint
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeTonalSpot
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 根据目标壁纸生成一套层次分明的 Sweep 光波配色（`[deep, vivid, light, pale]` 四阶核心色 + 7 色流光环），
 * 并按目标页面表面明暗（[isLightSurface]）做光学适配：
 * - 彩色照片壁纸：融合照片多色代表簇（主色 + 副色）与 HCT 明度阶梯，保留壁纸原有的多色流光；
 * - 表情壁纸：融合种子色、背景色与表情图形双色相；
 * - 纯色壁纸：围绕目标色相构建邻近色相微棱镜阶梯；
 * - 黑白灰低饱和壁纸：自动切换为银灰玻璃质感单色光波（`mono`）；
 * - 默认无壁纸：基于当前系统动态主题色（primary / tertiary / secondary）衍生配套光波。
 */
object WallpaperSweepPaletteGenerator {

    private const val MONOCHROME_CHROMA_THRESHOLD = 8.0
    private const val DISTINCT_HUE_MIN_DEGREES = 18.0
    private const val DEFAULT_FALLBACK_SEED_ARGB = 0xFF4F6AF0.toInt()

    fun generate(
        wallpaper: WallpaperState,
        isLightSurface: Boolean,
        accentColorsArgb: List<Int> = emptyList(),
        fallbackThemeColorsArgb: List<Int> = emptyList(),
    ): SweepWavePalette = when (wallpaper) {
        WallpaperState.None -> {
            val candidates = fallbackThemeColorsArgb.ifEmpty { listOf(DEFAULT_FALLBACK_SEED_ARGB) }
            generateFromColorSeeds(
                seedsArgb = candidates,
                isLightSurface = isLightSurface,
            )
        }
        is WallpaperState.Generated -> generateForDesign(
            design = wallpaper.design,
            isLightSurface = isLightSurface,
        )
        is WallpaperState.Ready -> {
            val mergedSeeds = buildList {
                wallpaper.seedArgb?.let(::add)
                accentColorsArgb.forEach { argb ->
                    if (argb !in this) add(argb)
                }
            }.ifEmpty {
                fallbackThemeColorsArgb.ifEmpty { listOf(DEFAULT_FALLBACK_SEED_ARGB) }
            }
            generateFromColorSeeds(
                seedsArgb = mergedSeeds,
                isLightSurface = isLightSurface,
            )
        }
    }

    private fun generateForDesign(
        design: WallpaperDesign,
        isLightSurface: Boolean,
    ): SweepWavePalette {
        val solidArgb = design.solidArgb
        if (solidArgb != null) {
            return generateFromColorSeeds(
                seedsArgb = listOf(solidArgb),
                isLightSurface = isLightSurface,
            )
        }
        val emoji = design.emoji
        if (emoji != null) {
            val seeds = listOf(
                emoji.colors.seedArgb,
                emoji.colors.emojiArgb,
                emoji.colors.backgroundArgb,
            )
            return generateFromColorSeeds(
                seedsArgb = seeds,
                isLightSurface = isLightSurface,
            )
        }
        return generateFromColorSeeds(
            seedsArgb = listOf(DEFAULT_FALLBACK_SEED_ARGB),
            isLightSurface = isLightSurface,
        )
    }

    internal fun generateFromColorSeeds(
        seedsArgb: List<Int>,
        isLightSurface: Boolean,
    ): SweepWavePalette {
        val hcts = seedsArgb.map(Hct::fromInt)
        val maxChroma = hcts.maxOfOrNull { it.chroma } ?: 0.0
        if (hcts.isEmpty() || maxChroma < MONOCHROME_CHROMA_THRESHOLD) {
            return monoPalette(isLightSurface)
        }

        // 挑选最具色彩表现力的主色，再筛选色相拉开距离的副色，避免同色相近色扎堆。
        val colorfulHcts = hcts.filter { it.chroma >= MONOCHROME_CHROMA_THRESHOLD }
        val primary = colorfulHcts.first()
        val primaryHue = primary.hue

        val distinctHues = ArrayList<Hct>(4).apply {
            add(primary)
            for (candidate in colorfulHcts.drop(1)) {
                if (size >= 4) break
                val farEnough = all { existing ->
                    hueDistance(existing.hue, candidate.hue) >= DISTINCT_HUE_MIN_DEGREES
                }
                if (farEnough) add(candidate)
            }
        }

        val tonalScheme = SchemeTonalSpot(primary, false, 0.0)
        val secondaryHue = distinctHues.getOrNull(1)?.hue
            ?: wrapHue(primaryHue + 26.0)
        val tertiaryHue = distinctHues.getOrNull(2)?.hue
            ?: tonalScheme.tertiaryPalette.hue
        val fourthHue = distinctHues.getOrNull(3)?.hue
            ?: wrapHue(primaryHue - 22.0)

        val baseChroma = primary.chroma.coerceIn(36.0, 84.0)
        val secondaryChroma = (distinctHues.getOrNull(1)?.chroma ?: (baseChroma * 0.92))
            .coerceIn(34.0, 80.0)
        val tertiaryChroma = (distinctHues.getOrNull(2)?.chroma ?: (baseChroma * 0.88))
            .coerceIn(32.0, 78.0)

        // 从波尾到波前四阶：deep -> vivid -> light -> pale。
        // 浅色表面下去掉发白的 pale 粉雾，保持足够色度与中亮明度，避免在白底上形成乳白圈。
        val deep = hctRgb(
            hue = fourthHue,
            chroma = max(42.0, baseChroma * 0.86),
            tone = if (isLightSurface) 34.0 else 30.0,
        )
        val vivid = hctRgb(
            hue = primaryHue,
            chroma = max(56.0, baseChroma * 1.08),
            tone = if (isLightSurface) 54.0 else 60.0,
        )
        val light = hctRgb(
            hue = secondaryHue,
            chroma = max(46.0, secondaryChroma),
            tone = if (isLightSurface) 64.0 else 76.0,
        )
        val pale = if (isLightSurface) {
            hctRgb(
                hue = tertiaryHue,
                chroma = max(48.0, tertiaryChroma),
                tone = 68.0,
            )
        } else {
            hctRgb(
                hue = tertiaryHue,
                chroma = min(40.0, max(28.0, tertiaryChroma * 0.65)),
                tone = 90.0,
            )
        }
        val accent = hctRgb(
            hue = tertiaryHue,
            chroma = max(50.0, tertiaryChroma),
            tone = if (isLightSurface) 56.0 else 68.0,
        )

        return SweepWavePalette(
            colors = listOf(
                vivid,
                light,
                deep,
                pale,
                accent,
                mixRgb(light, pale, 0.5f),
                mixRgb(vivid, deep, 0.5f),
            ),
            ahead = pale,
            behind = deep,
            isMonochrome = false,
        )
    }

    internal fun monoPalette(isLightSurface: Boolean): SweepWavePalette =
        if (isLightSurface) {
            SweepWavePalette(
                colors = listOf(
                    SweepRgb(150, 154, 162),
                    SweepRgb(120, 124, 134),
                    SweepRgb(175, 178, 186),
                    SweepRgb(105, 109, 118),
                    SweepRgb(140, 144, 152),
                    SweepRgb(165, 168, 176),
                    SweepRgb(128, 132, 140),
                ),
                ahead = SweepRgb(175, 178, 186),
                behind = SweepRgb(100, 104, 112),
                isMonochrome = true,
            )
        } else {
            SweepWavePalette(
                colors = listOf(
                    SweepRgb(240, 240, 245),
                    SweepRgb(200, 205, 215),
                    SweepRgb(255, 255, 255),
                    SweepRgb(170, 175, 190),
                    SweepRgb(225, 228, 235),
                    SweepRgb(190, 195, 205),
                    SweepRgb(245, 245, 250),
                ),
                ahead = SweepRgb(255, 255, 255),
                behind = SweepRgb(160, 165, 180),
                isMonochrome = true,
            )
        }

    /** 将 0..255 sRGB 精确转换到 Oklab 感知均匀空间（与 Distortion Waves 渲染器同式）。 */
    fun srgbToOklab(color: SweepRgb): OklabColor {
        fun toLinear(channel: Int): Double {
            val x = channel / 255.0
            return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        val r = toLinear(color.r)
        val g = toLinear(color.g)
        val b = toLinear(color.b)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return OklabColor(
            l = (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s).toFloat(),
            a = (1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s).toFloat(),
            b = (0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s).toFloat(),
        )
    }

    private fun hctRgb(hue: Double, chroma: Double, tone: Double): SweepRgb {
        val argb = Hct.from(wrapHue(hue), chroma, tone.coerceIn(0.0, 100.0)).toInt()
        return SweepRgb.fromArgb(argb)
    }

    private fun mixRgb(a: SweepRgb, b: SweepRgb, t: Float): SweepRgb {
        val clamped = t.coerceIn(0f, 1f)
        return SweepRgb(
            r = (a.r + (b.r - a.r) * clamped).roundToInt().coerceIn(0, 255),
            g = (a.g + (b.g - a.g) * clamped).roundToInt().coerceIn(0, 255),
            b = (a.b + (b.b - a.b) * clamped).roundToInt().coerceIn(0, 255),
        )
    }

    private fun wrapHue(hue: Double): Double {
        val mod = hue % 360.0
        return if (mod < 0.0) mod + 360.0 else mod
    }

    private fun hueDistance(a: Double, b: Double): Double {
        val diff = abs(wrapHue(a) - wrapHue(b))
        return min(diff, 360.0 - diff)
    }
}
