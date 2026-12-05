package com.star.schedule.feature.importing.ai.presentation.components

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.ImageDecoder
import android.graphics.Paint as AndroidPaint
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.ai.domain.resolveAiDocumentBadge
import com.star.schedule.feature.importing.ai.domain.resolveAiDocumentShortTitle
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 悬浮附件轨道所处的交互阶段。 */
enum class FloatingOrbitMode {
    /** 输入阶段：仅在头像上方与两侧安全区内停靠，支持点击角标移除。 */
    Input,

    /** 环绕阶段：头像回到屏幕正中，照片、文档与文字围成 360° 轨道。 */
    Surround,
}

/** 悬浮于 AI 助手周边的统一附件项（照片、文档小纸片或文字卡片）。 */
@Immutable
sealed interface FloatingAttachmentItem {
    val id: Long
    val uri: Uri?
    val slotIndex: Int
    val tiltDeg: Float
    val jitterXDp: Float
    val jitterYDp: Float

    @Immutable
    data class Photo(
        override val id: Long,
        override val uri: Uri,
        override val slotIndex: Int,
        override val tiltDeg: Float,
        override val jitterXDp: Float = 0f,
        override val jitterYDp: Float = 0f,
    ) : FloatingAttachmentItem

    @Immutable
    data class Document(
        override val id: Long,
        override val uri: Uri,
        override val slotIndex: Int,
        override val tiltDeg: Float,
        override val jitterXDp: Float = 0f,
        override val jitterYDp: Float = 0f,
        val kind: AiDocumentKind,
        val badge: String,
        val displayName: String,
    ) : FloatingAttachmentItem

    @Immutable
    data class Note(
        override val id: Long,
        override val slotIndex: Int,
        override val tiltDeg: Float,
        override val jitterXDp: Float = 0f,
        override val jitterYDp: Float = 0f,
        val previewText: String,
    ) : FloatingAttachmentItem {
        override val uri: Uri? get() = null
    }
}

const val MAX_FLOATING_ATTACHMENTS = 9
const val FLOATING_TEXT_ITEM_ID = -1L

@Immutable
private data class OrbitSlot(
    val offsetX: Dp,
    val offsetY: Dp,
    val tiltDeg: Float,
)

private data class OrbitPlacement(
    val slotIndex: Int,
    val tiltDeg: Float,
    val jitterXDp: Float,
    val jitterYDp: Float,
)

/** 基于指定轨道槽位生成带自然倾角扰动与站位微错落的悬浮照片项。 */
fun createFloatingPhotoItem(
    id: Long,
    uri: Uri,
    slotIndex: Int,
): FloatingAttachmentItem.Photo {
    val placement = buildOrbitPlacement(slotIndex)
    return FloatingAttachmentItem.Photo(
        id = id,
        uri = uri,
        slotIndex = placement.slotIndex,
        tiltDeg = placement.tiltDeg,
        jitterXDp = placement.jitterXDp,
        jitterYDp = placement.jitterYDp,
    )
}

/** 基于指定轨道槽位生成带自然倾角扰动与站位微错落的悬浮文档小纸片项。 */
fun createFloatingDocumentItem(
    id: Long,
    uri: Uri,
    slotIndex: Int,
    kind: AiDocumentKind,
    displayName: String?,
): FloatingAttachmentItem.Document {
    val placement = buildOrbitPlacement(slotIndex)
    val badge = resolveAiDocumentBadge(kind = kind, displayName = displayName)
    val shortTitle = resolveAiDocumentShortTitle(displayName = displayName, fallback = badge)
    return FloatingAttachmentItem.Document(
        id = id,
        uri = uri,
        slotIndex = placement.slotIndex,
        tiltDeg = placement.tiltDeg,
        jitterXDp = placement.jitterXDp,
        jitterYDp = placement.jitterYDp,
        kind = kind,
        badge = badge,
        displayName = shortTitle,
    )
}

/** 基于输入的课表文本生成悬浮在角色身旁的文字小卡片项。 */
fun createFloatingNoteItem(
    id: Long,
    text: String,
    slotIndex: Int = 0,
): FloatingAttachmentItem.Note {
    val normalized = text.trim()
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    val random = Random.Default
    val tiltDeg = (-6f + (random.nextFloat() * 2f - 1f) * 4f)
        .coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
    val jitterXDp = (random.nextFloat() * 2f - 1f) * POSITION_JITTER_X_DP
    val jitterYDp = (random.nextFloat() * 2f - 1f) * POSITION_JITTER_Y_DP
    return FloatingAttachmentItem.Note(
        id = id,
        slotIndex = slotIndex.coerceIn(0, INPUT_ORBIT_SLOTS.lastIndex),
        tiltDeg = tiltDeg,
        jitterXDp = jitterXDp,
        jitterYDp = jitterYDp,
        previewText = normalized,
    )
}

private fun buildOrbitPlacement(slotIndex: Int): OrbitPlacement {
    val clampedSlot = slotIndex.coerceIn(0, INPUT_ORBIT_SLOTS.lastIndex)
    val baseTilt = INPUT_ORBIT_SLOTS[clampedSlot].tiltDeg
    val random = Random.Default
    val tiltJitter = (random.nextFloat() * 2f - 1f) * TILT_JITTER_DEG
    val tiltDeg = (baseTilt + tiltJitter).coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
    val jitterXDp = (random.nextFloat() * 2f - 1f) * POSITION_JITTER_X_DP
    val jitterYDp = (random.nextFloat() * 2f - 1f) * POSITION_JITTER_Y_DP
    return OrbitPlacement(
        slotIndex = clampedSlot,
        tiltDeg = tiltDeg,
        jitterXDp = jitterXDp,
        jitterYDp = jitterYDp,
    )
}

/**
 * 悬浮在 AI 助手角色周边的统一附件轨道层（同时承载照片、文档小纸片与文字卡片）。
 */
@Composable
fun FloatingAttachmentOrbitOverlay(
    items: List<FloatingAttachmentItem>,
    avatarCenterProvider: () -> Offset,
    targetAvatarCenter: Offset,
    containerSize: IntSize,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    orbitMode: FloatingOrbitMode,
    onRemoveItem: (Long) -> Unit,
    modifier: Modifier = Modifier,
    focusedItemId: Long? = null,
    focusedCropBox: AiNormalizedCropBox? = null,
    avoidBottomArea: Boolean = false,
    poppedOut: Boolean = false,
    onRegisterItemOffsetProvider: ((itemId: Long, provider: (() -> Offset)?) -> Unit)? = null,
) {
    if (
        items.isEmpty() ||
        containerSize.width <= 0 ||
        containerSize.height <= 0 ||
        targetAvatarCenter == Offset.Zero
    ) {
        return
    }

    val animationsEnabled = rememberAnimationsEnabled()
    val bobPhaseState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animationsEnabled) {
        if (!animationsEnabled) {
            bobPhaseState.floatValue = 0f
            return@LaunchedEffect
        }
        val twoPi = (2.0 * PI).toFloat()
        val radPerNano = twoPi / (BOB_PERIOD_MS * 1_000_000f)
        var lastNanos = System.nanoTime()
        while (true) {
            val nowMs = SystemClock.uptimeMillis()
            val waitMs = BOB_FRAME_INTERVAL_MS - (nowMs % BOB_FRAME_INTERVAL_MS)
            delay(waitMs)
            val nowNanos = System.nanoTime()
            val dtNanos = (nowNanos - lastNanos).coerceIn(0L, BOB_MAX_DT_NANOS)
            lastNanos = nowNanos
            bobPhaseState.floatValue = (bobPhaseState.floatValue + dtNanos * radPerNano) % twoPi
        }
    }
    val bobPhaseProvider: () -> Float = remember {
        { bobPhaseState.floatValue }
    }

    val density = LocalDensity.current
    val inputClearanceRadiusPx = with(density) { AVATAR_CLEARANCE_RADIUS.toPx() }
    val surroundClearanceRadiusPx = with(density) { SURROUND_AVATAR_CLEARANCE_RADIUS.toPx() }
    val focusFrontOffsetYPx = with(density) { FOCUS_FRONT_OFFSET_Y.toPx() }
    val baseRxPx = with(density) { SURROUND_ORBIT_RX.toPx() }
    val baseRyPx = with(density) { SURROUND_ORBIT_RY.toPx() }
    val noteEmergeStartYPx = with(density) { NOTE_EMERGE_START_Y.toPx() }
    val edgePaddingPx = with(density) { CONTAINER_EDGE_PADDING.toPx() }

    val zOrders = remember { mutableStateMapOf<Long, Float>() }
    var nextZOrder by remember { mutableFloatStateOf((MAX_FLOATING_ATTACHMENTS + 2).toFloat()) }
    val choreographer = remember { SurroundOrbitChoreographer() }
    val surroundPoseStates = remember { HashMap<Long, MutableState<SurroundCardPose>>() }
    val liveCardOffsets = remember { HashMap<Long, Offset>() }
    var simWakeCounter by remember { mutableIntStateOf(0) }
    var outgoingCardId by remember { mutableStateOf<Long?>(null) }
    var lastTrackedFocusId by remember { mutableStateOf<Long?>(null) }

    fun itemWidthPx(item: FloatingAttachmentItem): Float = with(density) {
        when (item) {
            is FloatingAttachmentItem.Photo -> PHOTO_CARD_SIZE
            is FloatingAttachmentItem.Document -> DOCUMENT_CARD_WIDTH
            is FloatingAttachmentItem.Note -> NOTE_CARD_WIDTH
        }.toPx()
    }

    fun itemHeightPx(item: FloatingAttachmentItem): Float = with(density) {
        when (item) {
            is FloatingAttachmentItem.Photo -> PHOTO_CARD_SIZE
            is FloatingAttachmentItem.Document -> DOCUMENT_CARD_HEIGHT
            is FloatingAttachmentItem.Note -> NOTE_CARD_HEIGHT
        }.toPx()
    }

    fun resolveInitialSeedOffset(item: FloatingAttachmentItem): Offset {
        liveCardOffsets[item.id]?.let { return it }
        if (item is FloatingAttachmentItem.Note && orbitMode == FloatingOrbitMode.Surround) {
            return Offset(0f, noteEmergeStartYPx)
        }
        val slot = INPUT_ORBIT_SLOTS[item.slotIndex.coerceIn(0, INPUT_ORBIT_SLOTS.lastIndex)]
        val desiredOffset = Offset(
            x = with(density) { (slot.offsetX + item.jitterXDp.dp).toPx() },
            y = with(density) { (slot.offsetY + item.jitterYDp.dp).toPx() },
        )
        return settleAttachmentOffset(
            offset = desiredOffset,
            fallbackDirection = Offset(slot.offsetX.value, slot.offsetY.value),
            avatarCenter = targetAvatarCenter,
            containerSize = containerSize,
            cardWidthPx = itemWidthPx(item),
            cardHeightPx = itemHeightPx(item),
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = topSafeInsetPx,
            bottomSafeLimitPx = bottomSafeLimitPx,
            clearanceRadiusPx = inputClearanceRadiusPx,
        )
    }

    // 组合阶段即预置各卡片姿态容器，避免切入 Surround 的首帧在 LaunchedEffect 运行前闪回 (0, 0)
    items.forEach { item ->
        if (!surroundPoseStates.containsKey(item.id)) {
            val seed = resolveInitialSeedOffset(item)
            surroundPoseStates[item.id] = mutableStateOf(
                SurroundCardPose(offsetX = seed.x, offsetY = seed.y),
            )
        }
    }

    LaunchedEffect(items) {
        val activeIds = items.mapTo(HashSet()) { it.id }
        zOrders.keys.filter { it !in activeIds }.forEach { zOrders.remove(it) }
        surroundPoseStates.keys.filter { it !in activeIds }.forEach { surroundPoseStates.remove(it) }
        liveCardOffsets.keys.filter { it !in activeIds }.forEach { liveCardOffsets.remove(it) }
    }

    val activeFocusedId = if (orbitMode == FloatingOrbitMode.Surround && !avoidBottomArea) {
        focusedItemId?.takeIf { id -> items.any { it.id == id } }
    } else {
        null
    }

    LaunchedEffect(activeFocusedId, orbitMode) {
        if (orbitMode != FloatingOrbitMode.Surround) {
            outgoingCardId = null
            lastTrackedFocusId = null
        } else if (activeFocusedId != lastTrackedFocusId) {
            if (lastTrackedFocusId != null) {
                outgoingCardId = lastTrackedFocusId
            }
            lastTrackedFocusId = activeFocusedId
        }
    }

    val stageSpec = remember(
        containerSize,
        edgePaddingPx,
        topSafeInsetPx,
        bottomSafeLimitPx,
        targetAvatarCenter,
        surroundClearanceRadiusPx,
        baseRxPx,
        baseRyPx,
        focusFrontOffsetYPx,
    ) {
        SurroundStageSpec(
            containerWidthPx = containerSize.width.toFloat(),
            containerHeightPx = containerSize.height.toFloat(),
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = topSafeInsetPx,
            bottomSafeLimitPx = bottomSafeLimitPx,
            avatarCenterX = targetAvatarCenter.x,
            avatarCenterY = targetAvatarCenter.y,
            clearanceRadiusPx = surroundClearanceRadiusPx,
            baseRxPx = baseRxPx,
            baseRyPx = baseRyPx,
            frontOffsetYPx = focusFrontOffsetYPx,
        )
    }
    val currentStageSpec by rememberUpdatedState(stageSpec)
    val currentItems by rememberUpdatedState(items)

    LaunchedEffect(
        orbitMode,
        items,
        activeFocusedId,
        avoidBottomArea,
        containerSize,
        topSafeInsetPx.roundToInt(),
        bottomSafeLimitPx.roundToInt(),
        targetAvatarCenter.y.roundToInt(),
        animationsEnabled,
    ) {
        if (orbitMode != FloatingOrbitMode.Surround) {
            choreographer.clear()
            return@LaunchedEffect
        }
        val specs = items.map { item ->
            val seed = resolveInitialSeedOffset(item)
            SurroundCardSpec(
                id = item.id,
                cardWidthPx = itemWidthPx(item),
                cardHeightPx = itemHeightPx(item),
                baseTiltDeg = item.tiltDeg,
                jitterXPx = with(density) { item.jitterXDp.dp.toPx() },
                jitterYPx = with(density) { item.jitterYDp.dp.toPx() },
                seedOffsetX = seed.x,
                seedOffsetY = seed.y,
            )
        }
        choreographer.syncTargets(
            specs = specs,
            stage = stageSpec,
            focusedId = activeFocusedId,
            avoidBottomArea = avoidBottomArea,
            instant = !animationsEnabled,
        )
        items.forEach { item ->
            choreographer.getPose(item.id)?.let { pose ->
                surroundPoseStates[item.id]?.value = pose
                liveCardOffsets[item.id] = Offset(pose.offsetX, pose.offsetY)
            }
        }
        simWakeCounter++
    }

    LaunchedEffect(orbitMode, simWakeCounter, animationsEnabled) {
        if (orbitMode != FloatingOrbitMode.Surround || !animationsEnabled) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (!choreographer.isSettled()) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastFrameNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameNanos - lastFrameNanos).coerceIn(1_000_000L, 50_000_000L)) / 1_000_000_000f
                }
                lastFrameNanos = frameNanos
                choreographer.step(dtSec, currentStageSpec)
                currentItems.forEach { item ->
                    choreographer.getPose(item.id)?.let { pose ->
                        surroundPoseStates[item.id]?.value = pose
                        liveCardOffsets[item.id] = Offset(pose.offsetX, pose.offsetY)
                    }
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        var frozenBurstCenter by remember { mutableStateOf<Offset?>(null) }
        LaunchedEffect(poppedOut) {
            frozenBurstCenter = if (poppedOut) {
                avatarCenterProvider().takeIf { it != Offset.Zero } ?: targetAvatarCenter
            } else {
                null
            }
        }
        val effectiveAvatarCenterProvider: () -> Offset = remember(frozenBurstCenter, avatarCenterProvider) {
            { frozenBurstCenter ?: avatarCenterProvider() }
        }
        items.forEachIndexed { index, item ->
            key(item.id) {
                val isFocused = !poppedOut && item.id == activeFocusedId
                val isOutgoing = orbitMode == FloatingOrbitMode.Surround &&
                    !isFocused &&
                    item.id == outgoingCardId
                val cardZIndex = when {
                    isFocused -> FOCUSED_CARD_Z_INDEX
                    isOutgoing -> OUTGOING_CARD_Z_INDEX
                    else -> zOrders[item.id] ?: (index + 1).toFloat()
                }
                val poseState = surroundPoseStates.getValue(item.id)
                FloatingAttachmentCard(
                    item = item,
                    itemOrderIndex = index,
                    orbitMode = orbitMode,
                    isFocused = isFocused,
                    poppedOut = poppedOut,
                    activeCropBox = if (isFocused) focusedCropBox else null,
                    surroundPoseState = poseState,
                    onReportLiveOffset = { offset ->
                        liveCardOffsets[item.id] = offset
                        if (orbitMode != FloatingOrbitMode.Surround) {
                            surroundPoseStates[item.id]?.value = SurroundCardPose(
                                offsetX = offset.x,
                                offsetY = offset.y,
                            )
                        }
                    },
                    avatarCenterProvider = effectiveAvatarCenterProvider,
                    targetAvatarCenter = targetAvatarCenter,
                    containerSize = containerSize,
                    topSafeInsetPx = topSafeInsetPx,
                    bottomSafeLimitPx = bottomSafeLimitPx,
                    bobPhaseProvider = bobPhaseProvider,
                    onRegisterOffsetProvider = { provider ->
                        onRegisterItemOffsetProvider?.invoke(item.id, provider)
                    },
                    onBringToFront = {
                        val currentMax = zOrders.values.maxOrNull() ?: (MAX_FLOATING_ATTACHMENTS + 1).toFloat()
                        nextZOrder = maxOf(nextZOrder, currentMax) + 1f
                        zOrders[item.id] = nextZOrder
                    },
                    onRemove = { onRemoveItem(item.id) },
                    modifier = Modifier.zIndex(cardZIndex),
                )
            }
        }
    }
}

@Composable
private fun FloatingAttachmentCard(
    item: FloatingAttachmentItem,
    itemOrderIndex: Int,
    orbitMode: FloatingOrbitMode,
    isFocused: Boolean,
    poppedOut: Boolean,
    activeCropBox: AiNormalizedCropBox?,
    surroundPoseState: State<SurroundCardPose>,
    onReportLiveOffset: (Offset) -> Unit,
    avatarCenterProvider: () -> Offset,
    targetAvatarCenter: Offset,
    containerSize: IntSize,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    bobPhaseProvider: () -> Float,
    onRegisterOffsetProvider: (((() -> Offset)?) -> Unit),
    onBringToFront: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val density = LocalDensity.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val cardWidthDp = when (item) {
        is FloatingAttachmentItem.Photo -> PHOTO_CARD_SIZE
        is FloatingAttachmentItem.Document -> DOCUMENT_CARD_WIDTH
        is FloatingAttachmentItem.Note -> NOTE_CARD_WIDTH
    }
    val cardHeightDp = when (item) {
        is FloatingAttachmentItem.Photo -> PHOTO_CARD_SIZE
        is FloatingAttachmentItem.Document -> DOCUMENT_CARD_HEIGHT
        is FloatingAttachmentItem.Note -> NOTE_CARD_HEIGHT
    }
    val outerWidthDp = cardWidthDp + CARD_LAYER_PADDING * 2
    val outerHeightDp = cardHeightDp + CARD_LAYER_PADDING * 2

    val cardWidthPx = with(density) { cardWidthDp.toPx() }
    val cardHeightPx = with(density) { cardHeightDp.toPx() }
    val outerWidthPx = with(density) { outerWidthDp.toPx() }
    val outerHeightPx = with(density) { outerHeightDp.toPx() }
    val inputClearanceRadiusPx = with(density) { AVATAR_CLEARANCE_RADIUS.toPx() }
    val surroundClearanceRadiusPx = with(density) { SURROUND_AVATAR_CLEARANCE_RADIUS.toPx() }
    val edgePaddingPx = with(density) { CONTAINER_EDGE_PADDING.toPx() }
    val bobAmplitudePx = with(density) { BOB_AMPLITUDE.toPx() }

    val removable = orbitMode == FloatingOrbitMode.Input && !poppedOut
    val popOutProgress = remember(item.id) { Animatable(if (poppedOut) 1f else 0f) }
    LaunchedEffect(poppedOut, animationsEnabled) {
        val target = if (poppedOut) 1f else 0f
        if (!animationsEnabled) {
            popOutProgress.snapTo(target)
        } else if (poppedOut) {
            delay((itemOrderIndex.coerceIn(0, 8) * 28L))
            popOutProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
            )
        } else {
            popOutProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            )
        }
    }
    val maxPopBlurPx = with(density) { 18.dp.toPx() }
    val minPopTravelPx = with(density) { 96.dp.toPx() }
    val activeClearanceRadiusPx = if (orbitMode == FloatingOrbitMode.Surround) {
        surroundClearanceRadiusPx
    } else {
        inputClearanceRadiusPx
    }

    val currentOrbitMode by rememberUpdatedState(orbitMode)
    val currentSurroundPoseState by rememberUpdatedState(surroundPoseState)
    val currentTargetAvatarCenter by rememberUpdatedState(targetAvatarCenter)
    val currentContainerSize by rememberUpdatedState(containerSize)
    val currentTopSafeInsetPx by rememberUpdatedState(topSafeInsetPx)
    val currentBottomSafeLimitPx by rememberUpdatedState(bottomSafeLimitPx)
    val currentClearanceRadiusPx by rememberUpdatedState(activeClearanceRadiusPx)
    val currentRemovable by rememberUpdatedState(removable)
    val currentAnimationsEnabled by rememberUpdatedState(animationsEnabled)
    val currentOnBringToFront by rememberUpdatedState(onBringToFront)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReportLiveOffset by rememberUpdatedState(onReportLiveOffset)

    val thumbnail by produceState<ImageBitmap?>(initialValue = null, item.uri, item is FloatingAttachmentItem.Photo) {
        if (item !is FloatingAttachmentItem.Photo) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            loadPhotoThumbnail(context = context, uri = item.uri, targetSizePx = THUMBNAIL_TARGET_PX)
        }
    }
    val detailBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        item.uri,
        item is FloatingAttachmentItem.Photo,
        isFocused,
    ) {
        if (item !is FloatingAttachmentItem.Photo || !isFocused) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            loadPhotoThumbnail(
                context = context,
                uri = item.uri,
                targetSizePx = THUMBNAIL_DETAIL_TARGET_PX,
            )
        }
    }

    val slot = INPUT_ORBIT_SLOTS[item.slotIndex.coerceIn(0, INPUT_ORBIT_SLOTS.lastIndex)]
    var hasEnteredBefore by rememberSaveable(item.id) { mutableStateOf(false) }
    val position = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val enterProgress = remember { Animatable(if (!animationsEnabled || hasEnteredBefore) 1f else 0f) }
    val exitProgress = remember { Animatable(1f) }
    var hasHandedOffToInput by remember { mutableStateOf(orbitMode == FloatingOrbitMode.Input) }
    if (orbitMode == FloatingOrbitMode.Surround && hasHandedOffToInput) {
        hasHandedOffToInput = false
    }
    val currentHasHandedOffToInput by rememberUpdatedState(hasHandedOffToInput)

    val currentRegisterOffsetProvider by rememberUpdatedState(onRegisterOffsetProvider)
    DisposableEffect(item.id) {
        currentRegisterOffsetProvider {
            if (currentOrbitMode == FloatingOrbitMode.Surround || !currentHasHandedOffToInput) {
                val pose = currentSurroundPoseState.value
                Offset(pose.offsetX, pose.offsetY)
            } else {
                position.value
            }
        }
        onDispose {
            currentRegisterOffsetProvider(null)
        }
    }

    var isDragging by remember { mutableStateOf(false) }
    var isRemoving by remember { mutableStateOf(false) }
    var hasInitialized by remember { mutableStateOf(false) }
    var isModeAnimating by remember { mutableStateOf(false) }
    var boundaryEffectMode by remember { mutableStateOf(orbitMode) }
    val currentIsRemoving by rememberUpdatedState(isRemoving)

    fun resolveInputTargetOffset(): Offset {
        val desiredOffset = Offset(
            x = with(density) { (slot.offsetX + item.jitterXDp.dp).toPx() },
            y = with(density) { (slot.offsetY + item.jitterYDp.dp).toPx() },
        )
        return settleAttachmentOffset(
            offset = desiredOffset,
            fallbackDirection = Offset(slot.offsetX.value, slot.offsetY.value),
            avatarCenter = currentTargetAvatarCenter,
            containerSize = currentContainerSize,
            cardWidthPx = cardWidthPx,
            cardHeightPx = cardHeightPx,
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = currentTopSafeInsetPx,
            bottomSafeLimitPx = currentBottomSafeLimitPx,
            clearanceRadiusPx = inputClearanceRadiusPx,
        )
    }

    var lastAnimatedOrbitMode by remember { mutableStateOf(orbitMode) }
    LaunchedEffect(orbitMode) {
        val isFirstRun = !hasInitialized
        val modeChanged = lastAnimatedOrbitMode != orbitMode
        lastAnimatedOrbitMode = orbitMode
        hasInitialized = true
        isModeAnimating = true
        try {
            if (orbitMode == FloatingOrbitMode.Surround) {
                hasHandedOffToInput = false
                // Surround 态的位移由极坐标绕行与软磁力气泡场统一驱动；已入场过的卡片在旋转后直接保持显示
                if (!currentAnimationsEnabled || hasEnteredBefore) {
                    hasEnteredBefore = true
                    enterProgress.snapTo(1f)
                } else if (isFirstRun) {
                    hasEnteredBefore = true
                    enterProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 210f),
                    )
                } else {
                    enterProgress.snapTo(1f)
                }
                return@LaunchedEffect
            }

            // Input 态（首次添加、横竖屏旋转恢复或从 Surround 退回 Input）
            val targetOffset = resolveInputTargetOffset()
            if (!currentAnimationsEnabled || (isFirstRun && hasEnteredBefore)) {
                hasEnteredBefore = true
                position.snapTo(targetOffset)
                hasHandedOffToInput = true
                currentOnReportLiveOffset(targetOffset)
                enterProgress.snapTo(1f)
            } else if (isFirstRun) {
                hasEnteredBefore = true
                hasHandedOffToInput = true
                coroutineScope {
                    launch {
                        position.animateTo(
                            targetValue = targetOffset,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 300f),
                        )
                    }
                    launch {
                        enterProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
                        )
                    }
                }
            } else {
                enterProgress.snapTo(1f)
                if (modeChanged) {
                    // 从环绕态退回输入态时，先将 position 对齐到环绕末帧坐标再切换读取源，避免首帧布局被旧 Input 坐标覆盖
                    val lastPose = currentSurroundPoseState.value
                    position.snapTo(Offset(lastPose.offsetX, lastPose.offsetY))
                }
                hasHandedOffToInput = true
                position.animateTo(
                    targetValue = targetOffset,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 195f),
                )
            }
        } finally {
            isModeAnimating = false
        }
    }

    LaunchedEffect(bottomSafeLimitPx, topSafeInsetPx, targetAvatarCenter, orbitMode) {
        if (orbitMode != FloatingOrbitMode.Input) {
            boundaryEffectMode = orbitMode
            return@LaunchedEffect
        }
        // 从 Surround 刚切回 Input 时交由主轨道动画完整回位，避免中间帧位置被安全边界强行截断。
        if (boundaryEffectMode != FloatingOrbitMode.Input) {
            boundaryEffectMode = FloatingOrbitMode.Input
            return@LaunchedEffect
        }
        if (!hasInitialized || isModeAnimating || isDragging || isRemoving) {
            return@LaunchedEffect
        }
        val current = position.value
        val minSafeOffsetY = currentTopSafeInsetPx + cardHeightPx / 2f - currentTargetAvatarCenter.y
        val maxSafeOffsetY = minOf(
            currentContainerSize.height - edgePaddingPx,
            currentBottomSafeLimitPx,
        ) - cardHeightPx / 2f - currentTargetAvatarCenter.y
        if (current.y in (minSafeOffsetY - 0.5f)..(maxSafeOffsetY + 0.5f)) return@LaunchedEffect
        val adjusted = settleAttachmentOffset(
            offset = current,
            fallbackDirection = Offset(slot.offsetX.value, slot.offsetY.value),
            avatarCenter = currentTargetAvatarCenter,
            containerSize = currentContainerSize,
            cardWidthPx = cardWidthPx,
            cardHeightPx = cardHeightPx,
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = currentTopSafeInsetPx,
            bottomSafeLimitPx = currentBottomSafeLimitPx,
            clearanceRadiusPx = inputClearanceRadiusPx,
        )
        if (currentAnimationsEnabled) {
            position.animateTo(
                targetValue = adjusted,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
            )
        } else {
            position.snapTo(adjusted)
        }
    }

    LaunchedEffect(isRemoving) {
        if (!isRemoving) return@LaunchedEffect
        if (currentAnimationsEnabled) {
            exitProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = REMOVE_ANIM_MS),
            )
        } else {
            exitProgress.snapTo(0f)
        }
        currentOnRemove()
    }

    val dragScaleState = animateFloatAsState(
        targetValue = if (isDragging) DRAG_SCALE else 1f,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.7f, stiffness = 420f)
        } else {
            snap()
        },
        label = "floating_attachment_drag_scale",
    )
    val targetFocusScale = when {
        isFocused && item is FloatingAttachmentItem.Photo && activeCropBox != null -> FOCUS_CROP_PHOTO_SCALE
        isFocused -> FOCUS_CARD_SCALE
        else -> 1f
    }
    val focusScaleState = animateFloatAsState(
        targetValue = targetFocusScale,
        animationSpec = if (animationsEnabled) {
            spring(
                dampingRatio = 0.84f,
                stiffness = if (orbitMode == FloatingOrbitMode.Surround) 135f else 300f,
            )
        } else {
            snap()
        },
        label = "floating_attachment_focus_scale",
    )
    val cardTiltState = animateFloatAsState(
        targetValue = if (isDragging || isFocused) 0f else item.tiltDeg,
        animationSpec = if (animationsEnabled) {
            spring(
                dampingRatio = 0.82f,
                stiffness = if (orbitMode == FloatingOrbitMode.Surround) 145f else 360f,
            )
        } else {
            snap()
        },
        label = "floating_attachment_tilt",
    )
    val badgeScale by animateFloatAsState(
        targetValue = if (removable) 1f else 0f,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.75f, stiffness = 420f)
        } else {
            snap()
        },
        label = "floating_attachment_badge_scale",
    )

    val itemDescription = stringResource(
        when {
            removable && item is FloatingAttachmentItem.Photo -> R.string.ai_recognize_remove_photo
            removable && item is FloatingAttachmentItem.Document -> R.string.ai_recognize_remove_file
            item is FloatingAttachmentItem.Photo -> R.string.ai_recognize_floating_photo
            item is FloatingAttachmentItem.Document -> R.string.ai_recognize_floating_file
            else -> R.string.ai_recognize_floating_text
        },
    )

    Box(
        modifier = modifier
            .offset {
                val avatarCenter = avatarCenterProvider()
                val cardOffset = if (orbitMode == FloatingOrbitMode.Surround || !hasHandedOffToInput) {
                    val pose = currentSurroundPoseState.value
                    Offset(pose.offsetX, pose.offsetY)
                } else {
                    val cur = position.value
                    currentOnReportLiveOffset(cur)
                    cur
                }
                IntOffset(
                    x = (avatarCenter.x + cardOffset.x - outerWidthPx / 2f).roundToInt(),
                    y = (avatarCenter.y + cardOffset.y - outerHeightPx / 2f).roundToInt(),
                )
            }
            .size(width = outerWidthDp, height = outerHeightDp)
            // 手势挂在仅包含纯平移的节点上，视觉缩放与旋转放在之后的 graphicsLayer 避免局部坐标抖动；环绕态下禁用拖拽与点击移除。
            .then(
                if (removable) {
                    Modifier.pointerInput(item.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentIsRemoving) return@awaitEachGesture
                            down.consume()
                            currentOnBringToFront()

                            var dragTarget = position.value
                            var totalTravel = 0f
                            var didDrag = false
                            var wasUp = false
                            coroutineScope.launch { position.stop() }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break

                                    if (!change.pressed) {
                                        wasUp = !change.isConsumed
                                        change.consume()
                                        break
                                    }

                                    val delta = change.positionChange()
                                    if (delta != Offset.Zero) {
                                        totalTravel += delta.getDistance()
                                        if (!didDrag && totalTravel > viewConfiguration.touchSlop) {
                                            didDrag = true
                                            isDragging = true
                                        }
                                        if (didDrag) {
                                            change.consume()
                                            dragTarget += delta
                                            coroutineScope.launch { position.snapTo(dragTarget) }
                                        }
                                    }
                                }
                            } finally {
                                isDragging = false
                                if (wasUp && !didDrag && currentRemovable) {
                                    isRemoving = true
                                } else if (didDrag && currentRemovable) {
                                    val settled = settleAttachmentOffset(
                                        offset = dragTarget,
                                        fallbackDirection = Offset(slot.offsetX.value, slot.offsetY.value),
                                        avatarCenter = currentTargetAvatarCenter,
                                        containerSize = currentContainerSize,
                                        cardWidthPx = cardWidthPx,
                                        cardHeightPx = cardHeightPx,
                                        edgePaddingPx = edgePaddingPx,
                                        topSafeInsetPx = currentTopSafeInsetPx,
                                        bottomSafeLimitPx = currentBottomSafeLimitPx,
                                        clearanceRadiusPx = currentClearanceRadiusPx,
                                    )
                                    coroutineScope.launch {
                                        if (currentAnimationsEnabled) {
                                            position.animateTo(
                                                targetValue = settled,
                                                animationSpec = spring(dampingRatio = 0.60f, stiffness = 340f),
                                            )
                                        } else {
                                            position.snapTo(settled)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            // 将整张卡片（含柔影与删除徽章）缓存为离屏 GPU 纹理，避免连续微旋转逐帧重光栅化矢量路径与触发图集冲洗。
            .graphicsLayer {
                val popP = popOutProgress.value.coerceIn(0f, 1f)
                val popFade = 1f - ((popP - 0.16f) / 0.84f).coerceIn(0f, 1f)
                val layerAlpha = (
                    enterProgress.value.coerceIn(0f, 1f) *
                        exitProgress.value.coerceIn(0f, 1f) *
                        popFade
                    ).coerceIn(0f, 1f)
                compositingStrategy = if (isFocused && layerAlpha >= 0.999f && popP <= 0.001f) {
                    CompositingStrategy.Auto
                } else {
                    CompositingStrategy.Offscreen
                }
                val phaseActive = currentAnimationsEnabled && !isDragging && !isRemoving && popP < 0.99f
                val bobOffsetPx: Float
                val swayDeg: Float
                if (phaseActive) {
                    val shiftedPhase = bobPhaseProvider() + item.slotIndex * BOB_PHASE_STEP_RAD
                    val motionFactor = when {
                        isFocused && activeCropBox != null -> 0.18f
                        isFocused -> 0.4f
                        else -> 1f
                    } * (1f - popP)
                    bobOffsetPx = sin(shiftedPhase) * bobAmplitudePx * motionFactor
                    swayDeg = cos(shiftedPhase) * SWAY_AMPLITUDE_DEG * motionFactor
                } else {
                    bobOffsetPx = 0f
                    swayDeg = 0f
                }
                val surroundPose = if (orbitMode == FloatingOrbitMode.Surround) {
                    surroundPoseState.value
                } else {
                    null
                }
                val baseVec = if (surroundPose != null) {
                    Offset(surroundPose.offsetX, surroundPose.offsetY)
                } else {
                    position.value
                }
                val baseDist = baseVec.getDistance()
                val fallbackAngle = (item.slotIndex * 0.72f) - 1.2f
                val dirX = if (baseDist > 4f) baseVec.x / baseDist else cos(fallbackAngle)
                val dirY = if (baseDist > 4f) baseVec.y / baseDist else sin(fallbackAngle)
                val popTravel = maxOf(baseDist * 0.85f, minPopTravelPx) * popP
                val popScale = 1f + 0.24f * popP
                val popSpin = (if (itemOrderIndex % 2 == 0) -12f else 12f) * popP

                val dodgeScale = 1f + (surroundPose?.dodgeScaleDelta ?: 0f)
                val dodgeTilt = surroundPose?.dodgeTiltDeg ?: 0f
                val combinedScale = (
                    (0.35f + 0.65f * enterProgress.value) *
                        exitProgress.value *
                        dragScaleState.value *
                        focusScaleState.value *
                        dodgeScale *
                        popScale
                    ).coerceAtLeast(0.2f)
                translationX = dirX * popTravel
                translationY = bobOffsetPx + dirY * popTravel
                scaleX = combinedScale
                scaleY = combinedScale
                rotationZ = cardTiltState.value + dodgeTilt + swayDeg + popSpin
                alpha = layerAlpha
                val blurRadius = maxPopBlurPx * popP
                renderEffect = if (blurRadius > 0.6f) {
                    BlurEffect(
                        radiusX = blurRadius,
                        radiusY = blurRadius,
                        edgeTreatment = TileMode.Decal,
                    )
                } else {
                    null
                }
            }
            .semantics {
                contentDescription = itemDescription
                if (removable) {
                    role = Role.Button
                }
            },
    ) {
        val cardElevated = isDragging || isFocused
        when (item) {
            is FloatingAttachmentItem.Photo -> {
                PhotoThumbnailSheet(
                    thumbnail = detailBitmap ?: thumbnail,
                    elevated = cardElevated,
                    cropBox = activeCropBox,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(PHOTO_CARD_SIZE),
                )
            }

            is FloatingAttachmentItem.Document -> {
                MiniDocumentSheet(
                    kind = item.kind,
                    badge = item.badge,
                    title = item.displayName,
                    elevated = cardElevated,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = DOCUMENT_CARD_WIDTH, height = DOCUMENT_CARD_HEIGHT),
                )
            }

            is FloatingAttachmentItem.Note -> {
                MiniTextNoteSheet(
                    previewText = item.previewText,
                    elevated = cardElevated,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = NOTE_CARD_WIDTH, height = NOTE_CARD_HEIGHT),
                )
            }
        }

        if (item !is FloatingAttachmentItem.Note && badgeScale > 0.01f) {
            // 文档小纸片右上角有折耳，因此删除徽章移到左上角，照片继续保留在右上角。
            val badgeAlignment = when (item) {
                is FloatingAttachmentItem.Photo -> Alignment.TopEnd
                is FloatingAttachmentItem.Document -> Alignment.TopStart
                is FloatingAttachmentItem.Note -> Alignment.TopEnd
            }
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(
                        width = cardWidthDp + BADGE_CONTAINER_OVERHANG * 2,
                        height = cardHeightDp + BADGE_CONTAINER_OVERHANG * 2,
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .align(badgeAlignment)
                        .padding(1.dp)
                        .size(18.dp)
                        .graphicsLayer {
                            scaleX = badgeScale
                            scaleY = badgeScale
                            alpha = badgeScale.coerceIn(0f, 1f)
                        }
                        .background(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = CircleShape,
                        )
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    OpticalIcon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        size = 12.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoThumbnailSheet(
    thumbnail: ImageBitmap?,
    elevated: Boolean,
    modifier: Modifier = Modifier,
    cropBox: AiNormalizedCropBox? = null,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val darkTheme = isSystemInDarkTheme()
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val borderColor = if (cropBox != null) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceBright
    }
    val reticleAccentColor = MaterialTheme.colorScheme.primary
    val reticleHaloColor = if (darkTheme) {
        Color.Black.copy(alpha = 0.52f)
    } else {
        Color.White.copy(alpha = 0.85f)
    }
    val shadowColor = Color.Black.copy(
        alpha = when {
            darkTheme && elevated -> 0.40f
            darkTheme -> 0.28f
            elevated -> 0.18f
            else -> 0.11f
        },
    )
    val shape = RoundedCornerShape(PHOTO_CORNER_RADIUS)

    val viewportTopLeft = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val viewportSize = remember { Animatable(Offset(1f, 1f), Offset.VectorConverter) }
    val reticleTopLeft = remember {
        Animatable(Offset(0.19f, 0.19f), Offset.VectorConverter)
    }
    val reticleSize = remember {
        Animatable(Offset(RETICLE_MAX_SPAN, RETICLE_MAX_SPAN), Offset.VectorConverter)
    }
    val cropReveal = remember { Animatable(0f) }
    val reticlePulse = remember { Animatable(0f) }
    var hasSeededViewport by remember { mutableStateOf(false) }
    var hasSeededReticle by remember { mutableStateOf(false) }

    val hasBitmap = thumbnail != null
    val currentBitmap by rememberUpdatedState(thumbnail)

    LaunchedEffect(cropBox, hasBitmap, animationsEnabled) {
        val bmp = currentBitmap ?: return@LaunchedEffect
        val target = computePhotoViewportRect(
            bitmapWidth = bmp.width,
            bitmapHeight = bmp.height,
            viewportAspect = 1f,
            cropBox = cropBox,
        )
        val targetTopLeft = Offset(target.normX, target.normY)
        val targetSize = Offset(target.normWidth, target.normHeight)
        val targetReveal = if (cropBox != null) 1f else 0f
        val targetReticle = if (cropBox != null) {
            computePhotoReticleRect(
                bitmapWidth = bmp.width,
                bitmapHeight = bmp.height,
                viewport = target,
                cropBox = cropBox,
            )
        } else {
            null
        }

        if (!animationsEnabled || !hasSeededViewport) {
            hasSeededViewport = true
            viewportTopLeft.snapTo(targetTopLeft)
            viewportSize.snapTo(targetSize)
            if (targetReticle != null) {
                hasSeededReticle = true
                reticleTopLeft.snapTo(Offset(targetReticle.leftFraction, targetReticle.topFraction))
                reticleSize.snapTo(Offset(targetReticle.widthFraction, targetReticle.heightFraction))
            }
            cropReveal.snapTo(targetReveal)
            reticlePulse.snapTo(0f)
            return@LaunchedEffect
        }

        val panZoomSpec = spring<Offset>(dampingRatio = 0.80f, stiffness = 280f)
        val reticleSpec = spring<Offset>(dampingRatio = 0.78f, stiffness = 310f)
        val revealSpec = spring<Float>(dampingRatio = 0.82f, stiffness = 340f)
        coroutineScope {
            launch { viewportTopLeft.animateTo(targetTopLeft, panZoomSpec) }
            launch { viewportSize.animateTo(targetSize, panZoomSpec) }
            launch { cropReveal.animateTo(targetReveal, revealSpec) }
            if (targetReticle != null) {
                val nextReticleTopLeft = Offset(targetReticle.leftFraction, targetReticle.topFraction)
                val nextReticleSize = Offset(targetReticle.widthFraction, targetReticle.heightFraction)
                if (!hasSeededReticle) {
                    hasSeededReticle = true
                    reticleTopLeft.snapTo(nextReticleTopLeft)
                    reticleSize.snapTo(nextReticleSize)
                } else {
                    launch { reticleTopLeft.animateTo(nextReticleTopLeft, reticleSpec) }
                    launch { reticleSize.animateTo(nextReticleSize, reticleSpec) }
                }
                launch {
                    reticlePulse.snapTo(1f)
                    reticlePulse.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.62f, stiffness = 380f),
                    )
                }
            } else {
                launch { reticlePulse.snapTo(0f) }
            }
        }
    }

    Box(
        modifier = modifier
            .drawWithCache {
                val r = PHOTO_CORNER_RADIUS.toPx()
                val shadowOffsetY = (if (elevated) 3.5.dp else 2.dp).toPx()
                val shadowBlurPx = (if (elevated) 7.dp else 4.dp).toPx()
                val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    color = shadowColor.toArgb()
                    maskFilter = BlurMaskFilter(shadowBlurPx, BlurMaskFilter.Blur.NORMAL)
                }
                onDrawBehind {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRoundRect(
                            0f,
                            shadowOffsetY,
                            size.width,
                            size.height + shadowOffsetY,
                            r,
                            r,
                            shadowPaint,
                        )
                    }
                }
            }
            .clip(shape)
            .background(containerColor)
            .border(width = if (cropBox != null) 1.75.dp else 2.dp, color = borderColor, shape = shape),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail != null) {
            val reticlePath = remember { Path() }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bmpW = thumbnail.width.toFloat().coerceAtLeast(1f)
                val bmpH = thumbnail.height.toFloat().coerceAtLeast(1f)
                val topLeft = if (hasSeededViewport) {
                    viewportTopLeft.value
                } else {
                    val initial = computePhotoViewportRect(thumbnail.width, thumbnail.height, 1f, cropBox)
                    Offset(initial.normX, initial.normY)
                }
                val winSize = if (hasSeededViewport) {
                    viewportSize.value
                } else {
                    val initial = computePhotoViewportRect(thumbnail.width, thumbnail.height, 1f, cropBox)
                    Offset(initial.normWidth, initial.normHeight)
                }

                val srcW = (winSize.x.coerceIn(0.05f, 1f) * bmpW).coerceAtLeast(1f)
                val srcH = (winSize.y.coerceIn(0.05f, 1f) * bmpH).coerceAtLeast(1f)
                val srcLeft = (topLeft.x * bmpW).coerceIn(0f, (bmpW - srcW).coerceAtLeast(0f))
                val srcTop = (topLeft.y * bmpH).coerceIn(0f, (bmpH - srcH).coerceAtLeast(0f))
                val scaleX = size.width / srcW
                val scaleY = size.height / srcH

                withTransform({
                    scale(scaleX = scaleX, scaleY = scaleY, pivot = Offset.Zero)
                    translate(left = -srcLeft, top = -srcTop)
                }) {
                    drawImage(
                        image = thumbnail,
                        filterQuality = FilterQuality.Medium,
                    )
                }

                val reveal = cropReveal.value.coerceIn(0f, 1f)
                if (reveal > 0.01f) {
                    drawPhotoViewfinderReticle(
                        path = reticlePath,
                        boxTopLeftFraction = reticleTopLeft.value,
                        boxSizeFraction = reticleSize.value,
                        reveal = reveal,
                        pulse = reticlePulse.value.coerceIn(0f, 1f),
                        accentColor = reticleAccentColor,
                        haloColor = reticleHaloColor,
                    )
                }
            }
        } else {
            OpticalIcon(
                imageVector = Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 22.dp,
            )
        }
    }
}

private fun DrawScope.drawPhotoViewfinderReticle(
    path: Path,
    boxTopLeftFraction: Offset,
    boxSizeFraction: Offset,
    reveal: Float,
    pulse: Float,
    accentColor: Color,
    haloColor: Color,
) {
    val expandPx = 2.dp.toPx() * pulse
    val rawLeft = boxTopLeftFraction.x * size.width - expandPx
    val rawTop = boxTopLeftFraction.y * size.height - expandPx
    val rawRight = (boxTopLeftFraction.x + boxSizeFraction.x) * size.width + expandPx
    val rawBottom = (boxTopLeftFraction.y + boxSizeFraction.y) * size.height + expandPx

    val minMargin = 6.dp.toPx()
    val left = rawLeft.coerceIn(minMargin, (size.width - minMargin - 8f).coerceAtLeast(minMargin))
    val top = rawTop.coerceIn(minMargin, (size.height - minMargin - 8f).coerceAtLeast(minMargin))
    val right = rawRight.coerceIn(left + 8f, (size.width - minMargin).coerceAtLeast(left + 8f))
    val bottom = rawBottom.coerceIn(top + 8f, (size.height - minMargin).coerceAtLeast(top + 8f))

    val minSpan = minOf(right - left, bottom - top)
    val arm = 6.5.dp.toPx().coerceAtMost(minSpan * 0.32f)
    val cornerR = 2.5.dp.toPx().coerceAtMost(arm * 0.45f)

    path.rewind()
    // 左上角
    path.moveTo(left, top + arm)
    path.lineTo(left, top + cornerR)
    path.quadraticTo(left, top, left + cornerR, top)
    path.lineTo(left + arm, top)

    // 右上角
    path.moveTo(right - arm, top)
    path.lineTo(right - cornerR, top)
    path.quadraticTo(right, top, right, top + cornerR)
    path.lineTo(right, top + arm)

    // 右下角
    path.moveTo(right, bottom - arm)
    path.lineTo(right, bottom - cornerR)
    path.quadraticTo(right, bottom, right - cornerR, bottom)
    path.lineTo(right - arm, bottom)

    // 左下角
    path.moveTo(left + arm, bottom)
    path.lineTo(left + cornerR, bottom)
    path.quadraticTo(left, bottom, left, bottom - cornerR)
    path.lineTo(left, bottom - arm)

    drawPath(
        path = path,
        color = haloColor.copy(alpha = haloColor.alpha * reveal),
        style = Stroke(
            width = 2.6.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
    drawPath(
        path = path,
        color = accentColor.copy(alpha = reveal),
        style = Stroke(
            width = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

internal data class PhotoReticleRect(
    val leftFraction: Float,
    val topFraction: Float,
    val widthFraction: Float,
    val heightFraction: Float,
)

/**
 * 根据原图像素尺寸与 [cropBox] 真实裁剪物理长宽比，在卡片内部安全区内计算取景角标框的位置与比例：
 * 保证距卡片四周留有充足内边距，同时让横条、竖列或方块裁剪在角标形状上直观呈现。
 */
internal fun computePhotoReticleRect(
    bitmapWidth: Int,
    bitmapHeight: Int,
    viewport: PhotoViewportRect,
    cropBox: AiNormalizedCropBox,
): PhotoReticleRect {
    if (bitmapWidth <= 0 || bitmapHeight <= 0) {
        val margin = (1f - RETICLE_MAX_SPAN) / 2f
        return PhotoReticleRect(margin, margin, RETICLE_MAX_SPAN, RETICLE_MAX_SPAN)
    }
    val cropPxW = (cropBox.width * bitmapWidth).coerceAtLeast(1f)
    val cropPxH = (cropBox.height * bitmapHeight).coerceAtLeast(1f)
    val realAspect = cropPxW / cropPxH

    val widthFraction: Float
    val heightFraction: Float
    if (realAspect >= 1f) {
        widthFraction = RETICLE_MAX_SPAN
        heightFraction = (RETICLE_MAX_SPAN / realAspect).coerceIn(RETICLE_MIN_SPAN, RETICLE_MAX_SPAN)
    } else {
        heightFraction = RETICLE_MAX_SPAN
        widthFraction = (RETICLE_MAX_SPAN * realAspect).coerceIn(RETICLE_MIN_SPAN, RETICLE_MAX_SPAN)
    }

    val cropCenterX = (cropBox.x + cropBox.width / 2f).coerceIn(0f, 1f)
    val cropCenterY = (cropBox.y + cropBox.height / 2f).coerceIn(0f, 1f)
    val viewCenterX = viewport.normX + viewport.normWidth / 2f
    val viewCenterY = viewport.normY + viewport.normHeight / 2f
    val shiftX = if (viewport.normWidth > 0.01f) {
        ((cropCenterX - viewCenterX) / viewport.normWidth) * RETICLE_EDGE_SHIFT_WEIGHT
    } else {
        0f
    }
    val shiftY = if (viewport.normHeight > 0.01f) {
        ((cropCenterY - viewCenterY) / viewport.normHeight) * RETICLE_EDGE_SHIFT_WEIGHT
    } else {
        0f
    }

    val maxLeft = (1f - RETICLE_MIN_EDGE_MARGIN - widthFraction).coerceAtLeast(RETICLE_MIN_EDGE_MARGIN)
    val maxTop = (1f - RETICLE_MIN_EDGE_MARGIN - heightFraction).coerceAtLeast(RETICLE_MIN_EDGE_MARGIN)
    val left = (0.5f - widthFraction / 2f + shiftX).coerceIn(RETICLE_MIN_EDGE_MARGIN, maxLeft)
    val top = (0.5f - heightFraction / 2f + shiftY).coerceIn(RETICLE_MIN_EDGE_MARGIN, maxTop)

    return PhotoReticleRect(
        leftFraction = left,
        topFraction = top,
        widthFraction = widthFraction,
        heightFraction = heightFraction,
    )
}

internal data class PhotoViewportRect(
    val normX: Float,
    val normY: Float,
    val normWidth: Float,
    val normHeight: Float,
    val zoomFactor: Float,
)

/**
 * 计算照片卡片在全图居中裁切（[cropBox] 为空）与局部微距推拉（[cropBox] 非空）下的归一化采样窗口。
 * 保持窗口像素宽高比恒等于 [viewportAspect]，消除切换缩放时的拉伸形变与初帧跳变。
 */
internal fun computePhotoViewportRect(
    bitmapWidth: Int,
    bitmapHeight: Int,
    viewportAspect: Float,
    cropBox: AiNormalizedCropBox?,
): PhotoViewportRect {
    if (bitmapWidth <= 0 || bitmapHeight <= 0 || viewportAspect <= 0f || !viewportAspect.isFinite()) {
        return PhotoViewportRect(0f, 0f, 1f, 1f, 1f)
    }
    val bmpW = bitmapWidth.toFloat()
    val bmpH = bitmapHeight.toFloat()
    val srcAspect = bmpW / bmpH
    val baseW: Float
    val baseH: Float
    if (srcAspect > viewportAspect) {
        baseH = bmpH
        baseW = (baseH * viewportAspect).coerceAtMost(bmpW)
    } else {
        baseW = bmpW
        baseH = (baseW / viewportAspect).coerceAtMost(bmpH)
    }

    if (cropBox == null) {
        val normW = (baseW / bmpW).coerceIn(0.01f, 1f)
        val normH = (baseH / bmpH).coerceIn(0.01f, 1f)
        val normX = ((1f - normW) / 2f).coerceIn(0f, 1f - normW)
        val normY = ((1f - normH) / 2f).coerceIn(0f, 1f - normH)
        return PhotoViewportRect(
            normX = normX,
            normY = normY,
            normWidth = normW,
            normHeight = normH,
            zoomFactor = 1f,
        )
    }

    val paddedW = (cropBox.width * bmpW * CROP_BREATHING_PADDING).coerceAtLeast(1f)
    val paddedH = (cropBox.height * bmpH * CROP_BREATHING_PADDING).coerceAtLeast(1f)
    val zoomFromW = baseW / paddedW
    val zoomFromH = baseH / paddedH
    val rawZoom = maxOf(minOf(zoomFromW, zoomFromH), maxOf(zoomFromW, zoomFromH) * 0.85f)
    val zoom = rawZoom.coerceIn(MIN_ACTIVE_CROP_ZOOM, MAX_ACTIVE_CROP_ZOOM)

    val viewW = (baseW / zoom).coerceIn(1f, bmpW)
    val viewH = (baseH / zoom).coerceIn(1f, bmpH)
    val centerX = (cropBox.x + cropBox.width / 2f).coerceIn(0f, 1f) * bmpW
    val centerY = (cropBox.y + cropBox.height / 2f).coerceIn(0f, 1f) * bmpH
    val sx = (centerX - viewW / 2f).coerceIn(0f, (bmpW - viewW).coerceAtLeast(0f))
    val sy = (centerY - viewH / 2f).coerceIn(0f, (bmpH - viewH).coerceAtLeast(0f))

    return PhotoViewportRect(
        normX = (sx / bmpW).coerceIn(0f, 1f),
        normY = (sy / bmpH).coerceIn(0f, 1f),
        normWidth = (viewW / bmpW).coerceIn(0.01f, 1f),
        normHeight = (viewH / bmpH).coerceIn(0.01f, 1f),
        zoomFactor = zoom,
    )
}

@Composable
private fun MiniTextNoteSheet(
    previewText: String,
    elevated: Boolean,
    modifier: Modifier = Modifier,
) {
    val darkTheme = isSystemInDarkTheme()
    val containerColor = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceBright
    }
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val accentBarColor = MaterialTheme.colorScheme.primary
    val shadowColor = Color.Black.copy(
        alpha = when {
            darkTheme && elevated -> 0.38f
            darkTheme -> 0.26f
            elevated -> 0.16f
            else -> 0.10f
        },
    )
    val shape = RoundedCornerShape(NOTE_CORNER_RADIUS)

    Box(
        modifier = modifier
            .drawWithCache {
                val r = NOTE_CORNER_RADIUS.toPx()
                val shadowOffsetY = (if (elevated) 3.5.dp else 2.dp).toPx()
                val shadowBlurPx = (if (elevated) 7.dp else 4.dp).toPx()
                val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    color = shadowColor.toArgb()
                    maskFilter = BlurMaskFilter(shadowBlurPx, BlurMaskFilter.Blur.NORMAL)
                }
                onDrawBehind {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRoundRect(
                            0f,
                            shadowOffsetY,
                            size.width,
                            size.height + shadowOffsetY,
                            r,
                            r,
                            shadowPaint,
                        )
                    }
                }
            }
            .clip(shape)
            .background(containerColor)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .padding(horizontal = 7.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .fillMaxHeight()
                    .background(color = accentBarColor, shape = CircleShape),
            )
            Text(
                text = previewText,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                fontSize = 9.sp,
                lineHeight = 11.5.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

internal data class OrbitPoint(val x: Float, val y: Float)

internal fun computeSurroundOrbitPoint(
    index: Int,
    totalCount: Int,
    containerWidthPx: Float,
    containerHeightPx: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    avatarCenterX: Float,
    avatarCenterY: Float,
    clearanceRadiusPx: Float,
    baseRxPx: Float,
    baseRyPx: Float,
    jitterXPx: Float = 0f,
    jitterYPx: Float = 0f,
): OrbitPoint {
    if (totalCount <= 0) {
        return settleAttachmentCoords(
            offsetX = 0f,
            offsetY = -clearanceRadiusPx,
            fallbackX = 0f,
            fallbackY = -1f,
            avatarCenterX = avatarCenterX,
            avatarCenterY = avatarCenterY,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            cardWidthPx = cardWidthPx,
            cardHeightPx = cardHeightPx,
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = topSafeInsetPx,
            bottomSafeLimitPx = bottomSafeLimitPx,
            clearanceRadiusPx = clearanceRadiusPx,
        )
    }

    val angleDeg = when (totalCount) {
        1 -> -78f
        2 -> if (index % 2 == 0) -135f else 45f
        3 -> -90f + index * 120f
        4 -> -135f + index * 90f
        else -> -102f + (360f / totalCount) * index
    }
    val rad = angleDeg * (PI.toFloat() / 180f)
    val cosA = cos(rad)
    val sinA = sin(rad)
    val radialFactor = if (totalCount >= 6) {
        if (index % 2 == 0) 0.94f else 1.10f
    } else {
        1f
    }

    val maxSafeRx = (containerWidthPx / 2f - edgePaddingPx - cardWidthPx / 2f)
        .coerceAtLeast(clearanceRadiusPx)
    val maxSafeRy = (minOf(avatarCenterY - topSafeInsetPx, bottomSafeLimitPx - avatarCenterY) - cardHeightPx / 2f)
        .coerceAtLeast(clearanceRadiusPx)
    val rx = minOf(baseRxPx, maxSafeRx)
    val ry = minOf(baseRyPx, maxSafeRy)

    val rawX = cosA * rx * radialFactor + jitterXPx
    val rawY = sinA * ry * radialFactor + jitterYPx

    return settleAttachmentCoords(
        offsetX = rawX,
        offsetY = rawY,
        fallbackX = cosA,
        fallbackY = sinA,
        avatarCenterX = avatarCenterX,
        avatarCenterY = avatarCenterY,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = edgePaddingPx,
        topSafeInsetPx = topSafeInsetPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
        clearanceRadiusPx = clearanceRadiusPx,
    )
}

/** 计算当前正在读取的附件移至角色正前方偏下焦点位置的安全坐标。 */
internal fun computeFocusedFrontPoint(
    containerWidthPx: Float,
    containerHeightPx: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    avatarCenterX: Float,
    avatarCenterY: Float,
    frontOffsetYPx: Float,
): OrbitPoint = clampOrbitCoords(
    offsetX = 0f,
    offsetY = frontOffsetYPx,
    avatarCenterX = avatarCenterX,
    avatarCenterY = avatarCenterY,
    containerWidthPx = containerWidthPx,
    containerHeightPx = containerHeightPx,
    cardWidthPx = cardWidthPx,
    cardHeightPx = cardHeightPx,
    edgePaddingPx = edgePaddingPx,
    topSafeInsetPx = topSafeInsetPx,
    bottomSafeLimitPx = bottomSafeLimitPx,
)

/**
 * 上方与左右两侧弧线重排（避让角色正前方聚焦区及底部问答区域）。
 */
internal fun computeArcSurroundOrbitPoint(
    index: Int,
    totalCount: Int,
    containerWidthPx: Float,
    containerHeightPx: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    avatarCenterX: Float,
    avatarCenterY: Float,
    clearanceRadiusPx: Float,
    baseRxPx: Float,
    baseRyPx: Float,
    jitterXPx: Float = 0f,
    jitterYPx: Float = 0f,
): OrbitPoint {
    if (totalCount <= 0) {
        return settleAttachmentCoords(
            offsetX = 0f,
            offsetY = -clearanceRadiusPx,
            fallbackX = 0f,
            fallbackY = -1f,
            avatarCenterX = avatarCenterX,
            avatarCenterY = avatarCenterY,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            cardWidthPx = cardWidthPx,
            cardHeightPx = cardHeightPx,
            edgePaddingPx = edgePaddingPx,
            topSafeInsetPx = topSafeInsetPx,
            bottomSafeLimitPx = bottomSafeLimitPx,
            clearanceRadiusPx = clearanceRadiusPx,
        )
    }

    val clampedIdx = index.coerceIn(0, totalCount - 1)
    val angleDeg = when (totalCount) {
        1 -> -90f
        2 -> if (clampedIdx == 0) -145f else -35f
        3 -> when (clampedIdx) {
            0 -> -170f
            1 -> -90f
            else -> -10f
        }
        else -> {
            val startDeg = -200f
            val endDeg = 20f
            startDeg + (endDeg - startDeg) * clampedIdx / (totalCount - 1).toFloat()
        }
    }
    val rad = angleDeg * (PI.toFloat() / 180f)
    val cosA = cos(rad)
    val sinA = sin(rad)
    val radialFactor = if (totalCount >= 6) {
        if (clampedIdx % 2 == 0) 0.92f else 1.08f
    } else {
        1f
    }

    val maxSafeRx = (containerWidthPx / 2f - edgePaddingPx - cardWidthPx / 2f)
        .coerceAtLeast(clearanceRadiusPx)
    val maxUpRy = (avatarCenterY - topSafeInsetPx - cardHeightPx / 2f)
        .coerceAtLeast(clearanceRadiusPx)
    val maxDownRy = (bottomSafeLimitPx - avatarCenterY - cardHeightPx / 2f)
        .coerceAtLeast(0f)
    val rx = minOf(baseRxPx, maxSafeRx)
    val ry = if (sinA < 0f) {
        minOf(baseRyPx, maxUpRy)
    } else {
        minOf(baseRyPx, maxDownRy)
    }

    val rawX = cosA * rx * radialFactor + jitterXPx
    val rawY = sinA * ry * radialFactor + jitterYPx

    return settleAttachmentCoords(
        offsetX = rawX,
        offsetY = rawY,
        fallbackX = cosA,
        fallbackY = sinA,
        avatarCenterX = avatarCenterX,
        avatarCenterY = avatarCenterY,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = edgePaddingPx,
        topSafeInsetPx = topSafeInsetPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
        clearanceRadiusPx = clearanceRadiusPx,
    )
}

private fun clampOrbitCoords(
    offsetX: Float,
    offsetY: Float,
    avatarCenterX: Float,
    avatarCenterY: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
): OrbitPoint {
    val halfWidth = cardWidthPx / 2f
    val halfHeight = cardHeightPx / 2f
    val minCenterX = edgePaddingPx + halfWidth
    val maxCenterX = maxOf(minCenterX, containerWidthPx - edgePaddingPx - halfWidth)
    val minCenterY = topSafeInsetPx + halfHeight
    val effectiveBottom = minOf(containerHeightPx - edgePaddingPx, bottomSafeLimitPx)
    val maxCenterY = maxOf(minCenterY, effectiveBottom - halfHeight)

    val clampedX = (avatarCenterX + offsetX).coerceIn(minCenterX, maxCenterX) - avatarCenterX
    val clampedY = (avatarCenterY + offsetY).coerceIn(minCenterY, maxCenterY) - avatarCenterY
    return OrbitPoint(clampedX, clampedY)
}

internal fun inputOrbitSlotOffsetsDp(): List<OrbitPoint> =
    INPUT_ORBIT_SLOTS.map { OrbitPoint(it.offsetX.value, it.offsetY.value) }

internal fun settleAttachmentCoords(
    offsetX: Float,
    offsetY: Float,
    fallbackX: Float,
    fallbackY: Float,
    avatarCenterX: Float,
    avatarCenterY: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    clearanceRadiusPx: Float,
): OrbitPoint {
    val distance = sqrt(offsetX * offsetX + offsetY * offsetY)
    val fallbackDist = sqrt(fallbackX * fallbackX + fallbackY * fallbackY)
    val adjusted = if (distance < clearanceRadiusPx) {
        val dirX: Float
        val dirY: Float
        when {
            distance > 0.5f -> {
                dirX = offsetX / distance
                dirY = offsetY / distance
            }
            fallbackDist > 0.5f -> {
                dirX = fallbackX / fallbackDist
                dirY = fallbackY / fallbackDist
            }
            else -> {
                dirX = 0f
                dirY = -1f
            }
        }
        OrbitPoint(dirX * clearanceRadiusPx, dirY * clearanceRadiusPx)
    } else {
        OrbitPoint(offsetX, offsetY)
    }

    val clamped = clampOrbitCoords(
        offsetX = adjusted.x,
        offsetY = adjusted.y,
        avatarCenterX = avatarCenterX,
        avatarCenterY = avatarCenterY,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = edgePaddingPx,
        topSafeInsetPx = topSafeInsetPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
    )
    if (sqrt(clamped.x * clamped.x + clamped.y * clamped.y) >= clearanceRadiusPx) {
        return clamped
    }
    val horizontalMag = sqrt((clearanceRadiusPx * clearanceRadiusPx - clamped.y * clamped.y).coerceAtLeast(0f))
    val preferredSide = when {
        clamped.x > 0.5f -> 1f
        clamped.x < -0.5f -> -1f
        fallbackX >= 0f -> 1f
        else -> -1f
    }
    return clampOrbitCoords(
        offsetX = preferredSide * horizontalMag,
        offsetY = clamped.y,
        avatarCenterX = avatarCenterX,
        avatarCenterY = avatarCenterY,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = edgePaddingPx,
        topSafeInsetPx = topSafeInsetPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
    )
}

private fun settleAttachmentOffset(
    offset: Offset,
    fallbackDirection: Offset,
    avatarCenter: Offset,
    containerSize: IntSize,
    cardWidthPx: Float,
    cardHeightPx: Float,
    edgePaddingPx: Float,
    topSafeInsetPx: Float,
    bottomSafeLimitPx: Float,
    clearanceRadiusPx: Float,
): Offset {
    val point = settleAttachmentCoords(
        offsetX = offset.x,
        offsetY = offset.y,
        fallbackX = fallbackDirection.x,
        fallbackY = fallbackDirection.y,
        avatarCenterX = avatarCenter.x,
        avatarCenterY = avatarCenter.y,
        containerWidthPx = containerSize.width.toFloat(),
        containerHeightPx = containerSize.height.toFloat(),
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = edgePaddingPx,
        topSafeInsetPx = topSafeInsetPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
        clearanceRadiusPx = clearanceRadiusPx,
    )
    return Offset(point.x, point.y)
}

private fun loadPhotoThumbnail(
    context: Context,
    uri: Uri,
    targetSizePx: Int,
): ImageBitmap? = runCatching {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        val maxDim = maxOf(width, height)
        if (maxDim > targetSizePx && maxDim > 0) {
            val scale = targetSizePx.toFloat() / maxDim
            val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
            val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
            decoder.setTargetSize(targetWidth, targetHeight)
        }
    }.asImageBitmap()
}.getOrNull()

private val PHOTO_CARD_SIZE = 54.dp
private val PHOTO_CORNER_RADIUS = 14.dp
private val DOCUMENT_CARD_WIDTH = 50.dp
private val DOCUMENT_CARD_HEIGHT = 64.dp
private val NOTE_CARD_WIDTH = 82.dp
private val NOTE_CARD_HEIGHT = 58.dp
private val NOTE_CORNER_RADIUS = 14.dp
private val CARD_LAYER_PADDING = 16.dp
private val BADGE_CONTAINER_OVERHANG = 6.dp
private val AVATAR_CLEARANCE_RADIUS = 72.dp
private val SURROUND_AVATAR_CLEARANCE_RADIUS = 108.dp
private val FOCUS_FRONT_OFFSET_Y = 108.dp
private val SURROUND_ORBIT_RX = 132.dp
private val SURROUND_ORBIT_RY = 160.dp
private val NOTE_EMERGE_START_Y = 56.dp
private val CONTAINER_EDGE_PADDING = 14.dp
private val BOB_AMPLITUDE = 3.5.dp

private const val THUMBNAIL_TARGET_PX = 240
private const val THUMBNAIL_DETAIL_TARGET_PX = 960
private const val BOB_PERIOD_MS = 3_400
private const val BOB_FRAME_INTERVAL_MS = 33L
private const val BOB_MAX_DT_NANOS = 80_000_000L
private const val BOB_PHASE_STEP_RAD = 1.15f
private const val SWAY_AMPLITUDE_DEG = 2f
private const val DRAG_SCALE = 1.08f
private const val FOCUS_CARD_SCALE = 1.20f
private const val FOCUS_CROP_PHOTO_SCALE = 1.42f
private const val FOCUSED_CARD_Z_INDEX = 1000f
private const val OUTGOING_CARD_Z_INDEX = 500f
private const val CROP_BREATHING_PADDING = 1.08f
private const val MIN_ACTIVE_CROP_ZOOM = 1.65f
private const val MAX_ACTIVE_CROP_ZOOM = 3.20f
private const val RETICLE_MAX_SPAN = 0.62f
private const val RETICLE_MIN_SPAN = 0.28f
private const val RETICLE_MIN_EDGE_MARGIN = 0.16f
private const val RETICLE_EDGE_SHIFT_WEIGHT = 0.55f
private const val REMOVE_ANIM_MS = 160
private const val TILT_JITTER_DEG = 4.5f
private const val MAX_TILT_DEG = 24f
private const val POSITION_JITTER_X_DP = 7f
private const val POSITION_JITTER_Y_DP = 6f

private val INPUT_ORBIT_SLOTS = listOf(
    OrbitSlot(offsetX = (-96).dp, offsetY = (-8).dp, tiltDeg = -16f),
    OrbitSlot(offsetX = 96.dp, offsetY = (-4).dp, tiltDeg = 13f),
    OrbitSlot(offsetX = (-64).dp, offsetY = (-84).dp, tiltDeg = 19f),
    OrbitSlot(offsetX = 68.dp, offsetY = (-80).dp, tiltDeg = -12f),
    OrbitSlot(offsetX = 0.dp, offsetY = (-116).dp, tiltDeg = 6f),
    OrbitSlot(offsetX = (-146).dp, offsetY = (-52).dp, tiltDeg = -22f),
    OrbitSlot(offsetX = 146.dp, offsetY = (-48).dp, tiltDeg = -7f),
    OrbitSlot(offsetX = (-118).dp, offsetY = (-138).dp, tiltDeg = 15f),
    OrbitSlot(offsetX = 118.dp, offsetY = (-134).dp, tiltDeg = 21f),
)
