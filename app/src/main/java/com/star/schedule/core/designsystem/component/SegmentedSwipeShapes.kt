package com.star.schedule.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import kotlin.math.abs

private val CORNER_SETTLE_EPSILON = 0.05.dp

/**
 * 带平滑圆角过渡的分段列表形状：
 *
 * 1. **离散行数/位置变化**（如切换服务商收起/展开下一行、搜索过滤、新增节次、弹窗删除、撤销恢复）：
 *    当相邻行出现或消失导致本行在「组首/组尾大圆角」与「相邻处小圆角」之间切换时，
 *    自动以无回弹弹簧平滑插值上下圆角半径，消除小圆角与大圆角之间的单帧跳变；首次进入页面时直接落位不播入场动画。
 * 2. **连续侧滑跟手变形**（配合 [ElasticSwipeRow] 的 [topMorph] / [bottomMorph]）：
 *    邻居行被拖动期间实时贴合手指进度向大圆角过渡；删除落定后目标圆角本身已成为组首/组尾大圆角，
 *    与松手前的圆角无缝衔接，不回弹也不二次闪烁。
 * 3. **静止态零额外开销并保留 M3 按压形变**：
 *    圆角收敛到原生值且无侧滑变形时直接返回原生 [ListItemDefaults.segmentedShapes]，完整保留按压圆角形变。
 */
@Composable
fun rememberAnimatedSegmentedShapes(
    shapeIndex: Int,
    shapeCount: Int,
    topMorph: Float = 0f,
    bottomMorph: Float = 0f,
): ListItemShapes {
    val safeCount = shapeCount.coerceAtLeast(1)
    val safeIndex = shapeIndex.coerceIn(0, safeCount - 1)
    val nativeShapes = ListItemDefaults.segmentedShapes(safeIndex, safeCount)
    val outerShape = ListItemDefaults.segmentedShapes(0, 1).shape

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val nativeRadii = nativeShapes.shape.cornerRadiiPx(density, direction) ?: return nativeShapes
    val outerRadii = outerShape.cornerRadiiPx(density, direction) ?: return nativeShapes

    val outerRadiusDp = (outerRadii[0] / density.density).dp
    val nativeTopDp = (nativeRadii[0] / density.density).dp
    val nativeBottomDp = (nativeRadii[2] / density.density).dp

    val clampedTopMorph = topMorph.coerceIn(0f, 1f)
    val clampedBottomMorph = bottomMorph.coerceIn(0f, 1f)
    val targetTopDp = resolveSegmentedCornerTargetDp(
        nativeRadius = nativeTopDp,
        outerRadius = outerRadiusDp,
        swipeMorph = clampedTopMorph,
    )
    val targetBottomDp = resolveSegmentedCornerTargetDp(
        nativeRadius = nativeBottomDp,
        outerRadius = outerRadiusDp,
        swipeMorph = clampedBottomMorph,
    )

    val animationsEnabled = rememberAnimationsEnabled()
    val topSwipeActive = clampedTopMorph > 0.001f
    val bottomSwipeActive = clampedBottomMorph > 0.001f

    val topAnim = remember { Animatable(targetTopDp, Dp.VectorConverter) }
    val bottomAnim = remember { Animatable(targetBottomDp, Dp.VectorConverter) }

    LaunchedEffect(targetTopDp, topSwipeActive, animationsEnabled) {
        if (!animationsEnabled || topSwipeActive) {
            if (topAnim.value != targetTopDp) {
                topAnim.snapTo(targetTopDp)
            }
        } else if (abs((topAnim.value - targetTopDp).value) >= CORNER_SETTLE_EPSILON.value) {
            topAnim.animateTo(
                targetValue = targetTopDp,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else if (topAnim.value != targetTopDp) {
            topAnim.snapTo(targetTopDp)
        }
    }

    LaunchedEffect(targetBottomDp, bottomSwipeActive, animationsEnabled) {
        if (!animationsEnabled || bottomSwipeActive) {
            if (bottomAnim.value != targetBottomDp) {
                bottomAnim.snapTo(targetBottomDp)
            }
        } else if (abs((bottomAnim.value - targetBottomDp).value) >= CORNER_SETTLE_EPSILON.value) {
            bottomAnim.animateTo(
                targetValue = targetBottomDp,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else if (bottomAnim.value != targetBottomDp) {
            bottomAnim.snapTo(targetBottomDp)
        }
    }

    val currentTopDp = if (!animationsEnabled || topSwipeActive) {
        targetTopDp
    } else {
        topAnim.value.coerceAtLeast(0.dp)
    }
    val currentBottomDp = if (!animationsEnabled || bottomSwipeActive) {
        targetBottomDp
    } else {
        bottomAnim.value.coerceAtLeast(0.dp)
    }

    val topSettled = abs((currentTopDp - nativeTopDp).value) < CORNER_SETTLE_EPSILON.value
    val bottomSettled = abs((currentBottomDp - nativeBottomDp).value) < CORNER_SETTLE_EPSILON.value
    if (topSettled && bottomSettled && !topSwipeActive && !bottomSwipeActive) {
        return nativeShapes
    }

    val currentShape = RoundedCornerShape(
        topStart = currentTopDp,
        topEnd = currentTopDp,
        bottomStart = currentBottomDp,
        bottomEnd = currentBottomDp,
    )
    return ListItemShapes(
        shape = currentShape,
        selectedShape = nativeShapes.selectedShape,
        pressedShape = nativeShapes.pressedShape,
        focusedShape = nativeShapes.focusedShape,
        hoveredShape = nativeShapes.hoveredShape,
        draggedShape = nativeShapes.draggedShape,
    )
}

/**
 * 兼容旧调用签名的侧滑变形辅助方法，内部委托给 [rememberAnimatedSegmentedShapes]。
 */
@Composable
fun morphedSegmentedShapes(
    shapeIndex: Int,
    shapeCount: Int,
    topMorph: Float,
    bottomMorph: Float,
): ListItemShapes = rememberAnimatedSegmentedShapes(
    shapeIndex = shapeIndex,
    shapeCount = shapeCount,
    topMorph = topMorph,
    bottomMorph = bottomMorph,
)

internal fun resolveSegmentedCornerTargetDp(
    nativeRadius: Dp,
    outerRadius: Dp,
    swipeMorph: Float,
): Dp = lerp(nativeRadius, outerRadius, swipeMorph.coerceIn(0f, 1f))

/** 从形状的 Outline 里读出四个角的半径（px）。圆角形状都是 Outline.Rounded。 */
internal fun Shape.cornerRadiiPx(density: Density, direction: LayoutDirection): FloatArray? {
    val rounded = (createOutline(Size(400f, 200f), direction, density) as? Outline.Rounded)?.roundRect
        ?: return null
    return floatArrayOf(
        rounded.topLeftCornerRadius.x,
        rounded.topRightCornerRadius.x,
        rounded.bottomRightCornerRadius.x,
        rounded.bottomLeftCornerRadius.x,
    )
}
