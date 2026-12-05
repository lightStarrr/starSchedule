package com.star.schedule.core.designsystem.optical

import kotlin.math.roundToInt

/**
 * 对标 Apple SF Symbols 的三档相对字号缩放规格。
 *
 * - [Small]：紧凑徽章、行内展开箭头、密集辅助标签（约 `1.12×` 字号）；
 * - [Medium]：标准按钮、可交互胶囊标签、常规图文行（默认，约 `1.25×` 字号，`14sp` 对应约 `17.5dp`）；
 * - [Large]：大号主操作按钮、菜单与列表前置图标（约 `1.45×` 字号，`14sp` 对应约 `20dp`、`16sp` 对应约 `23dp`）。
 */
enum class OpticalIconScale(val fontSizeMultiplier: Float) {
    Small(1.12f),
    Medium(1.25f),
    Large(1.45f),
}

/** 计算后的水平起始/结束内边距（单位：dp）。 */
data class HorizontalOpticalPadding(
    val startDp: Float,
    val endDp: Float,
)

/**
 * 图标文字光学对齐与动态边距补偿纯函数计算器。
 *
 * 所有方法均只依赖基础数值与 [IconOpticalMetrics]，不依赖 Android Runtime 或 Compose 状态，便于直接编写确定性单测。
 */
object OpticalAlignmentCalculator {

    /**
     * 中西文混排首行字面中心相对基线的上移系数：
     * - 西文 San Francisco / Roboto 大写字高（Cap-Height）约 `0.70em`，中心位于基线上 `0.350em`；
     * - 中文 Flyme Sans / PingFang / Noto Sans CJK 汉字字面框约 `-0.79em..+0.10em`，中心位于基线上 `0.345em`。
     */
    const val CAP_HEIGHT_CENTER_FACTOR: Float = 0.35f

    /** 图文基准净间距相对字号的比例（`14sp` 对应约 `6dp`，`16sp` 对应约 `6.7dp`）。 */
    const val BASE_ICON_TEXT_GAP_EM: Float = 0.42f

    private const val DAMPING_FONT_SCALE_THRESHOLD = 1.30f
    private const val DAMPING_FONT_SCALE_SLOPE = 0.45f
    private const val MAX_EFFECTIVE_FONT_SCALE = 1.65f
    private const val MIN_EFFECTIVE_FONT_SCALE = 0.80f

    private const val BASE_ICON_EDGE_TRIM_RATIO = 0.08f
    private const val BEARING_COMPENSATION_WEIGHT = 0.85f
    private const val CURVATURE_PADDING_TRIM_RATIO = 0.14f
    private const val CONNECTED_OUTER_ARC_TEXT_COMPENSATION_DP = 1.5f
    private const val MAX_EDGE_REDUCTION_RATIO = 0.48f
    private const val MIN_EDGE_PADDING_DP = 4f
    private const val MIN_ICON_TEXT_GAP_DP = 2f

    /**
     * 无障碍超大字号阻尼曲线：
     * `fontScale <= 1.30f` 时保持 `1:1` 跟随文字缩放；超过 `1.30f` 后平滑收敛斜率，防止图标在极端大字号下吞噬正文宽度。
     */
    fun resolveEffectiveFontScale(fontScale: Float): Float {
        val clamped = fontScale.coerceAtLeast(MIN_EFFECTIVE_FONT_SCALE)
        return if (clamped <= DAMPING_FONT_SCALE_THRESHOLD) {
            clamped
        } else {
            (DAMPING_FONT_SCALE_THRESHOLD + (clamped - DAMPING_FONT_SCALE_THRESHOLD) * DAMPING_FONT_SCALE_SLOPE)
                .coerceAtMost(MAX_EFFECTIVE_FONT_SCALE)
        }
    }

    /**
     * 根据当前文本渲染像素字号（已含 `fontScale`）与系统 `fontScale` 计算图标目标像素尺寸。
     */
    fun resolveOpticalIconSizePx(
        fontSizePx: Float,
        fontScale: Float,
        scale: OpticalIconScale = OpticalIconScale.Medium,
    ): Float {
        if (fontSizePx <= 0f) return 0f
        val safeScale = if (fontScale > 0f) fontScale else 1f
        val unscaledFontPx = fontSizePx / safeScale
        return unscaledFontPx * resolveEffectiveFontScale(safeScale) * scale.fontSizeMultiplier
    }

    /** 首行字面光学中心相对文本组件顶部的 Y 坐标（px）。 */
    fun resolveFirstLineOpticalCenterY(
        firstBaselinePx: Float,
        fontSizePx: Float,
    ): Float = firstBaselinePx - CAP_HEIGHT_CENTER_FACTOR * fontSizePx

    /**
     * 计算单行文本在固定/带留白容器内的最佳顶部 Y 坐标（px）：
     * 让首行字面光学中心落在容器垂直中点 `containerHeightPx / 2`，同时严格钳制在 `[0, containerHeightPx - textHeightPx]` 内避免上下笔画被裁切。
     */
    fun resolveSingleLineTextTopPx(
        containerHeightPx: Int,
        textHeightPx: Int,
        firstBaselinePx: Int,
        fontSizePx: Float,
    ): Int {
        if (containerHeightPx <= textHeightPx) {
            return ((containerHeightPx - textHeightPx) * 0.5f).roundToInt()
        }
        val opticalCenterInText = resolveFirstLineOpticalCenterY(
            firstBaselinePx = firstBaselinePx.toFloat(),
            fontSizePx = fontSizePx,
        )
        val idealTop = (containerHeightPx * 0.5f - opticalCenterInText).roundToInt()
        return idealTop.coerceIn(0, containerHeightPx - textHeightPx)
    }

    /**
     * 计算图标顶部 Y 坐标（px），使图标自身的 [IconOpticalMetrics.opticalCenterY] 精确对齐到文本首行字面光学中心。
     */
    fun resolveIconTopForFirstLine(
        textTopPx: Int,
        firstBaselinePx: Int,
        fontSizePx: Float,
        iconHeightPx: Int,
        opticalCenterY: Float = 0.5f,
    ): Int {
        val lineCenterY = textTopPx + resolveFirstLineOpticalCenterY(
            firstBaselinePx = firstBaselinePx.toFloat(),
            fontSizePx = fontSizePx,
        )
        return (lineCenterY - iconHeightPx * opticalCenterY).roundToInt()
    }

    /**
     * 独立图标容器（圆形按钮、饼干按钮、固定宽度图标槽）内的质心微移量（px）。
     */
    fun resolveStandaloneOpticalOffsetPx(
        iconSizePx: Float,
        metrics: IconOpticalMetrics,
        isRtl: Boolean = false,
    ): Pair<Float, Float> {
        val rawDx = (0.5f - metrics.opticalCenterX) * iconSizePx
        val dx = if (isRtl && metrics.autoMirror) -rawDx else rawDx
        val dy = (0.5f - metrics.opticalCenterY) * iconSizePx
        return dx to dy
    }

    /**
     * 动态计算图文净间距（dp）：扣除图标朝向文字一侧超出紧凑基准的内置透明留白。
     */
    fun resolveOpticalIconTextGapDp(
        baseGapDp: Float,
        iconSizeDp: Float,
        innerBearingFraction: Float,
    ): Float {
        if (iconSizeDp <= 0f) return baseGapDp.coerceAtLeast(0f)
        val excessBearing = innerBearingFraction - IconOpticalMetrics.REFERENCE_BEARING_FRACTION
        val compensation = BEARING_COMPENSATION_WEIGHT * excessBearing * iconSizeDp
        return (baseGapDp - compensation)
            .coerceIn(MIN_ICON_TEXT_GAP_DP.coerceAtMost(baseGapDp), baseGapDp * 1.25f)
    }

    /**
     * 动态计算按钮、胶囊或标签的起始与结束水平内边距（dp）：
     * 1. 有图标一端按「图标内置外侧透明留白 + 容器端盖圆角曲率负空间」向内收紧，支持动画进度 `0..1` 平滑插值；
     * 2. 纯文本但在分段连接按钮组中两端圆角不对称时（如首项左半圆右直缝、末项左直缝右半圆），向半圆弧外侧增加微量内缩补偿，防止文字贴靠圆弧显得外偏。
     */
    fun resolveOpticalEdgePaddingDp(
        baseStartDp: Float,
        baseEndDp: Float = baseStartDp,
        leadingIconSizeDp: Float = 0f,
        leadingMetrics: IconOpticalMetrics? = null,
        leadingProgress: Float = if (leadingMetrics != null) 1f else 0f,
        trailingIconSizeDp: Float = 0f,
        trailingMetrics: IconOpticalMetrics? = null,
        trailingProgress: Float = if (trailingMetrics != null) 1f else 0f,
        startCornerRoundness: Float = 1f,
        endCornerRoundness: Float = 1f,
        isRtl: Boolean = false,
    ): HorizontalOpticalPadding {
        val rStart = startCornerRoundness.coerceIn(0f, 1f)
        val rEnd = endCornerRoundness.coerceIn(0f, 1f)
        val pLead = leadingProgress.coerceIn(0f, 1f)
        val pTrail = trailingProgress.coerceIn(0f, 1f)

        var startDp = baseStartDp
        var endDp = baseEndDp

        if (leadingMetrics != null && leadingIconSizeDp > 0f && pLead > 0f) {
            val fOuter = leadingMetrics.startBearingFraction(isRtl)
            val rawTrim = computeEdgeTrimDp(
                basePadDp = baseStartDp,
                iconSizeDp = leadingIconSizeDp,
                outerBearingFraction = fOuter,
                cornerRoundness = rStart,
            )
            startDp = lerpFloat(baseStartDp, clampTrimmedPad(baseStartDp, rawTrim), pLead)
        }

        if (trailingMetrics != null && trailingIconSizeDp > 0f && pTrail > 0f) {
            val fOuter = trailingMetrics.endBearingFraction(isRtl)
            val rawTrim = computeEdgeTrimDp(
                basePadDp = baseEndDp,
                iconSizeDp = trailingIconSizeDp,
                outerBearingFraction = fOuter,
                cornerRoundness = rEnd,
            )
            endDp = lerpFloat(baseEndDp, clampTrimmedPad(baseEndDp, rawTrim), pTrail)
        }

        // 纯文本且两端圆角不对称（典型如 M3E Connected Button Group 首尾项）：
        // 半圆弧外侧端盖上下角收敛，给外圆弧侧补一点内边距可避免短文案视觉偏向外侧弧线。
        if (leadingMetrics == null && trailingMetrics == null && rStart != rEnd) {
            val delta = (rStart - rEnd) * CONNECTED_OUTER_ARC_TEXT_COMPENSATION_DP
            if (delta > 0f) {
                startDp += delta
            } else {
                endDp += -delta
            }
        }

        return HorizontalOpticalPadding(
            startDp = startDp.coerceAtLeast(0f),
            endDp = endDp.coerceAtLeast(0f),
        )
    }

    private fun computeEdgeTrimDp(
        basePadDp: Float,
        iconSizeDp: Float,
        outerBearingFraction: Float,
        cornerRoundness: Float,
    ): Float {
        val bearingDelta = outerBearingFraction - IconOpticalMetrics.REFERENCE_BEARING_FRACTION
        val iconTerm = iconSizeDp * (BASE_ICON_EDGE_TRIM_RATIO + BEARING_COMPENSATION_WEIGHT * bearingDelta)
        val curveTerm = cornerRoundness * CURVATURE_PADDING_TRIM_RATIO * basePadDp
        return (iconTerm + curveTerm).coerceAtLeast(0f)
    }

    private fun clampTrimmedPad(basePadDp: Float, trimDp: Float): Float {
        val maxTrim = basePadDp * MAX_EDGE_REDUCTION_RATIO
        val floorPad = MIN_EDGE_PADDING_DP.coerceAtMost(basePadDp)
        return (basePadDp - trimDp.coerceAtMost(maxTrim)).coerceAtLeast(floorPad)
    }

    private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction
}
