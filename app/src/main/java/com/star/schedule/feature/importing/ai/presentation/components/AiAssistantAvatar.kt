package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** AI 导入助手支持的 7 种表情，对应设计稿四叶草角色造型。 */
enum class AiAssistantExpression {
    Neutral,
    LookLeft,
    LookRight,
    LookDown,
    Blink,
    /** `> |` 表情，用于识别 / 导入完成状态。 */
    Wink,
    /** `> <` 表情，用于点击互动等开心反馈。 */
    Happy,
}

/**
 * M3E 四叶草 AI 助手角色。
 *
 * 按设计稿 296×296 坐标系绘制矢量轮廓与眼睛：默认使用 `onPrimaryContainer` / `primaryContainer`
 * 跟随主题明暗与动态取色；全程按随机秒数自然眨眼且保持注视方向不偏移。
 * 开启 [interactive] 后支持轻微橡皮筋拖动、方向弹性形变回弹，并在拖起来后眼睛弯成 `> <` 表情。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AiAssistantAvatar(
    modifier: Modifier = Modifier,
    expression: AiAssistantExpression = AiAssistantExpression.Neutral,
    idleBlink: Boolean = true,
    interactive: Boolean = false,
    bodyColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    eyeColor: Color = MaterialTheme.colorScheme.primaryContainer,
    onClick: (() -> Unit)? = null,
    gazeTargetOffsetProvider: (() -> Offset?)? = null,
    gazeActive: Boolean = false,
    inspectingDetail: Boolean = false,
    thinking: Boolean = false,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val coroutineScope = rememberCoroutineScope()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentGazeProvider by rememberUpdatedState(gazeTargetOffsetProvider)
    val density = LocalDensity.current
    val maxDragPx = with(density) { DRAG_MAX_OFFSET.toPx() }
    val gazeReferenceDistPx = with(density) { GAZE_REFERENCE_DISTANCE.toPx() }

    var isDragging by remember { mutableStateOf(false) }

    val effectiveExpression = if (interactive && isDragging) {
        AiAssistantExpression.Happy
    } else {
        expression
    }
    val effectiveThinking = thinking &&
        !isDragging &&
        effectiveExpression == AiAssistantExpression.Neutral

    val currentExpression by rememberUpdatedState(effectiveExpression)
    val currentEffectiveThinking by rememberUpdatedState(effectiveThinking)
    val autoBlinkFactor = remember { Animatable(0f) }
    val thinkingChoreographer = remember { AiAvatarThinkingChoreographer() }
    var thinkingPose by remember { mutableStateOf(AiAvatarThinkingPose.Neutral) }

    LaunchedEffect(effectiveThinking, animationsEnabled) {
        if (!animationsEnabled) {
            thinkingChoreographer.snapToIdle()
            thinkingPose = thinkingChoreographer.currentPose
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (true) {
            val settled = withFrameNanos { frameNanos ->
                val dtSec = if (lastNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastNanos = frameNanos
                val active = currentEffectiveThinking
                thinkingPose = thinkingChoreographer.step(
                    dtSeconds = dtSec,
                    thinking = active,
                )
                !active && thinkingChoreographer.isSettledIdle
            }
            if (settled) break
        }
    }

    LaunchedEffect(idleBlink, animationsEnabled) {
        autoBlinkFactor.snapTo(0f)
        if (!idleBlink || !animationsEnabled) {
            return@LaunchedEffect
        }
        val blinkCloseSpec = tween<Float>(durationMillis = 70)
        val blinkOpenSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 580f)
        val random = Random.Default
        while (true) {
            delay(random.nextLong(IDLE_BLINK_MIN_MS, IDLE_BLINK_MAX_MS))
            val canBlink = !currentEffectiveThinking &&
                currentExpression != AiAssistantExpression.Wink &&
                currentExpression != AiAssistantExpression.Happy &&
                currentExpression != AiAssistantExpression.Blink
            if (canBlink) {
                autoBlinkFactor.animateTo(1f, blinkCloseSpec)
                delay(IDLE_BLINK_HOLD_MS)
                autoBlinkFactor.animateTo(0f, blinkOpenSpec)
            }
        }
    }

    val targetOffsetX = when (effectiveExpression) {
        AiAssistantExpression.LookLeft -> -EYE_SHIFT_X
        AiAssistantExpression.LookRight -> EYE_SHIFT_X
        else -> 0f
    }
    val targetOffsetY = when (effectiveExpression) {
        AiAssistantExpression.LookDown -> EYE_SHIFT_Y
        else -> 0f
    }
    val targetEyeHeight = when {
        effectiveExpression == AiAssistantExpression.Blink -> EYE_BLINK_HEIGHT
        inspectingDetail && effectiveExpression == AiAssistantExpression.Neutral -> EYE_INSPECT_SQUINT_HEIGHT
        else -> EYE_DEFAULT_HEIGHT
    }

    val spatialSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val eyeOffsetXState = animateFloatAsState(
        targetValue = targetOffsetX,
        animationSpec = if (animationsEnabled) spatialSpec else snap(),
        label = "ai_avatar_eye_x",
    )
    val eyeOffsetYState = animateFloatAsState(
        targetValue = targetOffsetY,
        animationSpec = if (animationsEnabled) spatialSpec else snap(),
        label = "ai_avatar_eye_y",
    )
    var gazeEyeX by remember { mutableFloatStateOf(0f) }
    var gazeEyeY by remember { mutableFloatStateOf(0f) }
    val gazeAllowed = gazeActive &&
        !isDragging &&
        effectiveExpression != AiAssistantExpression.Wink &&
        effectiveExpression != AiAssistantExpression.Happy &&
        effectiveExpression != AiAssistantExpression.Blink
    val gazeBlendState = animateFloatAsState(
        targetValue = if (gazeAllowed) 1f else 0f,
        animationSpec = if (animationsEnabled) spatialSpec else snap(),
        label = "ai_avatar_gaze_blend",
    )
    LaunchedEffect(gazeActive, animationsEnabled, gazeReferenceDistPx) {
        if (!gazeActive) return@LaunchedEffect
        val initialBlend = gazeBlendState.value.coerceIn(0f, 1f)
        gazeEyeX = lerp(eyeOffsetXState.value, gazeEyeX, initialBlend)
        gazeEyeY = lerp(eyeOffsetYState.value, gazeEyeY, initialBlend)
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastNanos = frameNanos
                val delta = currentGazeProvider?.invoke()
                val target = if (delta != null) {
                    computeAvatarGazeEyeOffset(
                        deltaX = delta.x,
                        deltaY = delta.y,
                        referenceDistancePx = gazeReferenceDistPx,
                        maxShiftX = EYE_SHIFT_X,
                        maxShiftY = EYE_SHIFT_Y,
                    )
                } else {
                    Offset(targetOffsetX, targetOffsetY)
                }
                if (!animationsEnabled) {
                    gazeEyeX = target.x
                    gazeEyeY = target.y
                } else {
                    val alpha = 1f - exp(-dtSec * GAZE_FOLLOW_DAMPING)
                    gazeEyeX = lerp(gazeEyeX, target.x, alpha)
                    gazeEyeY = lerp(gazeEyeY, target.y, alpha)
                }
            }
        }
    }
    val eyeHeightState = animateFloatAsState(
        targetValue = targetEyeHeight,
        animationSpec = if (animationsEnabled) spatialSpec else snap(),
        label = "ai_avatar_eye_h",
    )
    val chevronSpec = remember { spring<Float>(dampingRatio = 0.65f, stiffness = 420f) }
    val leftChevronState = animateFloatAsState(
        targetValue = if (
            effectiveExpression == AiAssistantExpression.Wink ||
            effectiveExpression == AiAssistantExpression.Happy
        ) {
            1f
        } else {
            0f
        },
        animationSpec = if (animationsEnabled) chevronSpec else snap(),
        label = "ai_avatar_left_chevron",
    )
    val rightChevronState = animateFloatAsState(
        targetValue = if (effectiveExpression == AiAssistantExpression.Happy) 1f else 0f,
        animationSpec = if (animationsEnabled) chevronSpec else snap(),
        label = "ai_avatar_right_chevron",
    )
    val eyePath = remember { Path() }

    val dragOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (!interactive && onClick != null && pressed) PRESS_SCALE else 1f,
        animationSpec = if (animationsEnabled) spatialSpec else snap(),
        label = "ai_avatar_press_scale",
    )

    val bodyPath = remember { PathParser().parsePathString(BODY_PATH_DATA).toPath() }
    val interactionModifier = when {
        interactive -> Modifier.pointerInput(animationsEnabled, maxDragPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()

                var totalTravel = 0f
                var wasUp = false
                var rawDrag = if (animationsEnabled) {
                    invertRubberBand(dragOffset.value, maxDragPx)
                } else {
                    Offset.Zero
                }

                isDragging = false
                if (animationsEnabled) {
                    coroutineScope.launch { dragOffset.stop() }
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break

                        if (!change.pressed) {
                            wasUp = true
                            change.consume()
                            break
                        }

                        val delta = change.positionChange()
                        if (delta != Offset.Zero) {
                            totalTravel += delta.getDistance()
                            if (!isDragging && totalTravel > viewConfiguration.touchSlop) {
                                isDragging = true
                            }
                            change.consume()
                            if (animationsEnabled) {
                                rawDrag += delta
                                val damped = applyRubberBand(rawDrag, maxDragPx)
                                coroutineScope.launch { dragOffset.snapTo(damped) }
                            }
                        }
                    }
                } finally {
                    isDragging = false
                    if (wasUp && totalTravel <= viewConfiguration.touchSlop) {
                        currentOnClick?.invoke()
                    }
                    coroutineScope.launch {
                        if (animationsEnabled) {
                            dragOffset.animateTo(
                                targetValue = Offset.Zero,
                                animationSpec = spring(dampingRatio = 0.58f, stiffness = 380f),
                            )
                        } else {
                            dragOffset.snapTo(Offset.Zero)
                        }
                    }
                }
            }
        }

        onClick != null -> Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )

        else -> Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                if (!interactive) {
                    scaleX = pressScale
                    scaleY = pressScale
                }
            }
            .then(interactionModifier),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val scale = size.minDimension / VIEWPORT_SIZE
            val offsetX = (size.width - VIEWPORT_SIZE * scale) / 2f
            val offsetY = (size.height - VIEWPORT_SIZE * scale) / 2f

            val currentDrag = if (interactive && animationsEnabled) dragOffset.value else Offset.Zero
            val pullX = if (maxDragPx > 0f) currentDrag.x / maxDragPx else 0f
            val pullY = if (maxDragPx > 0f) currentDrag.y / maxDragPx else 0f
            val pullMag = hypot(pullX, pullY).coerceAtMost(1.3f)
            val pullAngleDeg = if (pullMag > 0.001f) {
                Math.toDegrees(atan2(pullY.toDouble(), pullX.toDouble())).toFloat()
            } else {
                0f
            }
            val stretchAlongDrag = 1f + DRAG_STRETCH_MAX * pullMag
            val squashPerpDrag = 1f / (1f + DRAG_SQUASH_MAX * pullMag)
            val tiltDeg = (pullX * DRAG_MAX_TILT_DEG).coerceIn(
                -DRAG_MAX_TILT_DEG * 1.3f,
                DRAG_MAX_TILT_DEG * 1.3f,
            )

            val pose = thinkingPose
            val thinkWeight = pose.blendWeight.coerceIn(0f, 1f)
            val combinedTiltDeg = tiltDeg + pose.tiltDegrees

            withTransform({
                translate(left = offsetX + currentDrag.x, top = offsetY + currentDrag.y)
                scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                if (abs(pose.translateX) > 0.01f || abs(pose.translateY) > 0.01f) {
                    translate(left = pose.translateX, top = pose.translateY)
                }
                val pivot = Offset(VIEWPORT_CENTER, VIEWPORT_CENTER)
                if (pullMag > 0.001f) {
                    rotate(degrees = pullAngleDeg, pivot = pivot)
                    scale(scaleX = stretchAlongDrag, scaleY = squashPerpDrag, pivot = pivot)
                    rotate(degrees = -pullAngleDeg, pivot = pivot)
                }
                if (abs(combinedTiltDeg) > 0.01f) {
                    rotate(degrees = combinedTiltDeg, pivot = pivot)
                }
                if (abs(pose.scaleX - 1f) > 0.001f || abs(pose.scaleY - 1f) > 0.001f) {
                    scale(scaleX = pose.scaleX, scaleY = pose.scaleY, pivot = pivot)
                }
            }) {
                if (abs(pose.bodySpinDegrees % 360f) > 0.01f) {
                    withTransform({
                        rotate(
                            degrees = pose.bodySpinDegrees,
                            pivot = Offset(VIEWPORT_CENTER, VIEWPORT_CENTER),
                        )
                    }) {
                        drawPath(path = bodyPath, color = bodyColor)
                    }
                } else {
                    drawPath(path = bodyPath, color = bodyColor)
                }

                val gazeWeight = gazeBlendState.value.coerceIn(0f, 1f)
                val baseEyeX = lerp(eyeOffsetXState.value, pose.eyeOffsetX, thinkWeight)
                val baseEyeY = lerp(eyeOffsetYState.value, pose.eyeOffsetY, thinkWeight)
                val eyeOffsetX = lerp(baseEyeX, gazeEyeX, gazeWeight)
                val currentEyeCenterY = EYE_CENTER_Y + lerp(baseEyeY, gazeEyeY, gazeWeight)
                val allowAutoBlink = effectiveExpression != AiAssistantExpression.Wink &&
                    effectiveExpression != AiAssistantExpression.Happy
                val blinkWeight = if (allowAutoBlink) autoBlinkFactor.value.coerceIn(0f, 1f) else 0f
                val baseLeftHeight = lerp(eyeHeightState.value, pose.leftEyeHeight, thinkWeight)
                val baseRightHeight = lerp(eyeHeightState.value, pose.rightEyeHeight, thinkWeight)
                val leftEyeHeight = lerp(baseLeftHeight, EYE_BLINK_HEIGHT, blinkWeight)
                val rightEyeHeight = lerp(baseRightHeight, EYE_BLINK_HEIGHT, blinkWeight)

                drawMorphingEye(
                    eyePath = eyePath,
                    capsuleCenterX = LEFT_EYE_CENTER_X + eyeOffsetX,
                    capsuleCenterY = currentEyeCenterY,
                    capsuleHeight = leftEyeHeight,
                    chevronTop = LEFT_CHEVRON_TOP,
                    chevronMid = LEFT_CHEVRON_MID,
                    chevronBottom = LEFT_CHEVRON_BOTTOM,
                    progress = leftChevronState.value,
                    color = eyeColor,
                )
                drawMorphingEye(
                    eyePath = eyePath,
                    capsuleCenterX = RIGHT_EYE_CENTER_X + eyeOffsetX,
                    capsuleCenterY = currentEyeCenterY,
                    capsuleHeight = rightEyeHeight,
                    chevronTop = RIGHT_CHEVRON_TOP,
                    chevronMid = RIGHT_CHEVRON_MID,
                    chevronBottom = RIGHT_CHEVRON_BOTTOM,
                    progress = rightChevronState.value,
                    color = eyeColor,
                )
            }
        }
    }
}

private fun applyRubberBand(raw: Offset, maxOffsetPx: Float): Offset {
    val d = raw.getDistance()
    if (d <= 0f || maxOffsetPx <= 0f) return Offset.Zero
    val damped = (maxOffsetPx * d) / (d + maxOffsetPx * DRAG_RESISTANCE)
    return raw * (damped / d)
}

private fun invertRubberBand(damped: Offset, maxOffsetPx: Float): Offset {
    if (maxOffsetPx <= 0f) return Offset.Zero
    val r = damped.getDistance().coerceAtMost(maxOffsetPx * 0.95f)
    if (r <= 0f) return Offset.Zero
    val rawDist = (r * maxOffsetPx * DRAG_RESISTANCE) / (maxOffsetPx - r)
    return damped * (rawDist / r)
}

private fun DrawScope.drawMorphingEye(
    eyePath: Path,
    capsuleCenterX: Float,
    capsuleCenterY: Float,
    capsuleHeight: Float,
    chevronTop: Offset,
    chevronMid: Offset,
    chevronBottom: Offset,
    progress: Float,
    color: Color,
) {
    if (abs(progress) < MORPH_FLAT_EPSILON) {
        drawCapsuleEye(
            centerX = capsuleCenterX,
            centerY = capsuleCenterY,
            height = capsuleHeight,
            color = color,
        )
        return
    }

    val halfSeg = ((capsuleHeight - EYE_WIDTH) / 2f).coerceAtLeast(0f)
    val top = lerp(Offset(capsuleCenterX, capsuleCenterY - halfSeg), chevronTop, progress)
    val mid = lerp(Offset(capsuleCenterX, capsuleCenterY), chevronMid, progress)
    val bottom = lerp(Offset(capsuleCenterX, capsuleCenterY + halfSeg), chevronBottom, progress)
    val strokeWidth = lerp(EYE_WIDTH, CHEVRON_STROKE_WIDTH, progress.coerceIn(0f, 1f))

    eyePath.rewind()
    eyePath.moveTo(top.x, top.y)
    eyePath.lineTo(mid.x, mid.y)
    eyePath.lineTo(bottom.x, bottom.y)
    drawPath(
        path = eyePath,
        color = color,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

private fun DrawScope.drawCapsuleEye(
    centerX: Float,
    centerY: Float,
    height: Float,
    color: Color,
) {
    val radius = min(EYE_WIDTH, height) / 2f
    drawRoundRect(
        color = color,
        topLeft = Offset(centerX - EYE_WIDTH / 2f, centerY - height / 2f),
        size = Size(EYE_WIDTH, height),
        cornerRadius = CornerRadius(radius, radius),
    )
}

internal fun computeAvatarGazeEyeOffset(
    deltaX: Float,
    deltaY: Float,
    referenceDistancePx: Float,
    maxShiftX: Float,
    maxShiftY: Float,
): Offset {
    val dist = hypot(deltaX, deltaY)
    if (dist <= 0.5f || referenceDistancePx <= 0f) return Offset.Zero
    val strength = (dist / referenceDistancePx).coerceIn(0f, 1f)
    return Offset(
        x = (deltaX / dist) * maxShiftX * strength,
        y = (deltaY / dist) * maxShiftY * strength,
    )
}

internal fun computeFocusedCropGazeOffset(
    baseCardOffset: Offset,
    cropBox: AiNormalizedCropBox?,
    scanSpanXPx: Float,
    scanSpanYPx: Float,
): Offset {
    if (cropBox == null) return baseCardOffset
    val centerX = (cropBox.x + cropBox.width / 2f).coerceIn(0f, 1f)
    val centerY = (cropBox.y + cropBox.height / 2f).coerceIn(0f, 1f)
    return Offset(
        x = baseCardOffset.x + (centerX - 0.5f) * scanSpanXPx,
        y = baseCardOffset.y + (centerY - 0.5f) * scanSpanYPx,
    )
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun lerp(start: Offset, stop: Offset, fraction: Float): Offset =
    Offset(
        x = lerp(start.x, stop.x, fraction),
        y = lerp(start.y, stop.y, fraction),
    )

private const val VIEWPORT_SIZE = 296f
private const val VIEWPORT_CENTER = VIEWPORT_SIZE / 2f
private const val LEFT_EYE_CENTER_X = 103.5f
private const val RIGHT_EYE_CENTER_X = 192.5f
private const val EYE_CENTER_Y = 147.5f
private const val EYE_WIDTH = 33f
private const val EYE_DEFAULT_HEIGHT = 61f
private const val EYE_INSPECT_SQUINT_HEIGHT = 46f
private const val EYE_BLINK_HEIGHT = 21f
private const val EYE_SHIFT_X = 22f
private const val EYE_SHIFT_Y = 14f

private const val CHEVRON_STROKE_WIDTH = 29.0724f
private const val MORPH_FLAT_EPSILON = 0.002f
private val LEFT_CHEVRON_TOP = Offset(96.0f, 130.558f)
private val LEFT_CHEVRON_MID = Offset(113.443f, 148.0f)
private val LEFT_CHEVRON_BOTTOM = Offset(96.0f, 165.443f)
private val RIGHT_CHEVRON_TOP = Offset(198.0f, 130.557f)
private val RIGHT_CHEVRON_MID = Offset(180.557f, 148.0f)
private val RIGHT_CHEVRON_BOTTOM = Offset(198.0f, 165.442f)

private const val IDLE_BLINK_MIN_MS = 2_000L
private const val IDLE_BLINK_MAX_MS = 5_200L
private const val IDLE_BLINK_HOLD_MS = 55L
private const val PRESS_SCALE = 0.94f

private val DRAG_MAX_OFFSET = 9.dp
private val GAZE_REFERENCE_DISTANCE = 96.dp
private const val GAZE_FOLLOW_DAMPING = 14f
private const val DRAG_RESISTANCE = 2.0f
private const val DRAG_STRETCH_MAX = 0.06f
private const val DRAG_SQUASH_MAX = 0.045f
private const val DRAG_MAX_TILT_DEG = 3.5f

private const val BODY_PATH_DATA =
    "M21 148C7.9 132.34 0 112.13 0 90.0601C0 40.3201 40.11 0 89.6 0C111.99 0 132.47 8.25991 148.17 21.9099C163.84 8.25991 184.27 0 206.61 0C255.98 0 296 40.3201 296 90.0601C296 112.13 288.12 132.34 275.05 148C288.12 163.66 296 183.87 296 205.94C296 255.68 255.98 296 206.61 296C184.27 296 163.84 287.74 148.17 274.09C132.47 287.74 111.99 296 89.6 296C40.11 296 0 255.68 0 205.94C0 183.87 7.9 163.66 21 148Z"

@Preview(name = "AI Avatar Thinking", showBackground = true)
@Composable
private fun AiAssistantAvatarThinkingPreview() {
    StarScheduleTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Box(modifier = Modifier.padding(32.dp)) {
                AiAssistantAvatar(
                    thinking = true,
                    interactive = true,
                    modifier = Modifier.size(136.dp),
                )
            }
        }
    }
}
