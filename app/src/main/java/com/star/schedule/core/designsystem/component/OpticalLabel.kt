package com.star.schedule.core.designsystem.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.star.schedule.core.designsystem.optical.IconOpticalMetrics
import com.star.schedule.core.designsystem.optical.OpticalAlignmentCalculator
import com.star.schedule.core.designsystem.optical.OpticalIconScale
import kotlin.math.max
import kotlin.math.roundToInt

private const val SLOT_LEADING = "optical_leading"
private const val SLOT_TEXT = "optical_text"
private const val SLOT_TRAILING = "optical_trailing"

/**
 * 苹果级图标文字光学对齐行组件（对标 SwiftUI `Label` + SF Symbols Cap-Height 对齐）。
 *
 * 核心行为：
 * 1. **首行光学中心对齐**：在测量阶段直接读取文本的 [FirstBaseline]，将前后置图标自身的
 *    [IconOpticalMetrics.opticalCenterY] 锚定在 `FirstBaseline - 0.36 × fontSize`（中西文混排字面中心），
 *    单行时消除字体上下留白导致的偏移，多行折行时自动锁定在第一行中心而无需硬编码 `padding(top)`；
 * 2. **字号联动图标尺寸**：未显式指定图标尺寸时，按相邻文本字号与 [iconScale] 动态推算，并在超大字号下启用阻尼保护；
 * 3. **图文净间距补偿**：按图标朝向文字一侧的实际透明留白率动态收紧间距，避免宽留白图标（如 `Add`、`ExpandMore`）与文字脱节。
 */
@Composable
fun OpticalLabel(
    text: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    leadingProgress: Float = if (leadingIcon != null) 1f else 0f,
    trailingProgress: Float = if (trailingIcon != null) 1f else 0f,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1,
    softWrap: Boolean = maxLines > 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
    iconTint: Color = Color.Unspecified,
    baseGap: Dp = Dp.Unspecified,
    singleLineOpticalCenter: Boolean = maxLines == 1,
) {
    val resolvedStyle = if (fontWeight != null) style.copy(fontWeight = fontWeight) else style
    val resolvedIconSize = rememberResolvedOpticalIconSize(
        style = resolvedStyle,
        iconScale = iconScale,
        iconSizeOverride = iconSizeOverride,
    )
    val resolvedIconTint = iconTint.takeOrElse {
        color.takeOrElse { LocalContentColor.current }
    }
    val leadingMetrics = leadingIcon?.let { rememberIconOpticalMetrics(it) }
    val trailingMetrics = trailingIcon?.let { rememberIconOpticalMetrics(it) }

    OpticalLabelLayout(
        modifier = modifier,
        referenceFontSize = resolvedStyle.fontSize,
        leadingMetrics = leadingMetrics,
        trailingMetrics = trailingMetrics,
        leadingProgress = leadingProgress,
        trailingProgress = trailingProgress,
        baseGap = baseGap,
        singleLineOpticalCenter = singleLineOpticalCenter,
        leadingContent = if (leadingIcon != null && leadingProgress > 0.001f) {
            {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = resolvedIconTint,
                    modifier = Modifier.size(resolvedIconSize),
                )
            }
        } else {
            null
        },
        trailingContent = if (trailingIcon != null && trailingProgress > 0.001f) {
            {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = resolvedIconTint,
                    modifier = Modifier.size(resolvedIconSize),
                )
            }
        } else {
            null
        },
        textContent = {
            Text(
                text = text,
                style = resolvedStyle,
                color = color,
                maxLines = maxLines,
                softWrap = softWrap,
                overflow = overflow,
            )
        },
    )
}

/**
 * 支持自定义文本槽位（如 `AnimatedContent`、`RollingText`、多行 `Column`）与自定义图标槽位的底层光学对齐布局。
 */
@Composable
fun OpticalLabelLayout(
    modifier: Modifier = Modifier,
    referenceFontSize: TextUnit = LocalTextStyle.current.fontSize,
    leadingMetrics: IconOpticalMetrics? = null,
    trailingMetrics: IconOpticalMetrics? = null,
    leadingProgress: Float = if (leadingMetrics != null) 1f else 0f,
    trailingProgress: Float = if (trailingMetrics != null) 1f else 0f,
    baseGap: Dp = Dp.Unspecified,
    singleLineOpticalCenter: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    textContent: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val effectiveFontSize = if (referenceFontSize.isSpecified) referenceFontSize else 14.sp
    val fontSizePx = with(density) { effectiveFontSize.toPx() }
    val baseGapDp = if (baseGap.isSpecified) {
        baseGap.value
    } else {
        with(density) { (fontSizePx * OpticalAlignmentCalculator.BASE_ICON_TEXT_GAP_EM).toDp().value }
    }
    val pLead = leadingProgress.coerceIn(0f, 1f)
    val pTrail = trailingProgress.coerceIn(0f, 1f)

    Layout(
        modifier = modifier,
        content = {
            if (leadingContent != null && pLead > 0.001f) {
                androidx.compose.foundation.layout.Box(Modifier.layoutId(SLOT_LEADING)) {
                    leadingContent()
                }
            }
            androidx.compose.foundation.layout.Box(Modifier.layoutId(SLOT_TEXT)) {
                textContent()
            }
            if (trailingContent != null && pTrail > 0.001f) {
                androidx.compose.foundation.layout.Box(Modifier.layoutId(SLOT_TRAILING)) {
                    trailingContent()
                }
            }
        },
    ) { measurables, constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val leadMeasurable = measurables.firstOrNull { it.layoutId == SLOT_LEADING }
        val trailMeasurable = measurables.firstOrNull { it.layoutId == SLOT_TRAILING }
        val textMeasurable = measurables.first { it.layoutId == SLOT_TEXT }

        val leadPlaceable = leadMeasurable?.measure(looseConstraints)
        val trailPlaceable = trailMeasurable?.measure(looseConstraints)

        val leadGapPx = if (leadPlaceable != null) {
            val iconSizeDp = leadPlaceable.width / density.density
            val innerBearing = leadingMetrics?.endBearingFraction(isRtl)
                ?: IconOpticalMetrics.REFERENCE_BEARING_FRACTION
            OpticalAlignmentCalculator.resolveOpticalIconTextGapDp(
                baseGapDp = baseGapDp,
                iconSizeDp = iconSizeDp,
                innerBearingFraction = innerBearing,
            ) * density.density
        } else {
            0f
        }

        val trailGapPx = if (trailPlaceable != null) {
            val iconSizeDp = trailPlaceable.width / density.density
            val innerBearing = trailingMetrics?.startBearingFraction(isRtl)
                ?: IconOpticalMetrics.REFERENCE_BEARING_FRACTION
            OpticalAlignmentCalculator.resolveOpticalIconTextGapDp(
                baseGapDp = baseGapDp,
                iconSizeDp = iconSizeDp,
                innerBearingFraction = innerBearing,
            ) * density.density
        } else {
            0f
        }

        val leadAdvancePx = if (leadPlaceable != null) {
            ((leadPlaceable.width + leadGapPx) * pLead).roundToInt()
        } else {
            0
        }
        val trailAdvancePx = if (trailPlaceable != null) {
            ((trailPlaceable.width + trailGapPx) * pTrail).roundToInt()
        } else {
            0
        }

        val textMaxWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - leadAdvancePx - trailAdvancePx).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val textPlaceable = textMeasurable.measure(
            constraints.copy(minWidth = 0, maxWidth = textMaxWidth, minHeight = 0),
        )

        val firstBaseline = textPlaceable[FirstBaseline]
        val lastBaseline = textPlaceable[LastBaseline]
        val hasBaseline = firstBaseline != AlignmentLine.Unspecified
        val isMultiLine = hasBaseline &&
            lastBaseline != AlignmentLine.Unspecified &&
            lastBaseline > firstBaseline + 1

        val naturalHeight = max(
            textPlaceable.height,
            max(leadPlaceable?.height ?: 0, trailPlaceable?.height ?: 0),
        ).coerceAtLeast(constraints.minHeight)

        var textTop = if (!isMultiLine && singleLineOpticalCenter && hasBaseline) {
            OpticalAlignmentCalculator.resolveSingleLineTextTopPx(
                containerHeightPx = naturalHeight,
                textHeightPx = textPlaceable.height,
                firstBaselinePx = firstBaseline,
                fontSizePx = fontSizePx,
            )
        } else if (!isMultiLine) {
            ((naturalHeight - textPlaceable.height) * 0.5f).roundToInt().coerceAtLeast(0)
        } else {
            0
        }

        var leadTop = if (leadPlaceable != null) {
            if (hasBaseline) {
                OpticalAlignmentCalculator.resolveIconTopForFirstLine(
                    textTopPx = textTop,
                    firstBaselinePx = firstBaseline,
                    fontSizePx = fontSizePx,
                    iconHeightPx = leadPlaceable.height,
                    opticalCenterY = leadingMetrics?.opticalCenterY ?: 0.5f,
                )
            } else {
                textTop + ((textPlaceable.height - leadPlaceable.height) * 0.5f).roundToInt()
            }
        } else {
            0
        }

        var trailTop = if (trailPlaceable != null) {
            if (hasBaseline) {
                OpticalAlignmentCalculator.resolveIconTopForFirstLine(
                    textTopPx = textTop,
                    firstBaselinePx = firstBaseline,
                    fontSizePx = fontSizePx,
                    iconHeightPx = trailPlaceable.height,
                    opticalCenterY = trailingMetrics?.opticalCenterY ?: 0.5f,
                )
            } else {
                textTop + ((textPlaceable.height - trailPlaceable.height) * 0.5f).roundToInt()
            }
        } else {
            0
        }

        // 若大号图标在首行上方轻微超出 0，整体向下平移，避免任何一端越出边界被裁剪。
        val minTop = minOf(
            textTop,
            if (leadPlaceable != null) leadTop else Int.MAX_VALUE,
            if (trailPlaceable != null) trailTop else Int.MAX_VALUE,
        )
        if (minTop < 0) {
            val shiftDown = -minTop
            textTop += shiftDown
            leadTop += shiftDown
            trailTop += shiftDown
        }

        val maxBottom = maxOf(
            textTop + textPlaceable.height,
            if (leadPlaceable != null) leadTop + leadPlaceable.height else 0,
            if (trailPlaceable != null) trailTop + trailPlaceable.height else 0,
        )
        val layoutHeight = maxBottom.coerceIn(constraints.minHeight, constraints.maxHeight)
        val rawWidth = leadAdvancePx + textPlaceable.width + trailAdvancePx
        val layoutWidth = rawWidth.coerceIn(constraints.minWidth, constraints.maxWidth)

        val alignmentLines = buildMap<AlignmentLine, Int> {
            if (firstBaseline != AlignmentLine.Unspecified) {
                put(FirstBaseline, textTop + firstBaseline)
            }
            if (lastBaseline != AlignmentLine.Unspecified) {
                put(LastBaseline, textTop + lastBaseline)
            }
        }

        layout(layoutWidth, layoutHeight, alignmentLines) {
            if (leadPlaceable != null) {
                val leadX = (leadAdvancePx - leadPlaceable.width - (leadGapPx * pLead).roundToInt())
                    .coerceAtMost(0)
                if (pLead >= 0.999f) {
                    leadPlaceable.placeRelative(0, leadTop)
                } else {
                    leadPlaceable.placeRelativeWithLayer(leadX, leadTop) {
                        alpha = pLead
                        val s = 0.72f + 0.28f * pLead
                        scaleX = s
                        scaleY = s
                    }
                }
            }
            textPlaceable.placeRelative(leadAdvancePx, textTop)
            if (trailPlaceable != null) {
                val trailX = leadAdvancePx + textPlaceable.width + (trailGapPx * pTrail).roundToInt()
                if (pTrail >= 0.999f) {
                    trailPlaceable.placeRelative(trailX, trailTop)
                } else {
                    trailPlaceable.placeRelativeWithLayer(trailX, trailTop) {
                        alpha = pTrail
                        val s = 0.72f + 0.28f * pTrail
                        scaleX = s
                        scaleY = s
                    }
                }
            }
        }
    }
}

/** 计算与指定 [TextStyle] 联动的图标光学尺寸（Dp）。 */
@Composable
fun rememberResolvedOpticalIconSize(
    style: TextStyle = LocalTextStyle.current,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
): Dp {
    if (iconSizeOverride.isSpecified) return iconSizeOverride
    val density = LocalDensity.current
    val fontSize = if (style.fontSize.isSpecified) style.fontSize else 14.sp
    return with(density) {
        val px = OpticalAlignmentCalculator.resolveOpticalIconSizePx(
            fontSizePx = fontSize.toPx(),
            fontScale = fontScale,
            scale = iconScale,
        )
        px.toDp()
    }
}
