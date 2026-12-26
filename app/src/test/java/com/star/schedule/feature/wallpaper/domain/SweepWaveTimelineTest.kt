package com.star.schedule.feature.wallpaper.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepWaveTimelineTest {

    private val samplePalette = WallpaperSweepPaletteGenerator.generate(
        wallpaper = WallpaperState.Generated(WallpaperDesign(solidArgb = 0xFF3B82F6.toInt())),
        isLightSurface = false,
    )

    @Test
    fun `front gathers during anticipation and launches across viewport until cleared`() {
        val style = SweepWaveTimeline.defaultStyle(
            type = SweepWaveType.VERTICAL,
            palette = samplePalette,
            cornerRadiusPt = 36f,
        )
        val totalDuration = SweepWaveTimeline.totalDurationSeconds(style)
        val source = SweepWaveTimeline.sourceRectFor(SweepDirection.TOP, 393f, 852f)

        val gatherProgress = (style.anticipation * 0.5f) / totalDuration
        val gatheringFront = SweepWaveTimeline.evaluateFront(
            progress = gatherProgress,
            source = source,
            width = 393f,
            height = 852f,
            style = style,
        )
        assertFalse(gatheringFront.launched)
        assertTrue(gatheringFront.gravity > 0f)
        assertTrue(gatheringFront.glow > 0f)

        val midLaunchProgress = (style.anticipation + 0.35f) / totalDuration
        val movingFront = SweepWaveTimeline.evaluateFront(
            progress = midLaunchProgress,
            source = source,
            width = 393f,
            height = 852f,
            style = style,
        )
        assertTrue(movingFront.launched)
        assertTrue(movingFront.energy > 0f)
        assertTrue(movingFront.radius > gatheringFront.radius)

        val clearedFront = SweepWaveTimeline.evaluateFront(
            progress = 0.85f,
            source = source,
            width = 393f,
            height = 852f,
            style = style,
        )
        assertTrue(clearedFront.hasCleared)
    }

    @Test
    fun `light surface adaptation softens strength blur and mutes monochrome hairline`() {
        val monoPalette = WallpaperSweepPaletteGenerator.monoPalette(isLightSurface = true)
        val darkStyle = SweepWaveTimeline.defaultStyle(
            type = SweepWaveType.VERTICAL,
            palette = monoPalette,
        )
        val lightStyle = SweepWaveTimeline.applyLightSurfaceStyle(darkStyle)

        assertEquals(darkStyle.strength * 0.6f, lightStyle.strength, 1e-4f)
        assertEquals(darkStyle.rimStrength * 0.6f, lightStyle.rimStrength, 1e-4f)
        assertEquals(darkStyle.blur * 0.35f, lightStyle.blur, 1e-4f)
        assertEquals(0f, lightStyle.hairlineOpacity, 1e-5f)
    }

    @Test
    fun `viewport scale adapts miniature preview card and full phone screen proportionally`() {
        val previewCardScale = SweepWaveTimeline.resolveViewportScale(240f, 520f)
        val fullPhoneScale = SweepWaveTimeline.resolveViewportScale(412f, 915f)

        assertTrue(previewCardScale in 0.5f..0.75f)
        assertTrue(fullPhoneScale in 0.95f..1.2f)

        val lumps = SweepWaveTimeline.evaluateRimLumps(
            timeSec = 1.2f,
            width = 393f,
            height = 852f,
            cornerRadius = 42f,
            pulse = 0.6f,
        )
        assertEquals(SweepWaveTimeline.RIM_LUMP_COUNT * 3, lumps.size)
        for (i in 0 until SweepWaveTimeline.RIM_LUMP_COUNT) {
            assertTrue("Rim lump length must be positive", lumps[i * 3 + 1] > 0f)
            assertTrue("Rim lump depth must be positive", lumps[i * 3 + 2] > 0f)
        }
    }
}
