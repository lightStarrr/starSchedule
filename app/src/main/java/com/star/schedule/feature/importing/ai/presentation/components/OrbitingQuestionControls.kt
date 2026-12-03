package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.star.schedule.R
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.importing.ai.presentation.AiPendingQuestion
import kotlinx.coroutines.delay

/**
 * 方案二（无底极简悬浮流）问答控件：
 * 紧接在底部 [OrbitingPromptQuote] 下方，无外层弹窗底板，
 * 采用纯 GPU `graphicsLayer` 驱动逐项错落上浮淡入（Staggered Float-In）与平滑淡出，
 * 避免高度裁剪动画引起的卡顿感。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OrbitingQuestionControls(
    pendingQuestion: AiPendingQuestion?,
    onSubmitAnswer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val density = LocalDensity.current

    var renderedQuestion by remember { mutableStateOf(pendingQuestion) }
    val exitProgress = remember { Animatable(if (pendingQuestion != null) 1f else 0f) }

    LaunchedEffect(pendingQuestion?.id, animationsEnabled) {
        if (pendingQuestion != null) {
            exitProgress.snapTo(1f)
            renderedQuestion = pendingQuestion
        } else if (renderedQuestion != null) {
            if (!animationsEnabled) {
                exitProgress.snapTo(0f)
                renderedQuestion = null
            } else {
                exitProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = EXIT_DURATION_MS, easing = FastOutSlowInEasing),
                )
                renderedQuestion = null
            }
        }
    }

    val activeQuestion = renderedQuestion ?: return
    val isInteractive = pendingQuestion != null
    val request = activeQuestion.request
    val darkTheme = isSystemInDarkTheme()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    var selectedOptions by remember(activeQuestion.id) { mutableStateOf(emptyList<String>()) }
    var customInput by remember(activeQuestion.id) { mutableStateOf("") }
    var inputExpanded by remember(activeQuestion.id) {
        mutableStateOf(request.options.isEmpty())
    }

    val submitComposed: () -> Unit = {
        if (isInteractive) {
            val orderedSelected = request.options.filter { it in selectedOptions }
            val composed = composeAskUserAnswer(orderedSelected, customInput)
            if (composed != null) {
                focusManager.clearFocus()
                onSubmitAnswer(composed)
            }
        }
    }

    LaunchedEffect(activeQuestion.id, inputExpanded, isInteractive) {
        if (isInteractive && inputExpanded) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val exitOffsetPx = with(density) { EXIT_OFFSET_Y.toPx() }
    val hasContext = !request.context?.trim().isNullOrEmpty()
    val optionStaggerCap = minOf(request.options.size, 5) * OPTION_STAGGER_STEP_MS
    val actionRowDelayMs = if (request.options.isNotEmpty()) {
        OPTION_BASE_DELAY_MS + optionStaggerCap + ACTION_ROW_EXTRA_DELAY_MS
    } else if (hasContext) {
        CONTEXT_DELAY_MS + 65L
    } else {
        CONTEXT_DELAY_MS
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = QUESTION_CONTROLS_MAX_WIDTH)
                .graphicsLayer {
                    val p = exitProgress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -exitOffsetPx * (1f - p)
                    val s = EXIT_END_SCALE + (1f - EXIT_END_SCALE) * p
                    scaleX = s
                    scaleY = s
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            request.context?.trim()?.takeIf { it.isNotEmpty() }?.let { contextNote ->
                StaggeredFloatInItem(
                    itemKey = activeQuestion.id,
                    delayMillis = CONTEXT_DELAY_MS,
                    initialOffsetY = 12.dp,
                    initialScale = 0.96f,
                    animationsEnabled = animationsEnabled,
                ) {
                    Text(
                        text = contextNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (darkTheme) 0.88f else 0.84f,
                        ),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }

            if (request.options.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    request.options.forEachIndexed { index, option ->
                        val selected = option in selectedOptions
                        val optionDelay = OPTION_BASE_DELAY_MS +
                            (index * OPTION_STAGGER_STEP_MS).coerceAtMost(MAX_OPTION_STAGGER_MS)
                        StaggeredFloatInItem(
                            itemKey = activeQuestion.id to index,
                            delayMillis = optionDelay,
                            initialOffsetY = 18.dp,
                            initialScale = 0.92f,
                            animationsEnabled = animationsEnabled,
                        ) {
                            OptionCapsule(
                                label = option,
                                selected = selected,
                                enabled = isInteractive,
                                darkTheme = darkTheme,
                                onClick = {
                                    selectedOptions = if (request.allowMultiple) {
                                        if (selected) selectedOptions - option else selectedOptions + option
                                    } else {
                                        if (selected) emptyList() else listOf(option)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            val orderedSelected = request.options.filter { it in selectedOptions }
            val canSubmit = isInteractive && composeAskUserAnswer(orderedSelected, customInput) != null

            StaggeredFloatInItem(
                itemKey = activeQuestion.id to "action",
                delayMillis = actionRowDelayMs,
                initialOffsetY = 16.dp,
                initialScale = 0.94f,
                animationsEnabled = animationsEnabled,
            ) {
                if (!inputExpanded) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val toggleLabel = if (selectedOptions.isEmpty()) {
                            stringResource(R.string.ai_recognize_question_custom_input)
                        } else {
                            stringResource(R.string.ai_recognize_question_add_note)
                        }
                        Surface(
                            onClick = { if (isInteractive) inputExpanded = true },
                            enabled = isInteractive,
                            shape = CircleShape,
                            color = capsuleContainerColor(darkTheme = darkTheme),
                            border = BorderStroke(1.dp, capsuleBorderColor(darkTheme = darkTheme)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = toggleLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = canSubmit,
                            enter = if (animationsEnabled) {
                                fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                                    scaleIn(
                                        initialScale = 0.88f,
                                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                                    )
                            } else {
                                fadeIn()
                            },
                            exit = if (animationsEnabled) {
                                fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                                    scaleOut(
                                        targetScale = 0.88f,
                                        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                                    )
                            } else {
                                fadeOut()
                            },
                        ) {
                            Surface(
                                onClick = submitComposed,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.ai_recognize_question_send),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = capsuleContainerColor(darkTheme = darkTheme),
                        border = BorderStroke(1.dp, capsuleBorderColor(darkTheme = darkTheme)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (request.options.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        inputExpanded = false
                                    },
                                    enabled = isInteractive,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.ai_recognize_question_collapse_input),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(10.dp))
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 34.dp, max = 92.dp)
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                BasicTextField(
                                    value = customInput,
                                    onValueChange = { customInput = it },
                                    enabled = isInteractive,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    maxLines = 3,
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { submitComposed() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester),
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

                            Spacer(Modifier.width(6.dp))

                            Surface(
                                onClick = submitComposed,
                                enabled = canSubmit,
                                shape = CircleShape,
                                color = if (canSubmit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = stringResource(R.string.ai_recognize_question_send),
                                        tint = if (canSubmit) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
                                        },
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StaggeredFloatInItem(
    itemKey: Any?,
    delayMillis: Long,
    initialOffsetY: Dp,
    initialScale: Float,
    animationsEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val initialOffsetPx = with(density) { initialOffsetY.toPx() }
    val progress = remember(itemKey) { Animatable(if (animationsEnabled) 0f else 1f) }

    LaunchedEffect(itemKey, animationsEnabled) {
        if (!animationsEnabled) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (delayMillis > 0L) {
            delay(delayMillis)
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 280f),
        )
    }

    Box(
        modifier = Modifier.graphicsLayer {
            val p = progress.value
            alpha = p.coerceIn(0f, 1f)
            translationY = initialOffsetPx * (1f - p)
            val s = initialScale + (1f - initialScale) * p
            scaleX = s
            scaleY = s
        },
    ) {
        content()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionCapsule(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f)
        } else {
            capsuleContainerColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "option_capsule_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
        } else {
            capsuleBorderColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "option_capsule_border",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "option_capsule_fg",
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun capsuleContainerColor(darkTheme: Boolean) = if (darkTheme) {
    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
} else {
    MaterialTheme.colorScheme.surfaceBright.copy(alpha = 0.82f)
}

@Composable
private fun capsuleBorderColor(darkTheme: Boolean) = MaterialTheme.colorScheme.outlineVariant.copy(
    alpha = if (darkTheme) 0.46f else 0.56f,
)

/**
 * 组合用户勾选的选项与自定义补充说明；全空时返回 null。
 */
internal fun composeAskUserAnswer(
    selectedOptions: List<String>,
    customInput: String,
): String? {
    val cleanOptions = selectedOptions.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
    val cleanInput = customInput.trim()
    return when {
        cleanOptions.isNotEmpty() && cleanInput.isNotEmpty() ->
            "${cleanOptions.joinToString("、")}；补充：$cleanInput"

        cleanOptions.isNotEmpty() -> cleanOptions.joinToString("、")
        cleanInput.isNotEmpty() -> cleanInput
        else -> null
    }
}

private val QUESTION_CONTROLS_MAX_WIDTH = 420.dp
private val EXIT_OFFSET_Y = 10.dp
private const val EXIT_END_SCALE = 0.96f
private const val EXIT_DURATION_MS = 180

private const val CONTEXT_DELAY_MS = 60L
private const val OPTION_BASE_DELAY_MS = 95L
private const val OPTION_STAGGER_STEP_MS = 45L
private const val MAX_OPTION_STAGGER_MS = 225L
private const val ACTION_ROW_EXTRA_DELAY_MS = 35L
