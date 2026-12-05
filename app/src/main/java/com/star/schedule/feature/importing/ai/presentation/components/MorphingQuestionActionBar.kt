package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.OpticalButtonDefaults
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.OpticalLabel
import com.star.schedule.core.designsystem.component.OpticalLabelLayout
import com.star.schedule.core.designsystem.component.rememberIconOpticalMetrics
import com.star.schedule.core.designsystem.component.rememberResolvedOpticalIconSize
import com.star.schedule.core.designsystem.optical.OpticalIconScale
import kotlin.math.roundToInt

/**
 * 问答底部交互栏：
 * 将收起态的“自己输入… / 补充说明…”胶囊、勾选选项后的横向左移让位与右侧“发送”胶囊，
 * 以及点击展开的全宽多行输入栏统一在同一连续布局空间内平滑形变过渡。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MorphingQuestionActionBar(
    questionId: Long,
    hasOptions: Boolean,
    hasSelectedOptions: Boolean,
    hasAnswer: Boolean,
    isInteractive: Boolean,
    inputExpanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    customInput: String,
    onCustomInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    focusRequester: FocusRequester,
    darkTheme: Boolean,
    animationsEnabled: Boolean,
) {
    val density = LocalDensity.current
    val expandProgress = remember(questionId) { Animatable(if (inputExpanded) 1f else 0f) }
    val sendReveal = remember(questionId) { Animatable(if (hasAnswer) 1f else 0f) }
    var inputFocused by remember(questionId) { mutableStateOf(false) }

    LaunchedEffect(inputExpanded, animationsEnabled) {
        if (!inputExpanded) {
            inputFocused = false
        }
        val target = if (inputExpanded) 1f else 0f
        if (!animationsEnabled) {
            expandProgress.snapTo(target)
        } else {
            expandProgress.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 290f),
            )
        }
    }

    LaunchedEffect(hasAnswer, animationsEnabled) {
        val target = if (hasAnswer) 1f else 0f
        if (!animationsEnabled) {
            sendReveal.snapTo(target)
        } else {
            sendReveal.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 310f),
            )
        }
    }

    val toggleLabel = if (!hasSelectedOptions) {
        stringResource(R.string.ai_recognize_question_custom_input)
    } else {
        stringResource(R.string.ai_recognize_question_add_note)
    }
    val canSubmit = isInteractive && hasAnswer

    val morphShape = remember { RoundedCornerShape(24.dp) }
    val focusedInput = inputExpanded && inputFocused
    val backdropBorderColor by animateColorAsState(
        targetValue = if (focusedInput) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
        } else {
            capsuleBorderColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "question_bar_border",
    )
    val backdropBorderWidth = if (focusedInput) 1.5.dp else 1.dp

    val expandedSendContainerColor by animateColorAsState(
        targetValue = if (canSubmit) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "expanded_send_bg",
    )
    val expandedSendIconColor by animateColorAsState(
        targetValue = if (canSubmit) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "expanded_send_fg",
    )
    val expandedSendBounceScale by animateFloatAsState(
        targetValue = if (canSubmit) 1f else 0.94f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "expanded_send_scale",
    )

    val availableMidWidthHolder = remember { FloatValueHolder(0f) }
    val gapPx = with(density) { ACTION_PILL_GAP.toPx() }
    val hPadPx = with(density) { EXPANDED_BAR_HORIZONTAL_PADDING.toPx() }
    val vPadPx = with(density) { EXPANDED_BAR_VERTICAL_PADDING.toPx() }
    val textEndGapPx = with(density) { EXPANDED_TEXT_END_GAP.toPx() }

    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            // 0: 胶囊 ↔ 全宽输入栏的统一形变底板（clip 在 clickable 前，防止四角水波纹溢出）
            Box(
                modifier = Modifier
                    .testTag(QUESTION_ACTION_MORPH_SURFACE_TAG)
                    .clip(morphShape)
                    .background(capsuleContainerColor(darkTheme = darkTheme))
                    .border(backdropBorderWidth, backdropBorderColor, morphShape)
                    .then(
                        if (!inputExpanded) {
                            Modifier.clickable(
                                enabled = isInteractive,
                                role = Role.Button,
                                onClickLabel = toggleLabel,
                                onClick = { onExpandChange(true) },
                            )
                        } else {
                            Modifier
                        },
                    ),
            )

            // 1: 收起态胶囊内容（编辑图标 + 动态切换文案，前置图标侧收紧补偿）
            val editMetrics = rememberIconOpticalMetrics(Icons.Rounded.Edit)
            val editIconSize = rememberResolvedOpticalIconSize(
                style = MaterialTheme.typography.labelLarge,
                iconScale = OpticalIconScale.Small,
            )
            val collapsedPadding = OpticalButtonDefaults.contentPaddingFromMetrics(
                baseStart = 14.dp,
                baseEnd = 14.dp,
                vertical = 9.dp,
                leadingIconSize = editIconSize,
                leadingMetrics = editMetrics,
            )
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        val e = expandProgress.value
                        alpha = questionCollapsedContentAlpha(e)
                        val s = 1f - 0.06f * e.coerceIn(0f, 1f)
                        scaleX = s
                        scaleY = s
                    }
                    .padding(collapsedPadding),
                contentAlignment = Alignment.Center,
            ) {
                OpticalLabelLayout(
                    referenceFontSize = MaterialTheme.typography.labelLarge.fontSize,
                    leadingMetrics = editMetrics,
                    singleLineOpticalCenter = true,
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(editIconSize),
                        )
                    },
                ) {
                    if (animationsEnabled) {
                        val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                        AnimatedContent(
                            targetState = toggleLabel,
                            transitionSpec = {
                                (fadeIn(effectsSpec) + slideInVertically { it / 3 }) togetherWith
                                    (fadeOut(effectsSpec) + slideOutVertically { -it / 3 }) using
                                    SizeTransform(clip = false)
                            },
                            label = "question_toggle_label",
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            text = toggleLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 2: 展开态左侧收起按钮（无预设选项时保留等距留白）
            Box(
                modifier = Modifier.graphicsLayer {
                    val a = questionExpandedContentAlpha(expandProgress.value)
                    alpha = a
                    val s = 0.86f + 0.14f * a
                    scaleX = s
                    scaleY = s
                },
            ) {
                if (hasOptions) {
                    IconButton(
                        onClick = { onExpandChange(false) },
                        enabled = isInteractive && inputExpanded,
                        modifier = Modifier.size(34.dp),
                    ) {
                        OpticalIcon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.ai_recognize_question_collapse_input),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            size = 18.dp,
                        )
                    }
                } else {
                    Spacer(Modifier.width(10.dp))
                }
            }

            // 3: 展开态中间输入框（始终按全宽文本区宽度测量，避免形变途中换行抖动）
            Box(
                modifier = Modifier
                    .drawWithContent {
                        expandProgress.value
                        val clipRight = availableMidWidthHolder.value.coerceAtLeast(0f)
                        if (clipRight > 0.5f) {
                            clipRect(left = 0f, top = 0f, right = clipRight, bottom = size.height) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                    .graphicsLayer {
                        alpha = questionExpandedContentAlpha(expandProgress.value)
                    }
                    .heightIn(min = 34.dp, max = 92.dp)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = customInput,
                    onValueChange = onCustomInputChange,
                    enabled = isInteractive && inputExpanded,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    maxLines = 3,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                    modifier = Modifier
                        .testTag(QUESTION_ACTION_TEXT_FIELD_TAG)
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { inputFocused = it.isFocused },
                    decorationBox = { innerTextField ->
                        if (customInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.ai_recognize_question_input_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            )
                        }
                        innerTextField()
                    },
                )
            }

            // 4: 展开态右侧圆形发送按钮
            Surface(
                onClick = onSubmit,
                enabled = canSubmit && inputExpanded,
                shape = CircleShape,
                color = expandedSendContainerColor,
                modifier = Modifier
                    .graphicsLayer {
                        val a = questionExpandedContentAlpha(expandProgress.value)
                        alpha = a
                        val s = (0.86f + 0.14f * a) * expandedSendBounceScale
                        scaleX = s
                        scaleY = s
                    }
                    .size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    OpticalIcon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = stringResource(R.string.ai_recognize_question_send),
                        tint = expandedSendIconColor,
                        size = 17.dp,
                    )
                }
            }

            // 5: 收起态右侧“发送”主色胶囊（后置纸飞机侧收紧补偿）
            val sendPadding = OpticalButtonDefaults.contentPadding(
                baseHorizontal = 16.dp,
                vertical = 9.dp,
                trailingIcon = Icons.AutoMirrored.Rounded.Send,
                textStyle = MaterialTheme.typography.labelLarge,
                iconScale = OpticalIconScale.Small,
            )
            Surface(
                onClick = onSubmit,
                enabled = canSubmit && !inputExpanded,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.graphicsLayer {
                    val sReveal = sendReveal.value
                    val e = expandProgress.value
                    alpha = questionCollapsedSendAlpha(sendReveal = sReveal, expandProgress = e)
                    val scale = questionCollapsedSendScale(sendReveal = sReveal, expandProgress = e)
                    scaleX = scale
                    scaleY = scale
                },
            ) {
                Box(
                    modifier = Modifier.padding(sendPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    OpticalLabel(
                        text = stringResource(R.string.ai_recognize_question_send),
                        trailingIcon = Icons.AutoMirrored.Rounded.Send,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        iconScale = OpticalIconScale.Small,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val maxWidthPx = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            with(density) { QUESTION_CONTROLS_MAX_WIDTH.roundToPx() }
        }
        val looseConstraints = Constraints(maxWidth = maxWidthPx)

        val collapsedPlaceable = measurables[1].measure(looseConstraints)
        val leadPlaceable = measurables[2].measure(looseConstraints)
        val trailPlaceable = measurables[4].measure(looseConstraints)
        val sendPlaceable = measurables[5].measure(looseConstraints)

        val hPadInt = hPadPx.roundToInt()
        val vPadInt = vPadPx.roundToInt()
        val textEndGapInt = textEndGapPx.roundToInt()
        val fullTextWidthPx = (
            maxWidthPx - hPadInt * 2 - leadPlaceable.width - textEndGapInt - trailPlaceable.width
            ).coerceAtLeast(0)
        val textPlaceable = measurables[3].measure(Constraints.fixedWidth(fullTextWidthPx))

        val expandedBarHeightPx = maxOf(
            leadPlaceable.height,
            trailPlaceable.height,
            textPlaceable.height,
        ) + vPadInt * 2

        val metrics = computeQuestionActionBarLayout(
            maxWidthPx = maxWidthPx.toFloat(),
            collapsedPillWidthPx = collapsedPlaceable.width.toFloat(),
            collapsedPillHeightPx = collapsedPlaceable.height.toFloat(),
            sendPillWidthPx = sendPlaceable.width.toFloat(),
            sendPillHeightPx = sendPlaceable.height.toFloat(),
            expandedBarHeightPx = expandedBarHeightPx.toFloat(),
            gapPx = gapPx,
            expandedHorizontalPadPx = hPadPx,
            sendReveal = sendReveal.value,
            expandProgress = expandProgress.value,
        )

        val morphWidthInt = metrics.morphWidthPx.roundToInt().coerceAtLeast(0)
        val morphHeightInt = metrics.morphHeightPx.roundToInt().coerceAtLeast(0)
        val containerHeightInt = metrics.containerHeightPx.roundToInt().coerceAtLeast(0)

        availableMidWidthHolder.value = (
            metrics.morphWidthPx - hPadPx * 2f - leadPlaceable.width - textEndGapPx - trailPlaceable.width
            ).coerceAtLeast(0f)

        val backdropPlaceable = measurables[0].measure(
            Constraints.fixed(morphWidthInt, morphHeightInt),
        )

        val morphLeftInt = metrics.morphLeftPx.roundToInt()
        val morphTopInt = ((containerHeightInt - morphHeightInt) * 0.5f).roundToInt()
        val showCollapsed = !inputExpanded || metrics.collapsedAlpha > 0.001f
        val showExpanded = inputExpanded || metrics.expandedAlpha > 0.001f
        val showSendPill = metrics.sendAlpha > 0.001f

        layout(maxWidthPx, containerHeightInt) {
            backdropPlaceable.placeRelative(morphLeftInt, morphTopInt)

            if (showCollapsed) {
                val cx = morphLeftInt + ((morphWidthInt - collapsedPlaceable.width) * 0.5f).roundToInt()
                val cy = morphTopInt + ((morphHeightInt - collapsedPlaceable.height) * 0.5f).roundToInt()
                collapsedPlaceable.placeRelative(cx, cy)
            }

            if (showExpanded) {
                val leadX = morphLeftInt + hPadInt
                val leadY = morphTopInt + ((morphHeightInt - leadPlaceable.height) * 0.5f).roundToInt()
                leadPlaceable.placeRelative(leadX, leadY)

                val textX = leadX + leadPlaceable.width
                val textY = morphTopInt + ((morphHeightInt - textPlaceable.height) * 0.5f).roundToInt()
                textPlaceable.placeRelative(textX, textY)

                val trailX = morphLeftInt + morphWidthInt - hPadInt - trailPlaceable.width
                val trailY = morphTopInt + ((morphHeightInt - trailPlaceable.height) * 0.5f).roundToInt()
                trailPlaceable.placeRelative(trailX, trailY)
            }

            if (showSendPill) {
                val sx = metrics.sendLeftPx.roundToInt()
                val sy = ((containerHeightInt - sendPlaceable.height) * 0.5f).roundToInt()
                sendPlaceable.placeRelative(sx, sy)
            }
        }
    }
}

private class FloatValueHolder(var value: Float)

internal data class QuestionActionBarMetrics(
    val morphLeftPx: Float,
    val morphWidthPx: Float,
    val morphHeightPx: Float,
    val containerHeightPx: Float,
    val sendLeftPx: Float,
    val collapsedAlpha: Float,
    val expandedAlpha: Float,
    val sendAlpha: Float,
    val sendScale: Float,
)

/**
 * 纯几何与透明度插值计算：
 * 1. 收起态勾选/取消选项时（[sendReveal] 0 <-> 1），“自己输入… / 补充说明…”胶囊从水平居中平滑左移让位，
 *    同时右侧“发送”胶囊无跳变浮现/收起（包含间距连续插值，消除 10dp 首尾瞬跳）；
 * 2. 点击展开/收起输入框时（[expandProgress] 0 <-> 1），胶囊从当前实时坐标平滑拉伸为全宽输入栏或原路收回。
 */
internal fun computeQuestionActionBarLayout(
    maxWidthPx: Float,
    collapsedPillWidthPx: Float,
    collapsedPillHeightPx: Float,
    sendPillWidthPx: Float,
    sendPillHeightPx: Float,
    expandedBarHeightPx: Float,
    gapPx: Float,
    expandedHorizontalPadPx: Float = 0f,
    sendReveal: Float,
    expandProgress: Float,
): QuestionActionBarMetrics {
    val safeMaxW = maxWidthPx.coerceAtLeast(0f)
    val safeCollapsedW = collapsedPillWidthPx.coerceIn(0f, safeMaxW)
    val safeSendW = sendPillWidthPx.coerceIn(0f, safeMaxW)
    val safeCollapsedH = collapsedPillHeightPx.coerceAtLeast(0f)
    val safeSendH = sendPillHeightPx.coerceAtLeast(0f)
    val safeExpandedH = expandedBarHeightPx.coerceAtLeast(safeCollapsedH)

    // 允许轻微弹簧回弹，但严格守住下界 0 与容器宽度上界
    val sLayout = sendReveal.coerceIn(0f, 1.06f)
    val sClamped = sendReveal.coerceIn(0f, 1f)
    val eClamped = expandProgress.coerceIn(0f, 1f)

    val maxExtraSlotPx = (safeMaxW - safeCollapsedW).coerceAtLeast(0f)
    val allocatedSendSlotPx = ((gapPx.coerceAtLeast(0f) + safeSendW) * sLayout)
        .coerceAtMost(maxExtraSlotPx)
    val groupWidthPx = safeCollapsedW + allocatedSendSlotPx
    val collapsedLeftPx = (safeMaxW - groupWidthPx) * 0.5f
    val collapsedRightPx = collapsedLeftPx + safeCollapsedW

    val morphLeftPx = lerpFloat(collapsedLeftPx, 0f, eClamped)
    val morphRightPx = lerpFloat(collapsedRightPx, safeMaxW, eClamped)
    val morphWidthPx = (morphRightPx - morphLeftPx).coerceIn(0f, safeMaxW)
    val morphHeightPx = lerpFloat(safeCollapsedH, safeExpandedH, eClamped)

    val maxSendLeftPx = (safeMaxW - safeSendW).coerceAtLeast(0f)
    val startSendLeftPx = (collapsedRightPx - safeSendW * 0.15f).coerceIn(0f, maxSendLeftPx)
    val targetSendLeftPx = (collapsedRightPx + gapPx.coerceAtLeast(0f)).coerceIn(0f, maxSendLeftPx)
    val collapsedSendLeftPx = lerpFloat(startSendLeftPx, targetSendLeftPx, sClamped)
    val expandedAbsorbSendLeftPx = (safeMaxW - safeSendW - expandedHorizontalPadPx.coerceAtLeast(0f))
        .coerceIn(0f, maxSendLeftPx)
    val sendLeftPx = lerpFloat(collapsedSendLeftPx, expandedAbsorbSendLeftPx, eClamped)

    val collapsedAlpha = questionCollapsedContentAlpha(expandProgress)
    val expandedAlpha = questionExpandedContentAlpha(expandProgress)
    val sendAlpha = questionCollapsedSendAlpha(sendReveal = sendReveal, expandProgress = expandProgress)
    val sendScale = questionCollapsedSendScale(sendReveal = sendReveal, expandProgress = expandProgress)

    val containerHeightPx = if (sendAlpha > 0.005f) {
        maxOf(morphHeightPx, safeSendH)
    } else {
        morphHeightPx
    }

    return QuestionActionBarMetrics(
        morphLeftPx = morphLeftPx,
        morphWidthPx = morphWidthPx,
        morphHeightPx = morphHeightPx,
        containerHeightPx = containerHeightPx,
        sendLeftPx = sendLeftPx,
        collapsedAlpha = collapsedAlpha,
        expandedAlpha = expandedAlpha,
        sendAlpha = sendAlpha,
        sendScale = sendScale,
    )
}

internal fun questionCollapsedContentAlpha(expandProgress: Float): Float =
    (1f - expandProgress.coerceIn(0f, 1f) / 0.42f).coerceIn(0f, 1f)

internal fun questionExpandedContentAlpha(expandProgress: Float): Float =
    ((expandProgress.coerceIn(0f, 1f) - 0.22f) / 0.62f).coerceIn(0f, 1f)

internal fun questionCollapsedSendAlpha(sendReveal: Float, expandProgress: Float): Float {
    val revealAlpha = ((sendReveal.coerceIn(0f, 1f) - 0.08f) / 0.92f).coerceIn(0f, 1f)
    val collapseFactor = (1f - expandProgress.coerceIn(0f, 1f) / 0.42f).coerceIn(0f, 1f)
    return revealAlpha * collapseFactor
}

internal fun questionCollapsedSendScale(sendReveal: Float, expandProgress: Float): Float {
    val revealScale = 0.84f + 0.16f * sendReveal.coerceIn(0f, 1.05f)
    val absorbScale = lerpFloat(1f, 0.84f, expandProgress.coerceIn(0f, 1f))
    return revealScale * absorbScale
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private val ACTION_PILL_GAP = 10.dp
private val EXPANDED_BAR_HORIZONTAL_PADDING = 6.dp
private val EXPANDED_BAR_VERTICAL_PADDING = 6.dp
private val EXPANDED_TEXT_END_GAP = 6.dp

internal const val QUESTION_ACTION_MORPH_SURFACE_TAG = "question_action_morph_surface"
internal const val QUESTION_ACTION_TEXT_FIELD_TAG = "question_action_text_field"

