package com.star.schedule.core.designsystem.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.star.schedule.core.designsystem.optical.IconOpticalMetrics
import com.star.schedule.core.designsystem.optical.OpticalAlignmentCalculator
import com.star.schedule.core.designsystem.optical.OpticalIconScale

/**
 * 按钮与胶囊容器的动态光学内边距配置工具。
 */
object OpticalButtonDefaults {

    val FilledHorizontalPadding = 20.dp
    val FilledVerticalPadding = 10.dp
    val CompactHorizontalPadding = 14.dp
    val CompactVerticalPadding = 8.dp
    val TextButtonHorizontalPadding = 12.dp
    val TextButtonVerticalPadding = 8.dp

    /**
     * 按前后置图标几何特征、端盖圆角饱满度及动画显隐进度，计算非对称水平内边距。
     */
    @Composable
    fun contentPadding(
        baseHorizontal: Dp = FilledHorizontalPadding,
        vertical: Dp = FilledVerticalPadding,
        leadingIcon: ImageVector? = null,
        trailingIcon: ImageVector? = null,
        leadingProgress: Float = if (leadingIcon != null) 1f else 0f,
        trailingProgress: Float = if (trailingIcon != null) 1f else 0f,
        textStyle: TextStyle = MaterialTheme.typography.labelLarge,
        iconScale: OpticalIconScale = OpticalIconScale.Medium,
        iconSizeOverride: Dp = Dp.Unspecified,
        startCornerRoundness: Float = 1f,
        endCornerRoundness: Float = 1f,
    ): PaddingValues {
        val iconSizeDp = rememberResolvedOpticalIconSize(
            style = textStyle,
            iconScale = iconScale,
            iconSizeOverride = iconSizeOverride,
        )
        val leadingMetrics = leadingIcon?.let { rememberIconOpticalMetrics(it) }
        val trailingMetrics = trailingIcon?.let { rememberIconOpticalMetrics(it) }
        return contentPaddingFromMetrics(
            baseStart = baseHorizontal,
            baseEnd = baseHorizontal,
            vertical = vertical,
            leadingIconSize = iconSizeDp,
            leadingMetrics = leadingMetrics,
            leadingProgress = leadingProgress,
            trailingIconSize = iconSizeDp,
            trailingMetrics = trailingMetrics,
            trailingProgress = trailingProgress,
            startCornerRoundness = startCornerRoundness,
            endCornerRoundness = endCornerRoundness,
        )
    }

    @Composable
    fun contentPaddingFromMetrics(
        baseStart: Dp,
        baseEnd: Dp = baseStart,
        vertical: Dp,
        leadingIconSize: Dp = 0.dp,
        leadingMetrics: IconOpticalMetrics? = null,
        leadingProgress: Float = if (leadingMetrics != null) 1f else 0f,
        trailingIconSize: Dp = 0.dp,
        trailingMetrics: IconOpticalMetrics? = null,
        trailingProgress: Float = if (trailingMetrics != null) 1f else 0f,
        startCornerRoundness: Float = 1f,
        endCornerRoundness: Float = 1f,
    ): PaddingValues {
        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val resolved = OpticalAlignmentCalculator.resolveOpticalEdgePaddingDp(
            baseStartDp = baseStart.value,
            baseEndDp = baseEnd.value,
            leadingIconSizeDp = leadingIconSize.value,
            leadingMetrics = leadingMetrics,
            leadingProgress = leadingProgress,
            trailingIconSizeDp = trailingIconSize.value,
            trailingMetrics = trailingMetrics,
            trailingProgress = trailingProgress,
            startCornerRoundness = startCornerRoundness,
            endCornerRoundness = endCornerRoundness,
            isRtl = isRtl,
        )
        return PaddingValues(
            start = resolved.startDp.dp,
            top = vertical,
            end = resolved.endDp.dp,
            bottom = vertical,
        )
    }

    /**
     * M3 Expressive 横向分段连接按钮组（Connected Button Group）各项的光学内边距：
     * 首项左端与末项右端为半圆弧（`roundness = 1f`），内侧相邻端为直缝小圆角（`roundness = 0.25f`）；
     * 外侧半圆弧端可通过 [outerHorizontal] 提供比内侧直缝端更充裕的曲率留白。
     */
    @Composable
    fun connectedButtonContentPadding(
        index: Int,
        count: Int,
        baseHorizontal: Dp = 12.dp,
        outerHorizontal: Dp = baseHorizontal,
        vertical: Dp = 0.dp,
        leadingIcon: ImageVector? = null,
        trailingIcon: ImageVector? = null,
        textStyle: TextStyle = MaterialTheme.typography.labelLarge,
        iconScale: OpticalIconScale = OpticalIconScale.Medium,
        iconSizeOverride: Dp = Dp.Unspecified,
    ): PaddingValues {
        val isLeadingOuter = count <= 1 || index == 0
        val isTrailingOuter = count <= 1 || index == count - 1
        val startRoundness = if (isLeadingOuter) 1f else 0.25f
        val endRoundness = if (isTrailingOuter) 1f else 0.25f
        val iconSizeDp = rememberResolvedOpticalIconSize(
            style = textStyle,
            iconScale = iconScale,
            iconSizeOverride = iconSizeOverride,
        )
        val leadingMetrics = leadingIcon?.let { rememberIconOpticalMetrics(it) }
        val trailingMetrics = trailingIcon?.let { rememberIconOpticalMetrics(it) }
        return contentPaddingFromMetrics(
            baseStart = if (isLeadingOuter) outerHorizontal else baseHorizontal,
            baseEnd = if (isTrailingOuter) outerHorizontal else baseHorizontal,
            vertical = vertical,
            leadingIconSize = iconSizeDp,
            leadingMetrics = leadingMetrics,
            trailingIconSize = iconSizeDp,
            trailingMetrics = trailingMetrics,
            startCornerRoundness = startRoundness,
            endCornerRoundness = endRoundness,
        )
    }
}

/**
 * 主实心按钮：完整复用 M3 Expressive `ButtonDefaults.shapes()` 按压形变，并自动应用图标文字光学对齐与非对称内边距补偿。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    baseHorizontalPadding: Dp = OpticalButtonDefaults.FilledHorizontalPadding,
    verticalPadding: Dp = OpticalButtonDefaults.FilledVerticalPadding,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    maxLines: Int = 1,
) {
    val padding = OpticalButtonDefaults.contentPadding(
        baseHorizontal = baseHorizontalPadding,
        vertical = verticalPadding,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        textStyle = textStyle,
        iconScale = iconScale,
        iconSizeOverride = iconSizeOverride,
    )
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shapes = shapes,
        colors = colors,
        contentPadding = padding,
    ) {
        OpticalLabel(
            text = text,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            style = textStyle,
            iconScale = iconScale,
            iconSizeOverride = iconSizeOverride,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 次级柔和填充按钮：完整复用 M3 Expressive `ButtonDefaults.shapes()` 按压形变与动态光学边距补偿。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppFilledTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    baseHorizontalPadding: Dp = OpticalButtonDefaults.FilledHorizontalPadding,
    verticalPadding: Dp = OpticalButtonDefaults.FilledVerticalPadding,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    maxLines: Int = 1,
) {
    val padding = OpticalButtonDefaults.contentPadding(
        baseHorizontal = baseHorizontalPadding,
        vertical = verticalPadding,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        textStyle = textStyle,
        iconScale = iconScale,
        iconSizeOverride = iconSizeOverride,
    )
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shapes = shapes,
        colors = colors,
        contentPadding = padding,
    ) {
        OpticalLabel(
            text = text,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            style = textStyle,
            iconScale = iconScale,
            iconSizeOverride = iconSizeOverride,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 轻量文本按钮：统一对话框、顶栏、分组头部及提示条的光学基线对齐与边缘补偿。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    baseHorizontalPadding: Dp = OpticalButtonDefaults.TextButtonHorizontalPadding,
    verticalPadding: Dp = OpticalButtonDefaults.TextButtonVerticalPadding,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    maxLines: Int = 1,
) {
    val padding = OpticalButtonDefaults.contentPadding(
        baseHorizontal = baseHorizontalPadding,
        vertical = verticalPadding,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        textStyle = textStyle,
        iconScale = iconScale,
        iconSizeOverride = iconSizeOverride,
        startCornerRoundness = 0.6f,
        endCornerRoundness = 0.6f,
    )
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shapes = shapes,
        colors = colors,
        contentPadding = padding,
    ) {
        OpticalLabel(
            text = text,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            style = textStyle,
            iconScale = iconScale,
            iconSizeOverride = iconSizeOverride,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
