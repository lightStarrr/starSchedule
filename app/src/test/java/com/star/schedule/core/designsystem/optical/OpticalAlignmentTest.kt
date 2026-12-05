package com.star.schedule.core.designsystem.optical

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticalAlignmentTest {

    @Test
    fun `symmetric icon keeps optical center at midpoint`() {
        val addMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.Add)
        assertEquals(0.5f, addMetrics.opticalCenterX, 0.015f)
        assertEquals(0.5f, addMetrics.opticalCenterY, 0.015f)
        assertTrue(
            "Add 图标应识别出约 20% 的外侧透明留白，实际=${addMetrics.inkLeft}",
            addMetrics.inkLeft in 0.15f..0.25f,
        )
    }

    @Test
    fun `right pointing triangle shifts optical offset forward in ltr and mirrors in rtl`() {
        val rightTriangle = ImageVector.Builder(
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = true,
        ).apply {
            addPath(
                pathData = listOf(
                    androidx.compose.ui.graphics.vector.PathNode.MoveTo(6f, 4f),
                    androidx.compose.ui.graphics.vector.PathNode.LineTo(18f, 12f),
                    androidx.compose.ui.graphics.vector.PathNode.LineTo(6f, 20f),
                    androidx.compose.ui.graphics.vector.PathNode.Close,
                ),
                fill = SolidColor(Color.Black),
            )
        }.build()

        val metrics = IconOpticalAnalyzer.analyze(rightTriangle)
        // 右指三角形底边在左，质心偏左 (< 0.5f)
        assertTrue("右指三角形光学中心 X 应小于 0.5，实际=${metrics.opticalCenterX}", metrics.opticalCenterX < 0.48f)

        val (ltrDx, ltrDy) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
            iconSizePx = 24f,
            metrics = metrics,
            isRtl = false,
        )
        assertTrue("LTR 下右指三角形应向右(+X)补偿，实际=$ltrDx", ltrDx > 0.6f)
        assertEquals(0f, ltrDy, 0.05f)

        val (rtlDx, _) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
            iconSizePx = 24f,
            metrics = metrics,
            isRtl = true,
        )
        assertEquals(-ltrDx, rtlDx, 0.001f)
    }

    @Test
    fun `material directional icons produce expected bearing and centroid traits`() {
        val playMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.PlayArrow)
        val sendMetrics = IconOpticalAnalyzer.analyze(Icons.AutoMirrored.Rounded.Send)
        val expandMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.ExpandMore)
        val chevronLeft = IconOpticalAnalyzer.analyze(Icons.Rounded.ChevronLeft)
        val chevronRight = IconOpticalAnalyzer.analyze(Icons.Rounded.ChevronRight)

        // Material Rounded PlayArrow 原生已在 24×24 画布内预向右偏移（x ≈ 8..18.14），
        // 分析器识别其融合光学中心已接近 0.50，避免二次重复右移；
        // 而 Send 占满画布（bbox 居中但左侧尾翼面积重），分析器自动给出偏左质心供右移补偿。
        assertTrue(
            "PlayArrow 原生已右偏（inkLeft > 0.30），融合质心应保持在 0.50 附近避免二次偏移，实际=${playMetrics.opticalCenterX}",
            playMetrics.inkLeft > 0.30f && playMetrics.opticalCenterX in 0.48f..0.525f,
        )
        assertTrue("Send 图标应标记 autoMirror", sendMetrics.autoMirror)
        assertTrue("Send 视觉质心应偏左，实际=${sendMetrics.opticalCenterX}", sendMetrics.opticalCenterX < 0.495f)
        assertTrue(
            "ExpandMore 左右透明留白应显著宽于紧凑图标，实际=${expandMetrics.inkLeft}",
            expandMetrics.inkLeft > 0.20f && (1f - expandMetrics.inkRight) > 0.20f,
        )
        assertEquals(1f - chevronLeft.opticalCenterX, chevronRight.opticalCenterX, 0.015f)
    }

    @Test
    fun `leading and trailing icons produce mirrored asymmetric capsule padding`() {
        val checkMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.Check)
        val sendMetrics = IconOpticalAnalyzer.analyze(Icons.AutoMirrored.Rounded.Send)

        // 前置勾胶囊（如「✓ 接受课表」）
        val leadingPad = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 16f,
            baseEndDp = 16f,
            leadingIconSizeDp = 16f,
            leadingMetrics = checkMetrics,
            startCornerRoundness = 1f,
            endCornerRoundness = 1f,
        )
        assertTrue(
            "前置图标侧内边距应明显收紧且保持正值，实际=${leadingPad.startDp}",
            leadingPad.startDp in 10f..13.5f,
        )
        assertEquals(16f, leadingPad.endDp, 0.001f)

        // 后置发送胶囊（如「发送修改 ➢」）
        val trailingPad = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 16f,
            baseEndDp = 16f,
            trailingIconSizeDp = 16f,
            trailingMetrics = sendMetrics,
            startCornerRoundness = 1f,
            endCornerRoundness = 1f,
        )
        assertEquals(16f, trailingPad.startDp, 0.001f)
        assertTrue(
            "后置图标侧内边距应向内收紧，实际=${trailingPad.endDp}",
            trailingPad.endDp in 10f..14f,
        )
    }

    @Test
    fun `wide bearing icon tightens edge padding and gap more than dense icon`() {
        val denseMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.CalendarMonth)
        val wideBearingMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.ExpandMore)

        val densePad = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 12f,
            baseEndDp = 12f,
            trailingIconSizeDp = 18f,
            trailingMetrics = denseMetrics,
        )
        val widePad = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 12f,
            baseEndDp = 12f,
            trailingIconSizeDp = 18f,
            trailingMetrics = wideBearingMetrics,
        )
        assertTrue(
            "自带 25% 透明留白的 ExpandMore 应比紧凑图标收紧更多尾边距：wide=${widePad.endDp}, dense=${densePad.endDp}",
            widePad.endDp < densePad.endDp - 1f,
        )

        val denseGap = OpticalAlignmentCalculator.resolveOpticalIconTextGapDp(
            baseGapDp = 6f,
            iconSizeDp = 18f,
            innerBearingFraction = denseMetrics.startBearingFraction(false),
        )
        val wideGap = OpticalAlignmentCalculator.resolveOpticalIconTextGapDp(
            baseGapDp = 6f,
            iconSizeDp = 18f,
            innerBearingFraction = wideBearingMetrics.startBearingFraction(false),
        )
        assertTrue("宽透明边图标的盒间净间距应自动收紧：wide=$wideGap, dense=$denseGap", wideGap < denseGap)
    }

    @Test
    fun `selection progress smoothly interpolates start padding without jump`() {
        val checkMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.Check)
        val p0 = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 14f,
            leadingIconSizeDp = 15f,
            leadingMetrics = checkMetrics,
            leadingProgress = 0f,
        )
        val pHalf = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 14f,
            leadingIconSizeDp = 15f,
            leadingMetrics = checkMetrics,
            leadingProgress = 0.5f,
        )
        val pFull = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 14f,
            leadingIconSizeDp = 15f,
            leadingMetrics = checkMetrics,
            leadingProgress = 1f,
        )

        assertEquals(14f, p0.startDp, 0.001f)
        assertTrue(pHalf.startDp < p0.startDp && pHalf.startDp > pFull.startDp)
        assertEquals((p0.startDp + pFull.startDp) * 0.5f, pHalf.startDp, 0.01f)
    }

    @Test
    fun `connected button group outer semicircle compensates pure text position`() {
        val leadingSegment = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 8f,
            baseEndDp = 8f,
            startCornerRoundness = 1f,
            endCornerRoundness = 0.25f,
        )
        val middleSegment = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 8f,
            baseEndDp = 8f,
            startCornerRoundness = 0.25f,
            endCornerRoundness = 0.25f,
        )
        val trailingSegment = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = 8f,
            baseEndDp = 8f,
            startCornerRoundness = 0.25f,
            endCornerRoundness = 1f,
        )

        assertTrue(leadingSegment.startDp > leadingSegment.endDp)
        assertEquals(middleSegment.startDp, middleSegment.endDp, 0.001f)
        assertTrue(trailingSegment.endDp > trailingSegment.startDp)
        assertEquals(leadingSegment.startDp, trailingSegment.endDp, 0.001f)
    }

    @Test
    fun `first line optical center locks icon vertically and damps extreme font scale`() {
        // 模拟 16sp 文本（3x 密度下 fontSizePx = 48px，firstBaseline = 42px，两行总高 120px）
        val iconTop = OpticalAlignmentCalculator.resolveIconTopForFirstLine(
            textTopPx = 0,
            firstBaselinePx = 42,
            fontSizePx = 48f,
            iconHeightPx = 48,
            opticalCenterY = 0.5f,
        )
        // 首行字面中心 = 42 - 0.36 * 48 = 24.72，图标顶 = 24.72 - 24 ≈ 1，稳稳锁定在第一行而非掉到 120/2 = 60px 处
        assertEquals(1, iconTop)

        // 字体缩放阻尼验证：1.0~1.3 线性，> 1.3 平滑收敛
        assertEquals(1.0f, OpticalAlignmentCalculator.resolveEffectiveFontScale(1.0f), 0.001f)
        assertEquals(1.3f, OpticalAlignmentCalculator.resolveEffectiveFontScale(1.3f), 0.001f)
        val damped = OpticalAlignmentCalculator.resolveEffectiveFontScale(1.8f)
        assertTrue("1.8x 字体缩放应平滑阻尼在 1.3..1.65 之间，实际=$damped", damped in 1.45f..1.60f)
    }

    @Test
    fun `bottom heavy icon shifts upward within safe ink bounds`() {
        val editNoteMetrics = IconOpticalAnalyzer.analyze(Icons.Rounded.EditNote)
        assertTrue(
            "EditNote 墨迹偏下半画布，光学中心 Y 应大于 0.53，实际=${editNoteMetrics.opticalCenterY}",
            editNoteMetrics.opticalCenterY > 0.53f,
        )
        val (_, editNoteDy) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
            iconSizePx = 24f,
            metrics = editNoteMetrics,
        )
        assertTrue("EditNote 在独立槽中应向上(-Y)平移，实际=$editNoteDy", editNoteDy < -0.8f)

        val bottomBar = ImageVector.Builder(
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = listOf(
                    androidx.compose.ui.graphics.vector.PathNode.MoveTo(4f, 12f),
                    androidx.compose.ui.graphics.vector.PathNode.LineTo(20f, 12f),
                    androidx.compose.ui.graphics.vector.PathNode.LineTo(20f, 20f),
                    androidx.compose.ui.graphics.vector.PathNode.LineTo(4f, 20f),
                    androidx.compose.ui.graphics.vector.PathNode.Close,
                ),
                fill = SolidColor(Color.Black),
            )
        }.build()
        val bottomMetrics = IconOpticalAnalyzer.analyze(bottomBar)
        assertTrue("下半部色块光学中心 Y 应超过 0.62，实际=${bottomMetrics.opticalCenterY}", bottomMetrics.opticalCenterY > 0.62f)
        val (_, bottomDy) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
            iconSizePx = 24f,
            metrics = bottomMetrics,
        )
        assertTrue("下半部色块在独立槽中应向上(-Y)平移超过 3px 以居中，实际=$bottomDy", bottomDy < -3f)
    }
}
