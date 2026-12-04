package com.star.schedule.feature.importing.ai.presentation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.CircleBackButton
import com.star.schedule.core.designsystem.component.CookieActionButton
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.importing.ai.domain.AI_SUPPORTED_DOCUMENT_MIME_TYPES
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.ai.domain.resolveAiDocumentKind
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentSourceKind
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiVisualCropRegion
import com.star.schedule.feature.importing.ai.domain.tool.formatAiToolAttachmentShortName
import com.star.schedule.feature.importing.ai.domain.tool.resolveAiVisualCropRegion
import com.star.schedule.feature.importing.ai.presentation.components.AiAssistantAvatar
import com.star.schedule.feature.importing.ai.presentation.components.AiAssistantExpression
import com.star.schedule.feature.importing.ai.presentation.components.AiTimetablePreviewControls
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentOrbitOverlay
import com.star.schedule.feature.importing.ai.presentation.components.FloatingOrbitMode
import com.star.schedule.feature.importing.ai.presentation.components.IndexedPreviewCourse
import com.star.schedule.feature.importing.ai.presentation.components.MAX_FLOATING_ATTACHMENTS
import com.star.schedule.feature.importing.ai.presentation.components.OrbitingPromptQuote
import com.star.schedule.feature.importing.ai.presentation.components.OrbitingQuestionControls
import com.star.schedule.feature.importing.ai.presentation.components.PreviewCellTone
import com.star.schedule.feature.importing.ai.presentation.components.PreviewCourseBottomSheet
import com.star.schedule.feature.importing.ai.presentation.components.PrismRadialAurora
import com.star.schedule.feature.importing.ai.presentation.components.TimetableCondensationField
import com.star.schedule.feature.importing.ai.presentation.components.buildTimetableCondensationField
import com.star.schedule.feature.importing.ai.presentation.components.computeFocusedCropGazeOffset
import com.star.schedule.feature.importing.ai.presentation.components.createFloatingDocumentItem
import com.star.schedule.feature.importing.ai.presentation.components.createFloatingPhotoItem
import com.star.schedule.feature.importing.ai.presentation.components.formatWeeksCompact
import com.star.schedule.feature.importing.ai.presentation.components.resolveAvatarThinkingDelayMs
import com.star.schedule.feature.importing.ai.presentation.components.resolveClusterCoursesForCell
import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 从截图或文字中识别导入页：
 * 先在屏幕正中显示随机眨眼的角色，随后角色上浮缩小，从光晕展开输入框，最后下方旋转放大出现继续按钮。
 *
 * 页面不响应 IME inset（配合 Manifest `adjustNothing`），确保弹出键盘时整页布局与按钮位置稳定不重排。
 */
@Composable
fun AiRecognizeImportRoute(
    viewModel: AiRecognizeImportViewModel,
    onBack: () -> Unit,
    onImported: () -> Unit = onBack,
) {
    val runState by viewModel.uiState.collectAsStateWithLifecycle()
    val draftState by viewModel.draftState.collectAsStateWithLifecycle()

    LaunchedEffect(runState) {
        if (runState is AiRecognizeRunUiState.Accepted) {
            onImported()
        }
    }

    AiRecognizeImportScreen(
        runState = runState,
        draftState = draftState,
        onMarkIntroPlayed = viewModel::markIntroPlayed,
        onMarkPreviewRevealed = viewModel::markPreviewRevealed,
        onInputTextChange = viewModel::updateInputText,
        onAddAttachments = viewModel::addAttachments,
        onRemoveAttachment = viewModel::removeAttachment,
        onConsumeTerminalToast = viewModel::consumeTerminalToast,
        onStartRecognition = viewModel::startRecognition,
        onAnswerQuestion = viewModel::answerPendingQuestion,
        onUpdatePreviewCourse = viewModel::updatePreviewCourse,
        onDeletePreviewCourse = viewModel::deletePreviewCourse,
        onSubmitPreviewRevision = viewModel::submitPreviewRevision,
        onAcceptTimetable = viewModel::acceptRecognizedTimetable,
        onCancelRecognition = viewModel::cancelRecognition,
        onBack = onBack,
    )
}

private enum class AiRecognizeStage {
    Input,
    Orbiting,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiRecognizeImportScreen(
    runState: AiRecognizeRunUiState,
    draftState: AiRecognizeDraftUiState,
    onMarkIntroPlayed: () -> Unit,
    onMarkPreviewRevealed: (Long) -> Unit,
    onInputTextChange: (String) -> Unit,
    onAddAttachments: (List<FloatingAttachmentItem>, Long) -> Unit,
    onRemoveAttachment: (Long) -> Unit,
    onConsumeTerminalToast: (Long) -> Unit,
    onStartRecognition: (String, List<FloatingAttachmentItem>) -> Unit,
    onAnswerQuestion: (String) -> Unit,
    onUpdatePreviewCourse: (Int, ImportedCourse) -> Boolean,
    onDeletePreviewCourse: (Int) -> Boolean,
    onSubmitPreviewRevision: (String) -> Unit,
    onAcceptTimetable: () -> Unit,
    onCancelRecognition: () -> Unit,
    onBack: () -> Unit,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val stage = if (draftState.inOrbitStage) {
        AiRecognizeStage.Orbiting
    } else {
        AiRecognizeStage.Input
    }
    val hasPlayedIntro = draftState.hasPlayedIntro
    val inputText = draftState.inputText
    val attachments = draftState.attachments
    val nextAttachmentId = draftState.nextAttachmentId
    val currentAttachments by rememberUpdatedState(attachments)
    val currentNextAttachmentId by rememberUpdatedState(nextAttachmentId)
    var inputFocused by remember { mutableStateOf(false) }

    val handleBack: () -> Unit = {
        if (stage == AiRecognizeStage.Orbiting) {
            onCancelRecognition()
        } else {
            onBack()
        }
    }
    BackHandler(enabled = stage == AiRecognizeStage.Orbiting) {
        onCancelRecognition()
    }

    LaunchedEffect(draftState.terminalToastToken, draftState.terminalToast, stage) {
        if (stage != AiRecognizeStage.Orbiting) return@LaunchedEffect
        val toastToken = draftState.terminalToastToken
        val toast = draftState.terminalToast
        if (toastToken == 0L || toast == null) return@LaunchedEffect
        onConsumeTerminalToast(toastToken)
        when (toast) {
            is AiRecognizeToastMessage.Done -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ai_recognize_log_done, toast.rounds),
                    Toast.LENGTH_SHORT,
                ).show()
            }

            is AiRecognizeToastMessage.Failed -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ai_recognize_log_failed, toast.message),
                    Toast.LENGTH_LONG,
                ).show()
            }

            AiRecognizeToastMessage.SaveFailed -> {
                Toast.makeText(
                    context,
                    R.string.ai_recognize_preview_save_failed,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_FLOATING_ATTACHMENTS),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val existingAttachments = currentAttachments
        val existingUris = existingAttachments.mapNotNullTo(HashSet()) { it.uri }
        val usedSlots = existingAttachments.mapTo(HashSet()) { it.slotIndex }
        val remainingCapacity = (MAX_FLOATING_ATTACHMENTS - existingAttachments.size).coerceAtLeast(0)
        if (remainingCapacity == 0) {
            Toast.makeText(
                context,
                context.getString(R.string.ai_recognize_attachment_limit, MAX_FLOATING_ATTACHMENTS),
                Toast.LENGTH_SHORT,
            ).show()
            return@rememberLauncherForActivityResult
        }

        val additions = mutableListOf<FloatingAttachmentItem>()
        var currentId = currentNextAttachmentId
        var truncatedByLimit = false
        for (uri in uris) {
            if (!existingUris.add(uri)) continue
            if (additions.size >= remainingCapacity) {
                truncatedByLimit = true
                break
            }
            val nextSlot = (0 until MAX_FLOATING_ATTACHMENTS).firstOrNull { it !in usedSlots } ?: break
            usedSlots.add(nextSlot)
            additions += createFloatingPhotoItem(
                id = currentId++,
                uri = uri,
                slotIndex = nextSlot,
            )
        }
        if (additions.isNotEmpty()) {
            onAddAttachments(additions, currentId)
        }
        if (truncatedByLimit) {
            Toast.makeText(
                context,
                context.getString(R.string.ai_recognize_attachment_limit, MAX_FLOATING_ATTACHMENTS),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val resolvedDocs = withContext(Dispatchers.IO) {
                uris.map { uri -> querySupportedDocument(context, uri) }
            }
            val existingAttachments = currentAttachments
            val existingUris = existingAttachments.mapNotNullTo(HashSet()) { it.uri }
            val usedSlots = existingAttachments.mapTo(HashSet()) { it.slotIndex }
            val remainingCapacity = (MAX_FLOATING_ATTACHMENTS - existingAttachments.size).coerceAtLeast(0)

            val additions = mutableListOf<FloatingAttachmentItem>()
            var currentId = currentNextAttachmentId
            var hasUnsupported = false
            var truncatedByLimit = false

            for (doc in resolvedDocs) {
                if (doc.kind == null) {
                    hasUnsupported = true
                    continue
                }
                if (!existingUris.add(doc.uri)) continue
                if (additions.size >= remainingCapacity) {
                    truncatedByLimit = true
                    break
                }
                val nextSlot = (0 until MAX_FLOATING_ATTACHMENTS).firstOrNull { it !in usedSlots } ?: break
                usedSlots.add(nextSlot)
                additions += createFloatingDocumentItem(
                    id = currentId++,
                    uri = doc.uri,
                    slotIndex = nextSlot,
                    kind = doc.kind,
                    displayName = doc.displayName,
                )
            }

            if (additions.isNotEmpty()) {
                onAddAttachments(additions, currentId)
            }
            when {
                hasUnsupported -> Toast.makeText(
                    context,
                    R.string.ai_recognize_unsupported_file,
                    Toast.LENGTH_SHORT,
                ).show()

                truncatedByLimit -> Toast.makeText(
                    context,
                    context.getString(R.string.ai_recognize_attachment_limit, MAX_FLOATING_ATTACHMENTS),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val settledRestTarget = if (stage == AiRecognizeStage.Input) 1f else 0f
    val startAtRest = !animationsEnabled || hasPlayedIntro
    val avatarFloat = remember { Animatable(if (startAtRest) settledRestTarget else 0f) }
    val fieldExpand = remember { Animatable(if (startAtRest) settledRestTarget else 0f) }
    val buttonEnter = remember { Animatable(if (startAtRest) settledRestTarget else 0f) }
    var auroraRevealed by remember {
        mutableStateOf(!animationsEnabled || hasPlayedIntro || stage == AiRecognizeStage.Orbiting)
    }
    var lastAnimatedStage by remember {
        mutableStateOf(if (hasPlayedIntro) stage else null)
    }

    LaunchedEffect(stage, animationsEnabled) {
        val target = if (stage == AiRecognizeStage.Input) 1f else 0f
        if (!animationsEnabled || lastAnimatedStage == stage) {
            avatarFloat.snapTo(target)
            fieldExpand.snapTo(target)
            buttonEnter.snapTo(target)
            auroraRevealed = true
            onMarkIntroPlayed()
            lastAnimatedStage = stage
            return@LaunchedEffect
        }
        val isInitialIntro = !hasPlayedIntro && lastAnimatedStage == null
        lastAnimatedStage = stage
        when (stage) {
            AiRecognizeStage.Input -> {
                if (!isInitialIntro) {
                    auroraRevealed = true
                }
                if (isInitialIntro) {
                    delay(AVATAR_INTRO_HOLD_MS)
                }
                coroutineScope {
                    launch {
                        avatarFloat.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 260f),
                        )
                    }
                    launch {
                        delay(if (isInitialIntro) FIELD_EXPAND_DELAY_MS else RETURN_FIELD_EXPAND_DELAY_MS)
                        fieldExpand.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 240f),
                        )
                    }
                    if (isInitialIntro) {
                        launch {
                            delay(AURORA_REVEAL_DELAY_MS)
                            auroraRevealed = true
                        }
                    }
                    launch {
                        delay(if (isInitialIntro) BUTTON_ENTER_DELAY_MS else RETURN_BUTTON_ENTER_DELAY_MS)
                        buttonEnter.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = 220f),
                        )
                    }
                }
                onMarkIntroPlayed()
            }

            AiRecognizeStage.Orbiting -> {
                onMarkIntroPlayed()
                auroraRevealed = true
                coroutineScope {
                    launch {
                        fieldExpand.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.92f, stiffness = 360f),
                        )
                    }
                    launch {
                        buttonEnter.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.90f, stiffness = 340f),
                        )
                    }
                    launch {
                        delay(ORBIT_AVATAR_RETURN_DELAY_MS)
                        avatarFloat.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = 230f),
                        )
                    }
                }
            }
        }
    }

    val activeQuestion = if (stage == AiRecognizeStage.Orbiting) runState.pendingQuestion else null
    val focusedAttachmentItemId = if (stage == AiRecognizeStage.Orbiting && activeQuestion == null) {
        runState.focusedAttachmentItemId
    } else {
        null
    }
    val focusedCropBox = if (focusedAttachmentItemId != null) {
        runState.focusedCropBox
    } else {
        null
    }
    val activeFileTool = if (focusedAttachmentItemId != null) {
        (runState.orbitCaption as? AiOrbitCaption.Tool)?.activity
    } else {
        null
    }
    val isRunningWithoutQuestion = stage == AiRecognizeStage.Orbiting &&
        runState is AiRecognizeRunUiState.Running &&
        activeQuestion == null
    var isAvatarThinking by remember { mutableStateOf(false) }

    LaunchedEffect(isRunningWithoutQuestion, focusedAttachmentItemId, focusedCropBox, activeFileTool) {
        val delayMs = resolveAvatarThinkingDelayMs(
            isRunningWithoutQuestion = isRunningWithoutQuestion,
            focusedAttachmentItemId = focusedAttachmentItemId,
        )
        if (delayMs == null) {
            isAvatarThinking = false
            return@LaunchedEffect
        }
        if (focusedAttachmentItemId != null) {
            isAvatarThinking = false
            delay(delayMs)
            isAvatarThinking = true
        } else if (!isAvatarThinking) {
            delay(delayMs)
            isAvatarThinking = true
        }
    }

    val currentFocusedAttachmentItemId by rememberUpdatedState(focusedAttachmentItemId)
    val currentFocusedCropBox by rememberUpdatedState(focusedCropBox)
    val gazeCropScanSpanXPx = with(density) { GAZE_CROP_SCAN_SPAN_X.toPx() }
    val gazeCropScanSpanYPx = with(density) { GAZE_CROP_SCAN_SPAN_Y.toPx() }
    val inspectAvatarLeanYPx = with(density) { INSPECT_AVATAR_LEAN_Y.toPx() }
    val inspectLeanState = animateFloatAsState(
        targetValue = if (focusedCropBox != null && !isAvatarThinking) 1f else 0f,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.82f, stiffness = 280f)
        } else {
            snap()
        },
        label = "ai_inspect_lean",
    )
    val itemOffsetProviders = remember { HashMap<Long, () -> Offset>() }
    val questionLiftState = animateFloatAsState(
        targetValue = if (activeQuestion != null) 1f else 0f,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.84f, stiffness = 250f)
        } else {
            snap()
        },
        label = "ai_question_lift",
    )

    val currentPreview = if (stage == AiRecognizeStage.Orbiting) {
        runState as? AiRecognizeRunUiState.PreviewReady
    } else {
        null
    }
    var retainedPreview by remember { mutableStateOf(currentPreview) }
    if (currentPreview != null) {
        retainedPreview = currentPreview
    } else if (stage == AiRecognizeStage.Input) {
        retainedPreview = null
    }

    val alreadyRevealedOnInit = currentPreview != null &&
        draftState.revealedPreviewSessionId == currentPreview.sessionId
    val previewAvatarFly = remember { Animatable(if (alreadyRevealedOnInit) 1f else 0f) }
    val condenseAnim = remember { Animatable(if (alreadyRevealedOnInit) 1f else 0f) }
    val monoAnim = remember { Animatable(if (alreadyRevealedOnInit) 1f else 0f) }
    var previewControlsVisible by remember { mutableStateOf(alreadyRevealedOnInit) }
    var previewInputExpanded by remember { mutableStateOf(false) }
    var inspectingCourseIndices by rememberSaveable(
        currentPreview?.sessionId,
        stateSaver = PreviewIntListSaver,
    ) {
        mutableStateOf(emptyList())
    }
    var inspectingSlotDay by rememberSaveable(currentPreview?.sessionId) { mutableIntStateOf(1) }
    var inspectingSlotPeriods by rememberSaveable(currentPreview?.sessionId) { mutableStateOf("") }
    var prefillRequestToken by rememberSaveable { mutableLongStateOf(0L) }
    var prefillText by rememberSaveable { mutableStateOf("") }

    val expression = when {
        stage == AiRecognizeStage.Input && (inputFocused || inputText.isNotEmpty()) ->
            AiAssistantExpression.LookDown
        currentPreview != null && (previewInputExpanded || inspectingCourseIndices.isNotEmpty()) ->
            AiAssistantExpression.LookDown
        activeQuestion != null ->
            AiAssistantExpression.LookDown
        else -> AiAssistantExpression.Neutral
    }

    val captionText = when (val caption = runState.orbitCaption) {
        is AiOrbitCaption.Tool -> resolveToolActivityText(caption.activity)
        is AiOrbitCaption.AssistantSpeech -> caption.text
        is AiOrbitCaption.UserReply -> caption.text
        null -> null
    }
    val orbitQuoteText = activeQuestion?.request?.question
        ?: captionText
        ?: inputText
    val showOrbitQuotes = activeQuestion == null &&
        (runState.orbitCaption == null || runState.orbitCaption is AiOrbitCaption.UserReply)

    val dayShortLabels = listOf(
        stringResource(R.string.weekday_short_monday),
        stringResource(R.string.weekday_short_tuesday),
        stringResource(R.string.weekday_short_wednesday),
        stringResource(R.string.weekday_short_thursday),
        stringResource(R.string.weekday_short_friday),
        stringResource(R.string.weekday_short_saturday),
        stringResource(R.string.weekday_short_sunday),
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        var containerSize by remember { mutableStateOf(IntSize.Zero) }
        var rootPositionInRoot by remember { mutableStateOf(Offset.Zero) }
        var avatarRestCenterInRoot by remember { mutableStateOf(Offset.Zero) }
        var inputCardTopInRoot by remember { mutableFloatStateOf(0f) }
        var controlsHeightPx by remember { mutableIntStateOf(0) }
        val windowHeightPx = LocalWindowInfo.current.containerSize.height.toFloat()
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val topSafeInsetPx = statusBarTopPx + with(density) { 12.dp.toPx() }
        val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
        val previewTopAvatarOffsetPx = with(density) { 34.dp.toPx() }

        val tableSideMarginPx = if (containerSize.width > 0) {
            max(
                with(density) { 14.dp.toPx() },
                (containerSize.width - with(density) { 460.dp.toPx() }) * 0.5f,
            )
        } else {
            with(density) { 14.dp.toPx() }
        }
        val tableTopPx = statusBarTopPx + with(density) { 86.dp.toPx() }
        val tableBottomReservePx = navBarBottomPx + with(density) { 118.dp.toPx() }
        val tableWidthPx = if (containerSize.width > 0) {
            (containerSize.width - tableSideMarginPx * 2f).roundToInt().coerceAtLeast(120)
        } else {
            0
        }
        val tableHeightPx = if (containerSize.height > 0) {
            (containerSize.height - tableTopPx - tableBottomReservePx).roundToInt().coerceAtLeast(140)
        } else {
            0
        }
        val tableOriginInAurora = Offset(tableSideMarginPx, tableTopPx)
        val tableCenterInAurora = Offset(
            x = tableSideMarginPx + tableWidthPx * 0.5f,
            y = tableTopPx + tableHeightPx * 0.5f,
        )

        val fieldSourcePlan = (currentPreview ?: retainedPreview)?.timetable?.plan
        val condensationField by produceState<TimetableCondensationField?>(
            initialValue = null,
            fieldSourcePlan,
            tableWidthPx,
            tableHeightPx,
            density.density,
            dayShortLabels,
        ) {
            if (fieldSourcePlan == null || tableWidthPx <= 0 || tableHeightPx <= 0) {
                value = null
                return@produceState
            }
            value = withContext(Dispatchers.Default) {
                buildTimetableCondensationField(
                    plan = fieldSourcePlan,
                    widthPx = tableWidthPx,
                    heightPx = tableHeightPx,
                    density = density.density,
                    dayShortLabels = dayShortLabels,
                )
            }
        }

        LaunchedEffect(
            currentPreview?.sessionId,
            stage,
            animationsEnabled,
            draftState.revealedPreviewSessionId,
        ) {
            if (stage != AiRecognizeStage.Orbiting) {
                previewControlsVisible = false
                previewInputExpanded = false
                inspectingCourseIndices = emptyList()
                previewAvatarFly.snapTo(0f)
                condenseAnim.snapTo(0f)
                monoAnim.snapTo(0f)
                retainedPreview = null
                return@LaunchedEffect
            }
            val preview = currentPreview
            if (preview != null) {
                val isAlreadyRevealed = draftState.revealedPreviewSessionId == preview.sessionId
                if (!animationsEnabled || isAlreadyRevealed) {
                    snapshotFlow { condensationField }.filterNotNull().first()
                    previewAvatarFly.snapTo(1f)
                    condenseAnim.snapTo(1f)
                    monoAnim.snapTo(1f)
                    previewControlsVisible = true
                    onMarkPreviewRevealed(preview.sessionId)
                } else {
                    previewControlsVisible = false
                    monoAnim.snapTo(0f)
                    condenseAnim.snapTo(0f)
                    snapshotFlow { condensationField }.filterNotNull().first()
                    coroutineScope {
                        launch {
                            delay(80L)
                            previewAvatarFly.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 185f),
                            )
                        }
                        launch {
                            delay(100L)
                            condenseAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = 1_480,
                                    easing = CONDENSE_EASING,
                                ),
                            )
                        }
                        launch {
                            // 在云雾凝结过半时便开始舒缓浸润为 M3E 主题色，重叠过渡消除阶段割裂感
                            delay(660L)
                            monoAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = 1_650,
                                    easing = SETTLE_EASING,
                                ),
                            )
                        }
                        launch {
                            delay(1_680L)
                            previewControlsVisible = true
                        }
                    }
                    onMarkPreviewRevealed(preview.sessionId)
                }
            } else {
                // 提交修改意见后逆向散雾：黑白课表重燃彩虹光谱 -> 融回中央极光 -> 角色滑回思考位
                previewControlsVisible = false
                previewInputExpanded = false
                inspectingCourseIndices = emptyList()
                if (!animationsEnabled) {
                    monoAnim.snapTo(0f)
                    condenseAnim.snapTo(0f)
                    previewAvatarFly.snapTo(0f)
                    retainedPreview = null
                } else {
                    coroutineScope {
                        launch {
                            monoAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                            )
                            condenseAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing),
                            )
                        }
                        launch {
                            delay(140L)
                            previewAvatarFly.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.80f, stiffness = 200f),
                            )
                        }
                    }
                    retainedPreview = null
                }
            }
        }

        val inputBottomSafeLimitPx = if (inputCardTopInRoot > 0f) {
            inputCardTopInRoot - rootPositionInRoot.y - with(density) { INPUT_CLEARANCE_GAP.toPx() }
        } else {
            containerSize.height.toFloat() - with(density) { 14.dp.toPx() }
        }
        val surroundBottomSafeLimitPx = when {
            stage == AiRecognizeStage.Orbiting && activeQuestion != null -> {
                val reservePx = if (controlsHeightPx > 0) {
                    controlsHeightPx + with(density) { 132.dp.toPx() }
                } else {
                    with(density) { 280.dp.toPx() }
                }
                (containerSize.height.toFloat() - navBarBottomPx - reservePx)
                    .coerceAtLeast(topSafeInsetPx + with(density) { 80.dp.toPx() })
            }

            stage == AiRecognizeStage.Orbiting && orbitQuoteText.isNotBlank() -> {
                containerSize.height.toFloat() - navBarBottomPx - with(density) { ORBIT_PROMPT_BOTTOM_RESERVE.toPx() }
            }

            else -> {
                containerSize.height.toFloat() - navBarBottomPx - with(density) { 14.dp.toPx() }
            }
        }
        val effectiveBottomSafeLimitPx = if (stage == AiRecognizeStage.Orbiting) {
            surroundBottomSafeLimitPx
        } else {
            inputBottomSafeLimitPx
        }
        val targetQuestionLift = if (activeQuestion != null) 1f else 0f
        val targetOrbitAvatarCenterYInRoot =
            windowHeightPx * (0.5f - QUESTION_AVATAR_LIFT_FRACTION * targetQuestionLift)
        val inputAvatarCenter = if (avatarRestCenterInRoot != Offset.Zero) {
            avatarRestCenterInRoot - rootPositionInRoot
        } else {
            Offset.Zero
        }
        val surroundAvatarCenter = if (avatarRestCenterInRoot != Offset.Zero && windowHeightPx > 0f) {
            Offset(
                x = avatarRestCenterInRoot.x - rootPositionInRoot.x,
                y = targetOrbitAvatarCenterYInRoot - rootPositionInRoot.y,
            )
        } else {
            inputAvatarCenter
        }
        val targetAvatarCenter = if (stage == AiRecognizeStage.Orbiting) {
            surroundAvatarCenter
        } else {
            inputAvatarCenter
        }
        val liveAvatarCenterProvider: () -> Offset = remember(
            avatarRestCenterInRoot,
            rootPositionInRoot,
            windowHeightPx,
            statusBarTopPx,
            previewTopAvatarOffsetPx,
            questionLiftState,
        ) {
            {
                if (avatarRestCenterInRoot != Offset.Zero && windowHeightPx > 0f) {
                    val liftedCenterY = windowHeightPx * (0.5f - QUESTION_AVATAR_LIFT_FRACTION * questionLiftState.value)
                    val baseYInRoot = avatarRestCenterInRoot.y +
                        (liftedCenterY - avatarRestCenterInRoot.y) * (1f - avatarFloat.value)
                    val topYInRoot = rootPositionInRoot.y + statusBarTopPx + previewTopAvatarOffsetPx
                    val fly = previewAvatarFly.value.coerceIn(0f, 1.15f)
                    val yInRoot = baseYInRoot + (topYInRoot - baseYInRoot) * fly
                    Offset(
                        x = avatarRestCenterInRoot.x - rootPositionInRoot.x,
                        y = yInRoot - rootPositionInRoot.y,
                    )
                } else {
                    Offset.Zero
                }
            }
        }
        val auroraCenterProvider: () -> Offset = remember(
            liveAvatarCenterProvider,
            surroundAvatarCenter,
            tableCenterInAurora,
        ) {
            {
                val c = condenseAnim.value.coerceIn(0f, 1f)
                if (c <= 0.001f) {
                    liveAvatarCenterProvider()
                } else {
                    val startCenter = if (surroundAvatarCenter != Offset.Zero) {
                        surroundAvatarCenter
                    } else {
                        liveAvatarCenterProvider()
                    }
                    val shift = (c / 0.45f).coerceIn(0f, 1f)
                    Offset(
                        x = startCenter.x + (tableCenterInAurora.x - startCenter.x) * shift,
                        y = startCenter.y + (tableCenterInAurora.y - startCenter.y) * shift,
                    )
                }
            }
        }

        val targetQuoteLiftPx = if (activeQuestion != null && controlsHeightPx > 0) {
            (controlsHeightPx + with(density) {
                (14.dp - (ORBIT_PROMPT_BOTTOM_PADDING - ORBIT_QUESTION_BOTTOM_PADDING)).toPx()
            }).coerceAtLeast(0f)
        } else {
            0f
        }
        val quoteLiftPxState = animateFloatAsState(
            targetValue = targetQuoteLiftPx,
            animationSpec = if (animationsEnabled) {
                spring(dampingRatio = 0.84f, stiffness = 260f)
            } else {
                snap()
            },
            label = "ai_quote_lift",
        )

        val poppedOutAttachments = stage == AiRecognizeStage.Orbiting && (
            currentPreview != null ||
                (
                    runState is AiRecognizeRunUiState.Running &&
                        runState.isRevisingFromPreview &&
                        runState.focusedAttachmentItemId == null
                    )
            )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .onPlaced { coords ->
                    if (containerSize != coords.size) {
                        containerSize = coords.size
                    }
                    val pos = coords.positionInRoot()
                    if (rootPositionInRoot != pos) {
                        rootPositionInRoot = pos
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { focusManager.clearFocus() })
                },
        ) {
            PrismRadialAurora(
                visible = auroraRevealed,
                active = stage == AiRecognizeStage.Orbiting,
                centerProvider = auroraCenterProvider,
                condenseProgress = condenseAnim.value,
                monoProgress = monoAnim.value,
                avatarTopCenterProvider = liveAvatarCenterProvider,
                tableOriginInAuroraPx = tableOriginInAurora,
                condensationField = condensationField,
                onCourseCellClick = if (currentPreview != null && previewControlsVisible) {
                    { cell ->
                        val allCells = condensationField?.cellsWithBounds.orEmpty()
                        val clusterCourses = resolveClusterCoursesForCell(cell, allCells)
                        if (clusterCourses.isNotEmpty()) {
                            inspectingCourseIndices = clusterCourses.map { it.indexInPlan }
                            inspectingSlotDay = cell.dayOfWeek
                            val minP = clusterCourses.minOf { it.course.periods.minOrNull() ?: cell.startPeriod }
                            val maxP = clusterCourses.maxOf { it.course.periods.maxOrNull() ?: cell.endPeriod }
                            inspectingSlotPeriods = if (minP == maxP) "$minP" else "$minP-$maxP"
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxSize(),
            )

            // 角色飞抵顶部后，在角色正下方浮现课表名称/门数或 AI 的简短完成提示
            val activePreviewForHeader = currentPreview ?: retainedPreview
            if (activePreviewForHeader != null) {
                val defaultName = stringResource(R.string.ai_recognize_default_timetable_name)
                val plan = activePreviewForHeader.timetable.plan
                val timetableTitle = plan.timetableName?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName
                val distinctCourseCount = plan.courses.map { it.name.trim() }.distinct().size
                val headerText = activePreviewForHeader.summarySpeech
                    ?: stringResource(R.string.ai_recognize_preview_subtitle, timetableTitle, distinctCourseCount)
                val headerAlpha by animateFloatAsState(
                    targetValue = if (currentPreview != null && previewAvatarFly.value > 0.72f) 1f else 0f,
                    animationSpec = if (animationsEnabled) tween(260) else snap(),
                    label = "ai_preview_header_alpha",
                )
                if (headerAlpha > 0.01f) {
                    Text(
                        text = headerText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 60.dp, start = 56.dp, end = 56.dp)
                            .graphicsLayer { alpha = headerAlpha },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 在静止容器上记录角色落位中心，避免随 translationY 帧动画反复偏移基准值。
                Box(
                    modifier = Modifier
                        .size(AVATAR_REST_SIZE)
                        .onPlaced { coords ->
                            val pos = coords.positionInRoot()
                            val center = Offset(
                                x = pos.x + coords.size.width / 2f,
                                y = pos.y + coords.size.height / 2f,
                            )
                            if (avatarRestCenterInRoot != center) {
                                avatarRestCenterInRoot = center
                            }
                        }
                        .graphicsLayer {
                            val progress = avatarFloat.value
                            val fly = previewAvatarFly.value
                            val orbitScale = AVATAR_INTRO_SCALE *
                                (1f - QUESTION_AVATAR_SHRINK_FRACTION * questionLiftState.value)
                            val baseScale = orbitScale + (1f - orbitScale) * progress
                            val scale = baseScale + (PREVIEW_AVATAR_TOP_SCALE - baseScale) * fly.coerceIn(0f, 1.08f)
                            scaleX = scale
                            scaleY = scale
                            if (avatarRestCenterInRoot.y > 0f && windowHeightPx > 0f) {
                                val liftedCenterY = windowHeightPx *
                                    (0.5f - QUESTION_AVATAR_LIFT_FRACTION * questionLiftState.value)
                                val deltaY = liftedCenterY - avatarRestCenterInRoot.y
                                val leanOffsetPx = inspectAvatarLeanYPx * inspectLeanState.value * (1f - progress)
                                val baseCenterYInRoot = avatarRestCenterInRoot.y +
                                    deltaY * (1f - progress) + leanOffsetPx
                                val topCenterYInRoot = rootPositionInRoot.y +
                                    statusBarTopPx + previewTopAvatarOffsetPx
                                val finalCenterYInRoot = baseCenterYInRoot +
                                    (topCenterYInRoot - baseCenterYInRoot) * fly
                                translationY = finalCenterYInRoot - avatarRestCenterInRoot.y
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AiAssistantAvatar(
                        expression = expression,
                        interactive = true,
                        gazeActive = focusedAttachmentItemId != null && !isAvatarThinking && currentPreview == null,
                        inspectingDetail = focusedCropBox != null && !isAvatarThinking && currentPreview == null,
                        thinking = isAvatarThinking && currentPreview == null,
                        gazeTargetOffsetProvider = {
                            val baseOffset = currentFocusedAttachmentItemId?.let { itemOffsetProviders[it]?.invoke() }
                            if (baseOffset != null) {
                                computeFocusedCropGazeOffset(
                                    baseCardOffset = baseOffset,
                                    cropBox = currentFocusedCropBox,
                                    scanSpanXPx = gazeCropScanSpanXPx,
                                    scanSpanYPx = gazeCropScanSpanYPx,
                                )
                            } else {
                                null
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Spacer(Modifier.height(AVATAR_TO_FIELD_GAP))

                val selectedPhotoCount = attachments.count { it is FloatingAttachmentItem.Photo }
                val selectedFileCount = attachments.count { it is FloatingAttachmentItem.Document }
                AiInputCard(
                    value = inputText,
                    onValueChange = onInputTextChange,
                    enabled = stage == AiRecognizeStage.Input,
                    focused = inputFocused,
                    onFocusChanged = { inputFocused = it },
                    selectedPhotoCount = selectedPhotoCount,
                    selectedFileCount = selectedFileCount,
                    onPickImage = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onPickFile = {
                        documentPickerLauncher.launch(AI_SUPPORTED_DOCUMENT_MIME_TYPES)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp)
                        .padding(horizontal = 24.dp)
                        .onPlaced { coords ->
                            val top = coords.positionInRoot().y
                            if (inputCardTopInRoot != top) {
                                inputCardTopInRoot = top
                            }
                        }
                        .graphicsLayer {
                            val expandProgress = fieldExpand.value
                            val clamped = expandProgress.coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            scaleX = FIELD_START_SCALE_X + (1f - FIELD_START_SCALE_X) * expandProgress
                            scaleY = FIELD_START_SCALE_Y + (1f - FIELD_START_SCALE_Y) * expandProgress
                            translationY = -FIELD_EMERGE_OFFSET.toPx() * (1f - expandProgress)
                            alpha = clamped
                        },
                )
            }

            val enterProgress = buttonEnter.value
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = BUTTON_BOTTOM_PADDING)
                    .graphicsLayer {
                        val clamped = enterProgress.coerceIn(0f, 1f)
                        val scale = BUTTON_START_SCALE + (1f - BUTTON_START_SCALE) * enterProgress
                        scaleX = scale
                        scaleY = scale
                        alpha = clamped
                    },
                contentAlignment = Alignment.Center,
            ) {
                CookieActionButton(
                    onClick = {
                        focusManager.clearFocus()
                        onStartRecognition(inputText, attachments)
                    },
                    actionContentDescription = stringResource(R.string.ai_recognize_continue),
                    enabled = stage == AiRecognizeStage.Input &&
                        (inputText.isNotBlank() || attachments.isNotEmpty()) &&
                        enterProgress >= 0.9f,
                    busy = stage == AiRecognizeStage.Orbiting,
                    backgroundRotationDegrees = -BUTTON_ENTER_ROTATION_DEG * (1f - enterProgress),
                )
            }

            FloatingAttachmentOrbitOverlay(
                items = attachments,
                avatarCenterProvider = liveAvatarCenterProvider,
                targetAvatarCenter = targetAvatarCenter,
                containerSize = containerSize,
                topSafeInsetPx = topSafeInsetPx,
                bottomSafeLimitPx = effectiveBottomSafeLimitPx,
                orbitMode = if (stage == AiRecognizeStage.Orbiting) {
                    FloatingOrbitMode.Surround
                } else {
                    FloatingOrbitMode.Input
                },
                focusedItemId = focusedAttachmentItemId,
                focusedCropBox = focusedCropBox,
                avoidBottomArea = stage == AiRecognizeStage.Orbiting && activeQuestion != null,
                poppedOut = poppedOutAttachments,
                onRegisterItemOffsetProvider = { itemId, provider ->
                    if (provider == null) {
                        itemOffsetProviders.remove(itemId)
                    } else {
                        itemOffsetProviders[itemId] = provider
                    }
                },
                onRemoveItem = onRemoveAttachment,
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                OrbitingPromptQuote(
                    text = orbitQuoteText,
                    visible = stage == AiRecognizeStage.Orbiting &&
                        currentPreview == null &&
                        orbitQuoteText.isNotBlank(),
                    showQuotes = showOrbitQuotes,
                    maxLines = if (activeQuestion != null) 4 else 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = ORBIT_PROMPT_BOTTOM_PADDING)
                        .graphicsLayer {
                            translationY = -quoteLiftPxState.value
                        },
                )

                OrbitingQuestionControls(
                    pendingQuestion = activeQuestion,
                    onSubmitAnswer = onAnswerQuestion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = ORBIT_QUESTION_BOTTOM_PADDING)
                        .onSizeChanged { size ->
                            if (size.height > 0 && size.height != controlsHeightPx) {
                                controlsHeightPx = size.height
                            }
                        },
                )

                val previewForControls = currentPreview ?: retainedPreview
                if (previewForControls != null) {
                    AiTimetablePreviewControls(
                        sessionId = previewForControls.sessionId,
                        visible = currentPreview != null && previewControlsVisible,
                        isApplying = currentPreview?.isApplying == true,
                        prefillRequestToken = prefillRequestToken,
                        prefillText = prefillText,
                        onPrefillConsumed = { token ->
                            if (prefillRequestToken == token) {
                                prefillRequestToken = 0L
                            }
                        },
                        onSubmitRevision = onSubmitPreviewRevision,
                        onAcceptTimetable = onAcceptTimetable,
                        onInputExpandedChanged = { previewInputExpanded = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp),
                    )
                }
            }

            CircleBackButton(
                onClick = handleBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(12.dp),
            )
        }

        if (inspectingCourseIndices.isNotEmpty() && currentPreview != null) {
            val currentPlan = currentPreview.timetable.plan
            val resolvedSheetCourses = inspectingCourseIndices.mapNotNull { idx ->
                val c = currentPlan.courses.getOrNull(idx) ?: return@mapNotNull null
                val matchedTone = condensationField?.cellsWithBounds
                    ?.firstOrNull { cell -> cell.indexedCourses.any { it.indexInPlan == idx } }
                    ?.tone
                    ?: PreviewCellTone.Primary
                IndexedPreviewCourse(
                    indexInPlan = idx,
                    course = c,
                    tone = matchedTone,
                )
            }
            if (resolvedSheetCourses.isEmpty()) {
                inspectingCourseIndices = emptyList()
            } else {
                PreviewCourseBottomSheet(
                    slotDayOfWeek = inspectingSlotDay,
                    slotPeriodsLabel = inspectingSlotPeriods,
                    courses = resolvedSheetCourses,
                    plan = currentPlan,
                    dayShortLabels = dayShortLabels,
                    onDismiss = { inspectingCourseIndices = emptyList() },
                    onSaveManualEdit = { courseIndex, updated ->
                        onUpdatePreviewCourse(courseIndex, updated)
                    },
                    onDeleteCourse = { deletedIndex ->
                        if (onDeletePreviewCourse(deletedIndex)) {
                            val remaining = inspectingCourseIndices.mapNotNull { cur ->
                                when {
                                    cur == deletedIndex -> null
                                    cur > deletedIndex -> cur - 1
                                    else -> cur
                                }
                            }
                            inspectingCourseIndices = remaining
                        }
                    },
                    onAskAiToEdit = { course ->
                        val dayShort = dayShortLabels.getOrElse(course.dayOfWeek - 1) {
                            course.dayOfWeek.toString()
                        }
                        val periodsLabel = formatWeeksCompact(course.periods)
                        val prefix = context.getString(
                            R.string.ai_recognize_preview_ai_edit_prefill,
                            course.name,
                            dayShort,
                            periodsLabel,
                        )
                        inspectingCourseIndices = emptyList()
                        prefillText = prefix
                        prefillRequestToken += 1L
                    },
                )
            }
        }
    }
}

private val PreviewIntListSaver = listSaver<List<Int>, Int>(
    save = { it },
    restore = { it.toList() },
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiInputCard(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    focused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    selectedPhotoCount: Int,
    selectedFileCount: Int,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = if (focused) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "ai_input_border",
    )
    val borderWidth = if (focused) 1.5.dp else 1.dp

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceBright,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FIELD_MIN_HEIGHT, max = FIELD_MAX_HEIGHT)
                    .verticalScroll(rememberScrollState()),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = FIELD_MIN_HEIGHT)
                        .onFocusChanged { onFocusChanged(it.isFocused) },
                    decorationBox = { innerTextField ->
                        Box {
                            if (value.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.ai_recognize_input_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val imageLabel = if (selectedPhotoCount > 0) {
                    stringResource(R.string.ai_recognize_add_image_count, selectedPhotoCount)
                } else {
                    stringResource(R.string.ai_recognize_add_image)
                }
                AttachmentChip(
                    icon = Icons.Rounded.Image,
                    label = imageLabel,
                    enabled = enabled,
                    onClick = onPickImage,
                )
                val fileLabel = if (selectedFileCount > 0) {
                    stringResource(R.string.ai_recognize_add_file_count, selectedFileCount)
                } else {
                    stringResource(R.string.ai_recognize_add_file)
                }
                AttachmentChip(
                    icon = Icons.Rounded.AttachFile,
                    label = fileLabel,
                    enabled = enabled,
                    onClick = onPickFile,
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun resolveToolActivityText(activity: AiImportToolActivity?): String? {
    if (activity == null) return null
    return when (activity) {
        is AiImportToolActivity.ReadingDocument -> {
            val shortName = formatAiToolAttachmentShortName(
                displayName = activity.attachmentName,
                documentKind = activity.documentKind,
            )
            if (shortName != null) {
                stringResource(R.string.ai_recognize_tool_reading_named, shortName)
            } else {
                stringResource(R.string.ai_recognize_tool_reading_generic)
            }
        }

        is AiImportToolActivity.InspectingVisual -> {
            val cropRegionText = activity.cropBox?.let { box ->
                stringResource(cropRegionLabelRes(resolveAiVisualCropRegion(box)))
            }
            if (activity.sourceKind == AiAttachmentSourceKind.Photo) {
                if (cropRegionText != null) {
                    stringResource(R.string.ai_recognize_tool_inspecting_photo_crop, cropRegionText)
                } else {
                    stringResource(R.string.ai_recognize_tool_inspecting_photo)
                }
            } else {
                val shortName = formatAiToolAttachmentShortName(
                    displayName = activity.attachmentName,
                    documentKind = activity.documentKind,
                )
                val firstPage = activity.pages?.firstOrNull()
                when {
                    shortName != null && firstPage != null && cropRegionText != null ->
                        stringResource(
                            R.string.ai_recognize_tool_inspecting_pdf_page_crop,
                            shortName,
                            firstPage,
                            cropRegionText,
                        )
                    shortName != null && firstPage != null ->
                        stringResource(
                            R.string.ai_recognize_tool_inspecting_pdf_page,
                            shortName,
                            firstPage,
                        )
                    shortName != null && cropRegionText != null ->
                        stringResource(
                            R.string.ai_recognize_tool_inspecting_doc_crop,
                            shortName,
                            cropRegionText,
                        )
                    shortName != null ->
                        stringResource(R.string.ai_recognize_tool_reading_named, shortName)
                    else ->
                        stringResource(R.string.ai_recognize_tool_reading_generic)
                }
            }
        }

        AiImportToolActivity.ReadingLessonTimeTemplates ->
            stringResource(R.string.ai_recognize_tool_reading_templates)

        is AiImportToolActivity.ReadingLessonTimeTemplate -> {
            val name = activity.templateName?.trim()?.takeIf { it.isNotEmpty() }
            if (name != null) {
                stringResource(R.string.ai_recognize_tool_reading_template_named, name)
            } else {
                stringResource(R.string.ai_recognize_tool_reading_templates)
            }
        }

        is AiImportToolActivity.AskingUser ->
            stringResource(R.string.ai_recognize_tool_asking_user)

        AiImportToolActivity.SubmittingTimetable ->
            stringResource(R.string.ai_recognize_tool_submitting_timetable)

        is AiImportToolActivity.RetryingModel ->
            stringResource(
                R.string.ai_recognize_tool_retrying,
                activity.attempt,
                activity.maxRetries,
            )

        is AiImportToolActivity.Other ->
            stringResource(R.string.ai_recognize_tool_generic)
    }
}

private fun cropRegionLabelRes(region: AiVisualCropRegion): Int = when (region) {
    AiVisualCropRegion.TopLeft -> R.string.ai_recognize_crop_region_top_left
    AiVisualCropRegion.Top -> R.string.ai_recognize_crop_region_top
    AiVisualCropRegion.TopRight -> R.string.ai_recognize_crop_region_top_right
    AiVisualCropRegion.Left -> R.string.ai_recognize_crop_region_left
    AiVisualCropRegion.Center -> R.string.ai_recognize_crop_region_center
    AiVisualCropRegion.Right -> R.string.ai_recognize_crop_region_right
    AiVisualCropRegion.BottomLeft -> R.string.ai_recognize_crop_region_bottom_left
    AiVisualCropRegion.Bottom -> R.string.ai_recognize_crop_region_bottom
    AiVisualCropRegion.BottomRight -> R.string.ai_recognize_crop_region_bottom_right
}

private data class ResolvedDocumentSelection(
    val uri: Uri,
    val displayName: String?,
    val kind: AiDocumentKind?,
)

private fun querySupportedDocument(
    context: Context,
    uri: Uri,
): ResolvedDocumentSelection {
    val displayName = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                null
            }
        }
    }.getOrNull() ?: uri.lastPathSegment
    val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    val kind = resolveAiDocumentKind(displayName = displayName, mimeType = mimeType)
    return ResolvedDocumentSelection(
        uri = uri,
        displayName = displayName,
        kind = kind,
    )
}

private val AVATAR_REST_SIZE = 88.dp
private val AVATAR_TO_FIELD_GAP = 18.dp
private val INPUT_CLEARANCE_GAP = 8.dp
private val BUTTON_BOTTOM_PADDING = 32.dp
private val ORBIT_PROMPT_BOTTOM_PADDING = 36.dp
private val ORBIT_QUESTION_BOTTOM_PADDING = 28.dp
private val ORBIT_PROMPT_BOTTOM_RESERVE = 116.dp
private val GAZE_CROP_SCAN_SPAN_X = 110.dp
private val GAZE_CROP_SCAN_SPAN_Y = 44.dp
private val INSPECT_AVATAR_LEAN_Y = 4.dp

private const val QUESTION_AVATAR_LIFT_FRACTION = 0.16f
private const val QUESTION_AVATAR_SHRINK_FRACTION = 0.14f
private const val PREVIEW_AVATAR_TOP_SCALE = 0.54f
private val CONDENSE_EASING = CubicBezierEasing(0.22f, 0.0f, 0.18f, 1.0f)
private val SETTLE_EASING = CubicBezierEasing(0.25f, 0.0f, 0.16f, 1.0f)

private val FIELD_MIN_HEIGHT = 44.dp
private val FIELD_MAX_HEIGHT = 132.dp

private const val AVATAR_INTRO_SCALE = 120f / 88f
private const val AVATAR_INTRO_HOLD_MS = 380L
private const val FIELD_EXPAND_DELAY_MS = 120L
private const val AURORA_REVEAL_DELAY_MS = 480L
private const val BUTTON_ENTER_DELAY_MS = 300L
private const val RETURN_FIELD_EXPAND_DELAY_MS = 60L
private const val RETURN_BUTTON_ENTER_DELAY_MS = 120L
private const val ORBIT_AVATAR_RETURN_DELAY_MS = 50L

private val FIELD_EMERGE_OFFSET = 24.dp
private const val FIELD_START_SCALE_X = 0.56f
private const val FIELD_START_SCALE_Y = 0.22f

private const val BUTTON_START_SCALE = 0.76f
private const val BUTTON_ENTER_ROTATION_DEG = 75f
