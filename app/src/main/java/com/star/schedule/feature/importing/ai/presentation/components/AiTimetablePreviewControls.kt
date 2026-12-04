package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.star.schedule.R
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 识别预览页底部无底悬浮交互栏：
 * 支持一键勾选常见修改建议、点击「提出修改意见…」胶囊弹簧形变展开为全宽输入框，
 * 或在无修改草稿时直接点击右侧主胶囊「✓ 接受课表」完成落库导入。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AiTimetablePreviewControls(
    sessionId: Long,
    visible: Boolean,
    isApplying: Boolean,
    prefillRequestToken: Long,
    prefillText: String,
    onPrefillConsumed: (Long) -> Unit,
    onSubmitRevision: (String) -> Unit,
    onAcceptTimetable: () -> Unit,
    onInputExpandedChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val darkTheme = isSystemInDarkTheme()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    var keepRendered by remember { mutableStateOf(visible) }
    val enterExitProgress = remember { Animatable(if (visible) 1f else 0f) }

    LaunchedEffect(visible, animationsEnabled) {
        if (visible) {
            keepRendered = true
            if (!animationsEnabled) {
                enterExitProgress.snapTo(1f)
            } else {
                enterExitProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 260f),
                )
            }
        } else if (keepRendered) {
            if (!animationsEnabled) {
                enterExitProgress.snapTo(0f)
            } else {
                enterExitProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            }
            keepRendered = false
        }
    }

    if (!visible && !keepRendered) return
    val isInteractive = visible && !isApplying

    val quickChips = listOf(
        stringResource(R.string.ai_recognize_preview_chip_time),
        stringResource(R.string.ai_recognize_preview_chip_weeks),
        stringResource(R.string.ai_recognize_preview_chip_location),
    )

    var selectedChips by rememberSaveable(
        sessionId,
        stateSaver = PreviewChipListSaver,
    ) {
        mutableStateOf(emptyList())
    }
    var customInput by rememberSaveable(sessionId) { mutableStateOf("") }
    var inputExpanded by rememberSaveable(sessionId) { mutableStateOf(false) }

    LaunchedEffect(inputExpanded) {
        onInputExpandedChanged?.invoke(inputExpanded)
        if (isInteractive && inputExpanded) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(prefillRequestToken) {
        if (prefillRequestToken > 0L && prefillText.isNotEmpty()) {
            onPrefillConsumed(prefillRequestToken)
            if (!customInput.startsWith(prefillText)) {
                customInput = if (customInput.isBlank()) prefillText else "$prefillText$customInput"
            }
            inputExpanded = true
        }
    }

    val composedRevision = composeAskUserAnswer(
        selectedOptions = quickChips.filter { it in selectedChips },
        customInput = customInput,
    )
    val hasDraftRevision = composedRevision != null

    val submitRevisionNow: () -> Unit = {
        if (isInteractive && composedRevision != null) {
            focusManager.clearFocus()
            onSubmitRevision(composedRevision)
        }
    }

    val handlePrimaryRightClick: () -> Unit = {
        if (isInteractive) {
            if (composedRevision != null) {
                submitRevisionNow()
            } else {
                focusManager.clearFocus()
                onAcceptTimetable()
            }
        }
    }

    val exitSlidePx = with(density) { 16.dp.toPx() }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = QUESTION_CONTROLS_MAX_WIDTH)
                .graphicsLayer {
                    val p = enterExitProgress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = exitSlidePx * (1f - p)
                    val s = 0.96f + 0.04f * p
                    scaleX = s
                    scaleY = s
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickChips.forEachIndexed { index, chip ->
                    key(chip) {
                        val isSelected = chip in selectedChips
                        PreviewStaggeredFloatIn(
                            itemKey = "$sessionId:$index",
                            delayMillis = 40L + index * 38L,
                            animationsEnabled = animationsEnabled,
                        ) {
                            PreviewQuickChip(
                                label = chip,
                                selected = isSelected,
                                enabled = isInteractive,
                                darkTheme = darkTheme,
                                onClick = {
                                    selectedChips = if (isSelected) {
                                        selectedChips - chip
                                    } else {
                                        selectedChips + chip
                                    }
                                },
                            )
                        }
                    }
                }
            }

            PreviewStaggeredFloatIn(
                itemKey = "$sessionId:action_bar",
                delayMillis = 155L,
                animationsEnabled = animationsEnabled,
            ) {
                MorphingPreviewActionBar(
                    sessionId = sessionId,
                    hasSelectedChips = selectedChips.isNotEmpty(),
                    hasDraftRevision = hasDraftRevision,
                    isInteractive = isInteractive,
                    isApplying = isApplying,
                    inputExpanded = inputExpanded,
                    onExpandChange = { expanded ->
                        if (!expanded) focusManager.clearFocus()
                        inputExpanded = expanded
                    },
                    customInput = customInput,
                    onCustomInputChange = { customInput = it },
                    onSubmitRevision = submitRevisionNow,
                    onPrimaryRightClick = handlePrimaryRightClick,
                    focusRequester = focusRequester,
                    darkTheme = darkTheme,
                    animationsEnabled = animationsEnabled,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorphingPreviewActionBar(
    sessionId: Long,
    hasSelectedChips: Boolean,
    hasDraftRevision: Boolean,
    isInteractive: Boolean,
    isApplying: Boolean,
    inputExpanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    customInput: String,
    onCustomInputChange: (String) -> Unit,
    onSubmitRevision: () -> Unit,
    onPrimaryRightClick: () -> Unit,
    focusRequester: FocusRequester,
    darkTheme: Boolean,
    animationsEnabled: Boolean,
) {
    val density = LocalDensity.current
    val expandProgress = remember(sessionId) { Animatable(if (inputExpanded) 1f else 0f) }
    var inputFocused by remember(sessionId) { mutableStateOf(false) }

    LaunchedEffect(inputExpanded, animationsEnabled) {
        if (!inputExpanded) inputFocused = false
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

    val toggleLabel = if (!hasSelectedChips) {
        stringResource(R.string.ai_recognize_preview_propose_edit)
    } else {
        stringResource(R.string.ai_recognize_preview_add_edit_note)
    }
    val canSendEdit = isInteractive && hasDraftRevision
    val morphShape = remember { RoundedCornerShape(24.dp) }
    val focusedInput = inputExpanded && inputFocused
    val backdropBorderColor by animateColorAsState(
        targetValue = if (focusedInput) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
        } else {
            capsuleBorderColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_bar_border",
    )
    val backdropBorderWidth = if (focusedInput) 1.5.dp else 1.dp

    val expandedSendContainerColor by animateColorAsState(
        targetValue = if (canSendEdit) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_expanded_send_bg",
    )
    val expandedSendIconColor by animateColorAsState(
        targetValue = if (canSendEdit) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_expanded_send_fg",
    )

    val availableMidWidthRef = remember { floatArrayOf(0f) }
    val gapPx = with(density) { 10.dp.toPx() }
    val hPadPx = with(density) { 6.dp.toPx() }
    val vPadPx = with(density) { 6.dp.toPx() }
    val textEndGapPx = with(density) { 6.dp.toPx() }

    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            // 0: 胶囊 ↔ 全宽输入栏底板（严格遵守 clip -> clickable 顺序避免四角水波纹溢出）
            Box(
                modifier = Modifier
                    .testTag(PREVIEW_MORPH_SURFACE_TAG)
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

            // 1: 收起态左侧「提出修改意见…」内容
            Row(
                modifier = Modifier
                    .graphicsLayer {
                        val e = expandProgress.value
                        alpha = questionCollapsedContentAlpha(e)
                        val s = 1f - 0.06f * e.coerceIn(0f, 1f)
                        scaleX = s
                        scaleY = s
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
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

            // 2: 展开态左侧收起按钮
            Box(
                modifier = Modifier.graphicsLayer {
                    val a = questionExpandedContentAlpha(expandProgress.value)
                    alpha = a
                    val s = 0.86f + 0.14f * a
                    scaleX = s
                    scaleY = s
                },
            ) {
                IconButton(
                    onClick = { onExpandChange(false) },
                    enabled = isInteractive && inputExpanded,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.ai_recognize_question_collapse_input),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // 3: 展开态中间输入框
            Box(
                modifier = Modifier
                    .drawWithContent {
                        expandProgress.value
                        val clipRight = availableMidWidthRef[0].coerceAtLeast(0f)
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
                    keyboardActions = KeyboardActions(onSend = { onSubmitRevision() }),
                    modifier = Modifier
                        .testTag(PREVIEW_EDIT_TEXT_FIELD_TAG)
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { inputFocused = it.isFocused },
                    decorationBox = { innerTextField ->
                        if (customInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.ai_recognize_preview_edit_placeholder),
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
                onClick = onSubmitRevision,
                enabled = canSendEdit && inputExpanded,
                shape = CircleShape,
                color = expandedSendContainerColor,
                modifier = Modifier
                    .graphicsLayer {
                        val a = questionExpandedContentAlpha(expandProgress.value)
                        alpha = a
                        val s = 0.86f + 0.14f * a
                        scaleX = s
                        scaleY = s
                    }
                    .size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = stringResource(R.string.ai_recognize_preview_send_edit),
                        tint = expandedSendIconColor,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            // 5: 收起态右侧主操作胶囊（无修改草稿时为「✓ 接受课表」，有修改草稿时切换为「发送修改 ↑」）
            Surface(
                onClick = onPrimaryRightClick,
                enabled = isInteractive && !inputExpanded,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .testTag(PREVIEW_PRIMARY_RIGHT_TAG)
                    .graphicsLayer {
                        val e = expandProgress.value
                        alpha = questionCollapsedSendAlpha(sendReveal = 1f, expandProgress = e)
                        val scale = questionCollapsedSendScale(sendReveal = 1f, expandProgress = e)
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                val primaryLabel = when {
                    isApplying -> stringResource(R.string.ai_recognize_preview_applying)
                    hasDraftRevision -> stringResource(R.string.ai_recognize_preview_send_edit)
                    else -> stringResource(R.string.ai_recognize_preview_accept)
                }
                val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                AnimatedContent(
                    targetState = hasDraftRevision to primaryLabel,
                    transitionSpec = {
                        (fadeIn(effects) + slideInVertically { it / 3 }) togetherWith
                            (fadeOut(effects) + slideOutVertically { -it / 3 }) using
                            SizeTransform(clip = false)
                    },
                    label = "preview_primary_right_content",
                ) { (isSendMode, label) ->
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isSendMode) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        if (isSendMode) {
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
            sendReveal = 1f,
            expandProgress = expandProgress.value,
        )

        val morphWidthInt = metrics.morphWidthPx.roundToInt().coerceAtLeast(0)
        val morphHeightInt = metrics.morphHeightPx.roundToInt().coerceAtLeast(0)
        val containerHeightInt = metrics.containerHeightPx.roundToInt().coerceAtLeast(0)
        val surfacePlaceable = measurables[0].measure(
            Constraints.fixed(morphWidthInt, morphHeightInt),
        )

        val currentMidAvailable = (
            metrics.morphWidthPx - hPadPx * 2f - leadPlaceable.width - textEndGapPx - trailPlaceable.width
            ).coerceAtLeast(0f)
        availableMidWidthRef[0] = currentMidAvailable

        val morphLeftInt = metrics.morphLeftPx.roundToInt()
        val morphTopInt = ((containerHeightInt - morphHeightInt) / 2f).roundToInt()

        layout(maxWidthPx, containerHeightInt) {
            surfacePlaceable.place(morphLeftInt, morphTopInt)
            if (metrics.collapsedAlpha > 0.004f) {
                collapsedPlaceable.place(
                    x = morphLeftInt + ((morphWidthInt - collapsedPlaceable.width) / 2f).roundToInt(),
                    y = morphTopInt + ((morphHeightInt - collapsedPlaceable.height) / 2f).roundToInt(),
                )
            }
            if (metrics.expandedAlpha > 0.004f) {
                val leadX = morphLeftInt + hPadInt
                val leadY = morphTopInt + ((morphHeightInt - leadPlaceable.height) / 2f).roundToInt()
                leadPlaceable.place(leadX, leadY)

                val textX = leadX + leadPlaceable.width
                val textY = morphTopInt + ((morphHeightInt - textPlaceable.height) / 2f).roundToInt()
                textPlaceable.place(textX, textY)

                val trailX = morphLeftInt + morphWidthInt - hPadInt - trailPlaceable.width
                val trailY = morphTopInt + ((morphHeightInt - trailPlaceable.height) / 2f).roundToInt()
                trailPlaceable.place(trailX, trailY)
            }
            if (metrics.sendAlpha > 0.004f) {
                val sendX = metrics.sendLeftPx.roundToInt()
                val sendY = ((containerHeightInt - sendPlaceable.height) / 2f).roundToInt()
                sendPlaceable.place(sendX, sendY)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewQuickChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            capsuleContainerColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_chip_bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_chip_fg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        } else {
            capsuleBorderColor(darkTheme = darkTheme)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "preview_chip_border",
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(effectsSpec) + scaleIn(effectsSpec, initialScale = 0.7f) +
                    expandHorizontally(expandFrom = Alignment.Start),
                exit = fadeOut(effectsSpec) + scaleOut(effectsSpec, targetScale = 0.7f) +
                    shrinkHorizontally(shrinkTowards = Alignment.Start),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PreviewStaggeredFloatIn(
    itemKey: Any,
    delayMillis: Long,
    animationsEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val slideOffsetPx = with(density) { 12.dp.toPx() }
    var hasFloatedIn by rememberSaveable(itemKey) { mutableStateOf(false) }
    val alphaAnim = remember(itemKey) { Animatable(if (!animationsEnabled || hasFloatedIn) 1f else 0f) }
    val offsetAnim = remember(itemKey) { Animatable(if (!animationsEnabled || hasFloatedIn) 0f else 1f) }

    LaunchedEffect(itemKey, animationsEnabled) {
        if (!animationsEnabled || hasFloatedIn) {
            hasFloatedIn = true
            alphaAnim.snapTo(1f)
            offsetAnim.snapTo(0f)
            return@LaunchedEffect
        }
        delay(delayMillis)
        launch {
            alphaAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            )
        }
        offsetAnim.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        )
        hasFloatedIn = true
    }

    Box(
        modifier = Modifier.graphicsLayer {
            val a = alphaAnim.value.coerceIn(0f, 1f)
            val o = offsetAnim.value
            alpha = a
            translationY = slideOffsetPx * o
            val s = 0.94f + 0.06f * (1f - o).coerceIn(0f, 1.08f)
            scaleX = s
            scaleY = s
        },
    ) {
        content()
    }
}

private val PreviewChipListSaver = listSaver<List<String>, String>(
    save = { it },
    restore = { it.toList() },
)

internal const val PREVIEW_MORPH_SURFACE_TAG = "ai_preview_morph_surface"
internal const val PREVIEW_EDIT_TEXT_FIELD_TAG = "ai_preview_edit_text_field"
internal const val PREVIEW_PRIMARY_RIGHT_TAG = "ai_preview_primary_right"
