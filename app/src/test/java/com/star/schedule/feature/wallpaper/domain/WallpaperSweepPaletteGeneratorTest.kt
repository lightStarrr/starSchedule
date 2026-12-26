package com.star.schedule.feature.wallpaper.domain

import com.star.schedule.feature.emoji.domain.EMOJI_LAYOUT_SEED
import com.star.schedule.feature.emoji.domain.EmojiPattern
import com.star.schedule.feature.emoji.domain.EmojiWallpaperColors
import com.star.schedule.feature.emoji.domain.EmojiWallpaperSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperSweepPaletteGeneratorTest {

    @Test
    fun `photo wallpaper with multiple accents produces multi-tone non-monochrome palette`() {
        val state = WallpaperState.Ready(
            localPath = "/tmp/wallpaper.jpg",
            contentHash = "a".repeat(64),
            seedArgb = 0xFF1E66F5.toInt(),
        )
        val accents = listOf(
            0xFF1E66F5.toInt(),
            0xFFFE640B.toInt(),
            0xFF8839EF.toInt(),
        )

        val darkPalette = WallpaperSweepPaletteGenerator.generate(
            wallpaper = state,
            isLightSurface = false,
            accentColorsArgb = accents,
        )
        val lightPalette = WallpaperSweepPaletteGenerator.generate(
            wallpaper = state,
            isLightSurface = true,
            accentColorsArgb = accents,
        )

        assertFalse(darkPalette.isMonochrome)
        assertEquals(7, darkPalette.colors.size)
        assertTrue(
            "Ahead color on dark surface should be brighter than trailing behind color",
            srgbRelativeLuminance(darkPalette.ahead.toArgb()) >
                srgbRelativeLuminance(darkPalette.behind.toArgb()),
        )
        assertTrue(
            "Ahead color on light surface should avoid milky near-white tint compared to dark surface",
            srgbRelativeLuminance(lightPalette.ahead.toArgb()) <
                srgbRelativeLuminance(darkPalette.ahead.toArgb()),
        )
    }

    @Test
    fun `achromatic solid wallpaper switches to monochrome glass palette`() {
        val neutralSolid = WallpaperState.Generated(
            WallpaperDesign(solidArgb = 0xFF2B2D30.toInt()),
        )

        val palette = WallpaperSweepPaletteGenerator.generate(
            wallpaper = neutralSolid,
            isLightSurface = false,
        )

        assertTrue(palette.isMonochrome)
        assertEquals(7, palette.colors.size)
    }

    @Test
    fun `emoji wallpaper and default none state derive distinct valid palettes`() {
        val emojiState = WallpaperState.Generated(
            WallpaperDesign(
                emoji = EmojiWallpaperSpec(
                    emojis = listOf("🌟", "🌙"),
                    pattern = EmojiPattern.SCATTER,
                    scale = 0.5f,
                    colors = EmojiWallpaperColors(
                        backgroundArgb = 0xFF1E3A5F.toInt(),
                        emojiArgb = 0xFFFFD166.toInt(),
                        seedArgb = 0xFF2E6F95.toInt(),
                    ),
                    seed = EMOJI_LAYOUT_SEED,
                ),
            ),
        )

        val emojiPalette = WallpaperSweepPaletteGenerator.generate(
            wallpaper = emojiState,
            isLightSurface = false,
        )
        val defaultPalette = WallpaperSweepPaletteGenerator.generate(
            wallpaper = WallpaperState.None,
            isLightSurface = true,
            fallbackThemeColorsArgb = listOf(0xFF2E7D32.toInt(), 0xFF00897B.toInt()),
        )

        assertFalse(emojiPalette.isMonochrome)
        assertFalse(defaultPalette.isMonochrome)
        assertNotEquals(emojiPalette.ahead, defaultPalette.ahead)
    }

    @Test
    fun `srgbToOklab maps black and white endpoints accurately`() {
        val black = WallpaperSweepPaletteGenerator.srgbToOklab(SweepRgb(0, 0, 0))
        val white = WallpaperSweepPaletteGenerator.srgbToOklab(SweepRgb(255, 255, 255))

        assertEquals(0f, black.l, 1e-4f)
        assertEquals(0f, black.a, 1e-4f)
        assertEquals(0f, black.b, 1e-4f)

        assertEquals(1f, white.l, 1e-3f)
        assertEquals(0f, white.a, 1e-3f)
        assertEquals(0f, white.b, 1e-3f)
    }
}
