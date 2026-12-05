package com.star.schedule.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.star.schedule.core.designsystem.optical.IconOpticalAnalyzer
import com.star.schedule.core.designsystem.optical.IconOpticalMetrics
import com.star.schedule.core.designsystem.optical.OpticalAlignmentCalculator

/** 读取并缓存 [ImageVector] 的光学几何特征。 */
@Composable
fun rememberIconOpticalMetrics(imageVector: ImageVector): IconOpticalMetrics =
    remember(imageVector) { IconOpticalAnalyzer.analyze(imageVector) }

/**
 * 带视觉质心微移补偿的独立矢量图标。
 *
 * 用于圆形按钮、饼干按钮、连接图标按钮及固定宽度图标槽等「无相邻文字协助平衡留白」的容器：
 * 在绘制阶段通过 `graphicsLayer` 将填充面积融合质心对齐到几何中心，消除右向三角（`PlayArrow`、`Send`）
 * 或方向箭头在圆形容器中视觉偏斜的问题，不触发额外测量与重组。
 */
@Composable
fun OpticalIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    tint: Color = LocalContentColor.current,
    metricsOverride: IconOpticalMetrics? = null,
) {
    val metrics = metricsOverride ?: rememberIconOpticalMetrics(imageVector)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val sizedModifier = if (size != null) modifier.size(size) else modifier

    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier = sizedModifier.graphicsLayer {
            val iconSizePx = this.size.minDimension
            val (dx, dy) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
                iconSizePx = iconSizePx,
                metrics = metrics,
                isRtl = isRtl,
            )
            translationX = dx
            translationY = dy
        },
    )
}

/**
 * 带显式光学特征的 `Painter` 独立图标封装。
 */
@Composable
fun OpticalIcon(
    painter: Painter,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    tint: Color = LocalContentColor.current,
    metrics: IconOpticalMetrics = IconOpticalMetrics.Balanced,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val sizedModifier = if (size != null) modifier.size(size) else modifier

    Icon(
        painter = painter,
        contentDescription = contentDescription,
        tint = tint,
        modifier = sizedModifier.graphicsLayer {
            val iconSizePx = this.size.minDimension
            val (dx, dy) = OpticalAlignmentCalculator.resolveStandaloneOpticalOffsetPx(
                iconSizePx = iconSizePx,
                metrics = metrics,
                isRtl = isRtl,
            )
            translationX = dx
            translationY = dy
        },
    )
}

/**
 * 跨行对齐的固定尺寸光学图标槽（对标 iOS 列表与菜单的统一图标容器）。
 *
 * 不同宽高比的图标放入同一列的多行列表或菜单时，外层维持恒定 [slotSize] 宽度，
 * 内部按视觉质心居中渲染 [iconSize] 图标，保证右侧所有行的文字起始列严格对齐。
 */
@Composable
fun OpticalIconSlot(
    imageVector: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    slotSize: Dp = 24.dp,
    iconSize: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
) {
    Box(
        modifier = modifier.size(slotSize),
        contentAlignment = Alignment.Center,
    ) {
        OpticalIcon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            size = iconSize,
            tint = tint,
        )
    }
}

/**
 * 承载自定义组合图标（如 [com.star.schedule.core.designsystem.icon.WakeUpLogoIcon]、
 * [com.star.schedule.core.designsystem.icon.GlobeSparkleIcon] 或多色位图）的固定宽度光学槽。
 */
@Composable
fun OpticalIconSlot(
    modifier: Modifier = Modifier,
    slotSize: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.size(slotSize),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
