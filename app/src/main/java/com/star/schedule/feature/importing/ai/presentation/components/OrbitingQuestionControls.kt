package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

    val activeQuestion = pendingQuestion ?: renderedQuestion ?: return
    val isInteractive = pendingQuestion != null
    val request = activeQuestion.request
    val darkTheme = isSystemInDarkTheme()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    var selectedOptions by rememberSaveable(
        activeQuestion.id,
        stateSaver = SelectedOptionsListSaver,
    ) {
        mutableStateOf(emptyList())
    }
    var customInput by rememberSaveable(activeQuestion.id) { mutableStateOf("") }
    var inputExpanded by rememberSaveable(activeQuestion.id) {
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
    val optionStaggerCap = minOf(request.options.size, 5) * OPTION_STAGGER_STEP_MS
    val actionRowDelayMs = if (request.options.isNotEmpty()) {
        OPTION_BASE_DELAY_MS + optionStaggerCap + ACTION_ROW_EXTRA_DELAY_MS
    } else {
        OPTION_BASE_DELAY_MS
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
                    val p = if (isInteractive) 1f else exitProgress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -exitOffsetPx * (1f - p)
                    val s = EXIT_END_SCALE + (1f - EXIT_END_SCALE) * p
                    scaleX = s
                    scaleY = s
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
                                animationsEnabled = animationsEnabled,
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
            val hasAnswer = composeAskUserAnswer(orderedSelected, customInput) != null

            StaggeredFloatInItem(
                itemKey = activeQuestion.id to "action",
                delayMillis = actionRowDelayMs,
                initialOffsetY = 16.dp,
                initialScale = 0.94f,
                animationsEnabled = animationsEnabled,
            ) {
                MorphingQuestionActionBar(
                    questionId = activeQuestion.id,
                    hasOptions = request.options.isNotEmpty(),
                    hasSelectedOptions = selectedOptions.isNotEmpty(),
                    hasAnswer = hasAnswer,
                    isInteractive = isInteractive,
                    inputExpanded = inputExpanded,
                    onExpandChange = { expanded ->
                        if (!expanded) {
                            focusManager.clearFocus()
                        }
                        inputExpanded = expanded
                    },
                    customInput = customInput,
                    onCustomInputChange = { customInput = it },
                    onSubmit = submitComposed,
                    focusRequester = focusRequester,
                    darkTheme = darkTheme,
                    animationsEnabled = animationsEnabled,
                )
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
    var hasFloatedIn by rememberSaveable(itemKey) { mutableStateOf(false) }
    val skipAnimation = !animationsEnabled || hasFloatedIn
    val progress = remember(itemKey) { Animatable(if (skipAnimation) 1f else 0f) }

    LaunchedEffect(itemKey, animationsEnabled) {
        if (!animationsEnabled || hasFloatedIn) {
            hasFloatedIn = true
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (delayMillis > 0L) {
            delay(delayMillis)
        }
        hasFloatedIn = true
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
    animationsEnabled: Boolean,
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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = selected,
                enter = if (animationsEnabled) {
                    expandHorizontally(
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        expandFrom = Alignment.Start,
                    ) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleIn(
                        initialScale = 0.72f,
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    )
                } else {
                    EnterTransition.None
                },
                exit = if (animationsEnabled) {
                    shrinkHorizontally(
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        shrinkTowards = Alignment.Start,
                    ) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleOut(
                        targetScale = 0.72f,
                        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                    )
                } else {
                    ExitTransition.None
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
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
internal fun capsuleContainerColor(darkTheme: Boolean) = if (darkTheme) {
    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
} else {
    MaterialTheme.colorScheme.surfaceBright.copy(alpha = 0.82f)
}

@Composable
internal fun capsuleBorderColor(darkTheme: Boolean) = MaterialTheme.colorScheme.outlineVariant.copy(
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

internal val QUESTION_CONTROLS_MAX_WIDTH = 420.dp
private val SelectedOptionsListSaver = listSaver<List<String>, String>(
    save = { it },
    restore = { it.toList() },
)
private val EXIT_OFFSET_Y = 10.dp
private const val EXIT_END_SCALE = 0.96f
private const val EXIT_DURATION_MS = 180

private const val OPTION_BASE_DELAY_MS = 95L
private const val OPTION_STAGGER_STEP_MS = 45L
private const val MAX_OPTION_STAGGER_MS = 225L
private const val ACTION_ROW_EXTRA_DELAY_MS = 35L
