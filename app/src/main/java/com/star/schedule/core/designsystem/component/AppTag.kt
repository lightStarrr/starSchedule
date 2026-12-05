package com.star.schedule.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.star.schedule.core.designsystem.optical.OpticalIconScale
import com.star.schedule.core.designsystem.rememberAnimationsEnabled

/**
 * 统一的标签 / 徽章 / 胶囊组件（覆盖静态状态胶囊与可点击动作标签）。
 *
 * 自动结合 [leadingIcon] / [trailingIcon] 与圆角饱满度计算非对称水平内边距，
 * 并通过 [OpticalLabel] 保证文字与图标在首行字面中心精确对齐。
 */
@Composable
fun AppTag(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    shape: Shape = CircleShape,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    border: BorderStroke? = null,
    textStyle: TextStyle = MaterialTheme.typography.labelMedium,
    fontWeight: FontWeight? = null,
    iconScale: OpticalIconScale = OpticalIconScale.Medium,
    iconSizeOverride: Dp = Dp.Unspecified,
    baseHorizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 5.dp,
    cornerRoundness: Float = 1f,
    minWidth: Dp = Dp.Unspecified,
    minHeight: Dp = Dp.Unspecified,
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
        startCornerRoundness = cornerRoundness,
        endCornerRoundness = cornerRoundness,
    )
    val interactiveDisabled = onClick != null && !enabled
    val resolvedContainerColor = when {
        !interactiveDisabled -> containerColor
        containerColor == Color.Transparent -> Color.Transparent
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
    val resolvedContentColor = if (interactiveDisabled) {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    } else {
        contentColor
    }
    val resolvedBorder = if (interactiveDisabled) {
        border?.let {
            BorderStroke(it.width, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        }
    } else {
        border
    }

    val content: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            OpticalLabel(
                text = text,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                style = textStyle,
                fontWeight = fontWeight,
                color = resolvedContentColor,
                iconScale = iconScale,
                iconSizeOverride = iconSizeOverride,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            shape = shape,
            color = resolvedContainerColor,
            contentColor = resolvedContentColor,
            border = resolvedBorder,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border,
            content = content,
        )
    }
}

/**
 * 带动态勾选动画与实时左侧边距插值补偿的可选中胶囊（Chip）。
 *
 * 未选中时左右保持对称 [baseHorizontalPadding]；选中时前置勾选框滑入，同时起始端内边距按同一动画进度
 * 向内平滑收紧，避免勾选框出现后胶囊左侧显得比右侧更空，且折为多行时勾选图标始终对齐首行文字中心。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppSelectableChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selectedIcon: ImageVector = Icons.Rounded.Check,
    shape: Shape = CircleShape,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke? = null,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    iconScale: OpticalIconScale = OpticalIconScale.Small,
    iconSizeOverride: Dp = Dp.Unspecified,
    baseHorizontalPadding: Dp = 14.dp,
    verticalPadding: Dp = 8.dp,
    maxLines: Int = 1,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val progressSpec = if (animationsEnabled) {
        MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    } else {
        snap()
    }
    val selectionProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = progressSpec,
        label = "chipSelectionOpticalProgress",
    )

    val padding = OpticalButtonDefaults.contentPadding(
        baseHorizontal = baseHorizontalPadding,
        vertical = verticalPadding,
        leadingIcon = selectedIcon,
        leadingProgress = selectionProgress,
        textStyle = textStyle,
        iconScale = iconScale,
        iconSizeOverride = iconSizeOverride,
        startCornerRoundness = 1f,
        endCornerRoundness = 1f,
    )

    val resolvedContainerColor = when {
        enabled -> containerColor
        containerColor == Color.Transparent -> Color.Transparent
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
    val resolvedContentColor = if (enabled) {
        contentColor
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    val resolvedBorder = if (enabled) {
        border
    } else {
        border?.let {
            BorderStroke(it.width, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
        }
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = shape,
        color = resolvedContainerColor,
        contentColor = resolvedContentColor,
        border = resolvedBorder,
    ) {
        Box(
            modifier = Modifier.padding(padding),
            contentAlignment = Alignment.CenterStart,
        ) {
            OpticalLabel(
                text = text,
                leadingIcon = selectedIcon,
                leadingProgress = selectionProgress,
                style = textStyle,
                color = resolvedContentColor,
                iconScale = iconScale,
                iconSizeOverride = iconSizeOverride,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
