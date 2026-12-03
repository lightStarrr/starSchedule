package com.star.schedule.feature.importing.ai.presentation.components

import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingSurroundOrbitTest {

    @Test
    fun `surround orbit keeps all cards finite, inside safe bounds, and clear of avatar and neighbors`() {
        val density = 450f / 160f
        val width = 1080f
        val height = 2400f
        val cardW = 54f * density
        val cardH = 54f * density
        val edgePad = 14f * density
        val topSafe = 54f * density
        val bottomSafe = 810f * density
        val avatarX = width / 2f
        val avatarY = height / 2f
        val clearance = 108f * density
        val baseRx = 132f * density
        val baseRy = 160f * density

        val minCenterX = edgePad + cardW / 2f
        val maxCenterX = width - edgePad - cardW / 2f
        val minCenterY = topSafe + cardH / 2f
        val maxCenterY = minOf(height - edgePad, bottomSafe) - cardH / 2f

        for (totalCount in 1..10) {
            val points = (0 until totalCount).map { index ->
                computeSurroundOrbitPoint(
                    index = index,
                    totalCount = totalCount,
                    containerWidthPx = width,
                    containerHeightPx = height,
                    cardWidthPx = cardW,
                    cardHeightPx = cardH,
                    edgePaddingPx = edgePad,
                    topSafeInsetPx = topSafe,
                    bottomSafeLimitPx = bottomSafe,
                    avatarCenterX = avatarX,
                    avatarCenterY = avatarY,
                    clearanceRadiusPx = clearance,
                    baseRxPx = baseRx,
                    baseRyPx = baseRy,
                )
            }

            points.forEach { point ->
                assertTrue(point.x.isFinite() && point.y.isFinite())
                val absX = avatarX + point.x
                val absY = avatarY + point.y
                assertTrue(
                    "total=$totalCount absX=$absX out of [$minCenterX, $maxCenterX]",
                    absX >= minCenterX - 0.5f && absX <= maxCenterX + 0.5f,
                )
                assertTrue(
                    "total=$totalCount absY=$absY out of [$minCenterY, $maxCenterY]",
                    absY >= minCenterY - 0.5f && absY <= maxCenterY + 0.5f,
                )
                val distFromAvatar = sqrt(point.x * point.x + point.y * point.y)
                assertTrue(
                    "total=$totalCount distFromAvatar=$distFromAvatar < clearance=$clearance",
                    distFromAvatar >= clearance - 0.5f,
                )
            }

            if (totalCount >= 2) {
                for (i in points.indices) {
                    for (j in i + 1 until points.size) {
                        val dx = points[i].x - points[j].x
                        val dy = points[i].y - points[j].y
                        val pairDist = sqrt(dx * dx + dy * dy)
                        assertTrue(
                            "total=$totalCount pair ($i, $j) too close: ${pairDist / density}dp",
                            pairDist >= 55f * density,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `input orbit slots keep all 9 items inside 384dp bounds, clear of avatar, and well separated`() {
        val widthDp = 384f
        val heightDp = 853.33f
        val cardWDp = 54f
        val cardHDp = 64f
        val edgePadDp = 14f
        val topSafeDp = 54f
        val bottomSafeDp = 416f
        val avatarXDp = widthDp / 2f
        val avatarYDp = 362f
        val clearanceDp = 72f

        val minCenterX = edgePadDp + cardWDp / 2f
        val maxCenterX = widthDp - edgePadDp - cardWDp / 2f
        val minCenterY = topSafeDp + cardHDp / 2f
        val maxCenterY = minOf(heightDp - edgePadDp, bottomSafeDp) - cardHDp / 2f

        val settled = inputOrbitSlotOffsetsDp().map { raw ->
            settleAttachmentCoords(
                offsetX = raw.x,
                offsetY = raw.y,
                fallbackX = raw.x,
                fallbackY = raw.y,
                avatarCenterX = avatarXDp,
                avatarCenterY = avatarYDp,
                containerWidthPx = widthDp,
                containerHeightPx = heightDp,
                cardWidthPx = cardWDp,
                cardHeightPx = cardHDp,
                edgePaddingPx = edgePadDp,
                topSafeInsetPx = topSafeDp,
                bottomSafeLimitPx = bottomSafeDp,
                clearanceRadiusPx = clearanceDp,
            )
        }

        settled.forEachIndexed { idx, point ->
            val absX = avatarXDp + point.x
            val absY = avatarYDp + point.y
            assertTrue("slot=$idx absX=$absX", absX >= minCenterX - 0.5f && absX <= maxCenterX + 0.5f)
            assertTrue("slot=$idx absY=$absY", absY >= minCenterY - 0.5f && absY <= maxCenterY + 0.5f)
            val distFromAvatar = sqrt(point.x * point.x + point.y * point.y)
            assertTrue("slot=$idx dist=$distFromAvatar", distFromAvatar >= clearanceDp - 0.5f)
        }

        for (i in settled.indices) {
            for (j in i + 1 until settled.size) {
                val dx = settled[i].x - settled[j].x
                val dy = settled[i].y - settled[j].y
                val pairDist = sqrt(dx * dx + dy * dy)
                assertTrue(
                    "slots ($i, $j) too close: ${pairDist}dp",
                    pairDist >= 60f,
                )
            }
        }
    }
}
