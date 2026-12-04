package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.ui.geometry.Offset
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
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

    @Test
    fun `focused front point stays directly ahead of avatar and inside bottom limit`() {
        val density = 450f / 160f
        val width = 1080f
        val height = 2400f
        val cardW = 50f * density
        val cardH = 64f * density
        val edgePad = 14f * density
        val topSafe = 54f * density
        val bottomSafe = 2000f
        val avatarX = width / 2f
        val avatarY = height / 2f
        val frontOffset = 108f * density

        val front = computeFocusedFrontPoint(
            containerWidthPx = width,
            containerHeightPx = height,
            cardWidthPx = cardW,
            cardHeightPx = cardH,
            edgePaddingPx = edgePad,
            topSafeInsetPx = topSafe,
            bottomSafeLimitPx = bottomSafe,
            avatarCenterX = avatarX,
            avatarCenterY = avatarY,
            frontOffsetYPx = frontOffset,
        )
        assertEquals(0f, front.x, 0.5f)
        assertEquals(frontOffset, front.y, 0.5f)

        val tightFront = computeFocusedFrontPoint(
            containerWidthPx = width,
            containerHeightPx = height,
            cardWidthPx = cardW,
            cardHeightPx = cardH,
            edgePaddingPx = edgePad,
            topSafeInsetPx = topSafe,
            bottomSafeLimitPx = avatarY + 80f,
            avatarCenterX = avatarX,
            avatarCenterY = avatarY,
            frontOffsetYPx = frontOffset,
        )
        assertTrue(avatarY + tightFront.y + cardH / 2f <= avatarY + 80f + 0.5f)
    }

    @Test
    fun `arc surround orbit avoids bottom question area and keeps cards finite, clear, and non-overlapping`() {
        val density = 450f / 160f
        val width = 1080f
        val height = 2400f
        val cardW = 50f * density
        val cardH = 64f * density
        val edgePad = 14f * density
        val topSafe = 54f * density
        // 模拟 ask_user 弹出：角色上移且底部安全区明显收紧
        val avatarX = width / 2f
        val avatarY = height * (0.5f - 0.16f)
        val bottomSafe = height - 920f
        val clearance = 108f * density
        val baseRx = 132f * density
        val baseRy = 160f * density

        val minCenterX = edgePad + cardW / 2f
        val maxCenterX = width - edgePad - cardW / 2f
        val minCenterY = topSafe + cardH / 2f
        val maxCenterY = minOf(height - edgePad, bottomSafe) - cardH / 2f

        for (totalCount in 1..9) {
            val points = (0 until totalCount).map { index ->
                computeArcSurroundOrbitPoint(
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
                assertTrue("total=$totalCount absX=$absX", absX in (minCenterX - 0.5f)..(maxCenterX + 0.5f))
                assertTrue("total=$totalCount absY=$absY > maxCenterY=$maxCenterY", absY in (minCenterY - 0.5f)..(maxCenterY + 0.5f))
                val distFromAvatar = sqrt(point.x * point.x + point.y * point.y)
                assertTrue("total=$totalCount dist=$distFromAvatar", distFromAvatar >= clearance - 0.5f)
            }

            if (totalCount >= 2) {
                for (i in points.indices) {
                    for (j in i + 1 until points.size) {
                        val dx = points[i].x - points[j].x
                        val dy = points[i].y - points[j].y
                        val pairDist = sqrt(dx * dx + dy * dy)
                        assertTrue(
                            "total=$totalCount pair ($i, $j) too close: ${pairDist / density}dp",
                            pairDist >= 52f * density,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `avatar gaze offset tracks target direction and clamps magnitude`() {
        assertEquals(
            Offset.Zero,
            computeAvatarGazeEyeOffset(
                deltaX = 0f,
                deltaY = 0f,
                referenceDistancePx = 200f,
                maxShiftX = 22f,
                maxShiftY = 14f,
            ),
        )

        val downFront = computeAvatarGazeEyeOffset(
            deltaX = 0f,
            deltaY = 300f,
            referenceDistancePx = 200f,
            maxShiftX = 22f,
            maxShiftY = 14f,
        )
        assertEquals(0f, downFront.x, 0.001f)
        assertEquals(14f, downFront.y, 0.001f)

        val topLeft = computeAvatarGazeEyeOffset(
            deltaX = -100f,
            deltaY = -100f,
            referenceDistancePx = 200f,
            maxShiftX = 22f,
            maxShiftY = 14f,
        )
        assertTrue(topLeft.x < 0f && topLeft.y < 0f)
        assertTrue(abs(topLeft.x) <= 22f && abs(topLeft.y) <= 14f)
    }

    @Test
    fun `photo viewport rect matches center crop when uncropped and pans and zooms without distortion when cropped`() {
        val portraitUncropped = computePhotoViewportRect(
            bitmapWidth = 1080,
            bitmapHeight = 2400,
            viewportAspect = 1f,
            cropBox = null,
        )
        assertEquals(1f, portraitUncropped.zoomFactor, 0.001f)
        assertEquals(0f, portraitUncropped.normX, 0.001f)
        assertEquals(1f, portraitUncropped.normWidth, 0.001f)
        assertEquals(0.45f, portraitUncropped.normHeight, 0.001f)
        assertEquals(0.275f, portraitUncropped.normY, 0.001f)

        // 全宽横条裁剪（如 x=0, y=0.24, w=1.0, h=0.28）仍产生明显放大并聚焦在对应纵向位置
        val wideStripCrop = computePhotoViewportRect(
            bitmapWidth = 1080,
            bitmapHeight = 2400,
            viewportAspect = 1f,
            cropBox = AiNormalizedCropBox(x = 0f, y = 0.24f, width = 1f, height = 0.28f),
        )
        assertTrue("zoom=${wideStripCrop.zoomFactor}", wideStripCrop.zoomFactor >= 1.65f)
        val stripAspect = (wideStripCrop.normWidth * 1080f) / (wideStripCrop.normHeight * 2400f)
        assertEquals(1f, stripAspect, 0.002f)
        val stripCenterY = wideStripCrop.normY + wideStripCrop.normHeight / 2f
        assertEquals(0.38f, stripCenterY, 0.02f)

        // 边角小框裁剪不越界且保持方形采样比例
        val cornerCrop = computePhotoViewportRect(
            bitmapWidth = 1080,
            bitmapHeight = 2400,
            viewportAspect = 1f,
            cropBox = AiNormalizedCropBox(x = 0.72f, y = 0.82f, width = 0.28f, height = 0.18f),
        )
        assertTrue(cornerCrop.zoomFactor in 1.65f..3.20f)
        assertTrue(cornerCrop.normX >= 0f && cornerCrop.normX + cornerCrop.normWidth <= 1.0001f)
        assertTrue(cornerCrop.normY >= 0f && cornerCrop.normY + cornerCrop.normHeight <= 1.0001f)
        val cornerAspect = (cornerCrop.normWidth * 1080f) / (cornerCrop.normHeight * 2400f)
        assertEquals(1f, cornerAspect, 0.002f)
    }

    @Test
    fun `focused crop gaze offset scans across card following crop center`() {
        val base = Offset(0f, 300f)
        assertEquals(
            base,
            computeFocusedCropGazeOffset(
                baseCardOffset = base,
                cropBox = null,
                scanSpanXPx = 200f,
                scanSpanYPx = 80f,
            ),
        )

        val leftTop = computeFocusedCropGazeOffset(
            baseCardOffset = base,
            cropBox = AiNormalizedCropBox(x = 0.05f, y = 0.10f, width = 0.30f, height = 0.20f),
            scanSpanXPx = 200f,
            scanSpanYPx = 80f,
        )
        val rightBottom = computeFocusedCropGazeOffset(
            baseCardOffset = base,
            cropBox = AiNormalizedCropBox(x = 0.65f, y = 0.70f, width = 0.30f, height = 0.20f),
            scanSpanXPx = 200f,
            scanSpanYPx = 80f,
        )
        assertTrue(leftTop.x < 0f && leftTop.y < base.y)
        assertTrue(rightBottom.x > 0f && rightBottom.y > base.y)
    }

    @Test
    fun `photo reticle rect stays inset from borders and reflects wide versus tall crop proportions`() {
        val wideCrop = AiNormalizedCropBox(x = 0f, y = 0.24f, width = 1f, height = 0.22f)
        val wideViewport = computePhotoViewportRect(1080, 2400, 1f, wideCrop)
        val wideReticle = computePhotoReticleRect(1080, 2400, wideViewport, wideCrop)

        assertTrue(wideReticle.widthFraction > wideReticle.heightFraction)
        assertTrue(wideReticle.leftFraction >= 0.16f - 0.001f)
        assertTrue(wideReticle.topFraction >= 0.16f - 0.001f)
        assertTrue(wideReticle.leftFraction + wideReticle.widthFraction <= 0.84f + 0.001f)
        assertTrue(wideReticle.topFraction + wideReticle.heightFraction <= 0.84f + 0.001f)

        val tallCrop = AiNormalizedCropBox(x = 0.10f, y = 0.15f, width = 0.20f, height = 0.65f)
        val tallViewport = computePhotoViewportRect(1080, 2400, 1f, tallCrop)
        val tallReticle = computePhotoReticleRect(1080, 2400, tallViewport, tallCrop)

        assertTrue(tallReticle.heightFraction > tallReticle.widthFraction)
        assertTrue(tallReticle.leftFraction >= 0.16f - 0.001f)
        assertTrue(tallReticle.topFraction >= 0.16f - 0.001f)
        assertTrue(tallReticle.leftFraction + tallReticle.widthFraction <= 0.84f + 0.001f)
        assertTrue(tallReticle.topFraction + tallReticle.heightFraction <= 0.84f + 0.001f)

        // 顶部贴边裁剪时取景框适度上偏，但仍保留至少 16% 安全内边距不贴外边框
        val topEdgeCrop = AiNormalizedCropBox(x = 0.20f, y = 0.01f, width = 0.60f, height = 0.14f)
        val topEdgeViewport = computePhotoViewportRect(1080, 2400, 1f, topEdgeCrop)
        val topEdgeReticle = computePhotoReticleRect(1080, 2400, topEdgeViewport, topEdgeCrop)
        assertTrue(topEdgeReticle.topFraction >= 0.16f - 0.001f)
        assertTrue(
            topEdgeReticle.topFraction + topEdgeReticle.heightFraction / 2f < 0.50f,
        )
    }
}
