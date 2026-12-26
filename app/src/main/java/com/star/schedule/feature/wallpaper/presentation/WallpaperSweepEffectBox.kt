package com.star.schedule.feature.wallpaper.presentation

import android.graphics.RuntimeShader
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.star.schedule.core.designsystem.LocalSuppressEnterAnimations
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.wallpaper.domain.OklabColor
import com.star.schedule.feature.wallpaper.domain.SweepDirection
import com.star.schedule.feature.wallpaper.domain.SweepParticle
import com.star.schedule.feature.wallpaper.domain.SweepParticleSpot
import com.star.schedule.feature.wallpaper.domain.SweepSourceRect
import com.star.schedule.feature.wallpaper.domain.SweepWaveFront
import com.star.schedule.feature.wallpaper.domain.SweepWaveStyle
import com.star.schedule.feature.wallpaper.domain.SweepWaveTimeline
import com.star.schedule.feature.wallpaper.domain.SweepWaveType
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepEvent
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepPaletteGenerator
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 离屏快照就绪门控：仅在 Sweep `Capturing` 阶段注入对应录制子树（常态为 `null`，零开销）。
 *
 * 子树内的照片壁纸、缩略图、表情壁纸与无遮罩分区亮度在尚未拿到有效像素前登记挂起计数；
 * 只有当子树内所有异步视觉资源全部就绪，且 `drawWithContent` 实际完成一次完整绘制录制后，
 * [recordedReadyFrame] 才会置为 `true`，彻底杜绝截到空白背景帧。
 */
internal class SweepCaptureGate(
    initiallyRecorded: Boolean = false,
) {
    private var pendingCount by mutableIntStateOf(0)
    var recordedReadyFrame by mutableStateOf(initiallyRecorded)

    val isContentReady: Boolean
        get() = pendingCount == 0

    fun acquirePending() {
        pendingCount++
        recordedReadyFrame = false
    }

    fun releasePending() {
        pendingCount = (pendingCount - 1).coerceAtLeast(0)
    }
}

internal val LocalSweepCaptureGate = compositionLocalOf<SweepCaptureGate?> { null }

@Composable
internal fun ReportSweepContentReady(isReady: Boolean) {
    val gate = LocalSweepCaptureGate.current ?: return
    DisposableEffect(gate, isReady) {
        if (!isReady) {
            gate.acquirePending()
            onDispose { gate.releasePending() }
        } else {
            onDispose {}
        }
    }
}

/**
 * 承载壁纸切换 Liquid Glass `Sweep` 光波特效的通用容器：
 * - 静止态下直接渲染 `content(currentWallpaper)`，零额外离屏层与帧循环开销；
 * - 收到匹配当前容器的 [event] 时，先在 `Preloading` 阶段锁存并显示旧壁纸画面（消除抢跳与返回首帧闪烁），
 *   并行预热新旧壁纸位图缓存、分区亮度与多色代表簇；
 * - 缓存齐备且页面进入 `RESUMED` 后进入 `Capturing` 阶段挂载离屏新画面，待 [SweepCaptureGate] 确认新旧图层均已把完整壁纸像素录制进 `GraphicsLayer` 后再回读纹理并切入 `Running`；
 * - 若动画中途（含波前扫过后的边缘余晖消散期）再次切换壁纸，主槽位始终锁存在上一轮的 `targetWallpaper` 而不提前暴露新一轮 `currentWallpaper`，从而让 `compositeLayer` 准确截得当前正在显示的旧画面无缝接力；
 * - [overlay] 独立于折射采样层绘制在最外层，传入与波前清场同步切换的当前可见壁纸（例如预览卡片外描边随波前扫过平滑换色，不抢跑也不被蓄力向心拉伸）。
 */
@Composable
fun WallpaperSweepEffectBox(
    currentWallpaper: WallpaperState,
    event: WallpaperSweepEvent?,
    onConsumeEvent: (Long) -> Unit,
    cornerRadius: Dp,
    anticipationSeconds: Float,
    loadAccentColors: suspend (WallpaperState) -> List<Int>,
    preloadWallpaper: suspend (WallpaperState, IntSize) -> Unit,
    blockTouchesWhileCrossing: Boolean = false,
    modifier: Modifier = Modifier,
    overlay: @Composable BoxScope.(displayedWallpaper: WallpaperState) -> Unit = {},
    content: @Composable (WallpaperState) -> Unit,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colorScheme = MaterialTheme.colorScheme
    val fallbackThemeColors = remember(
        colorScheme.primary,
        colorScheme.tertiary,
        colorScheme.secondary,
    ) {
        listOf(
            colorScheme.primary.toArgb(),
            colorScheme.tertiary.toArgb(),
            colorScheme.secondary.toArgb(),
        )
    }

    val currentOnConsume by rememberUpdatedState(onConsumeEvent)
    val currentLoadAccents by rememberUpdatedState(loadAccentColors)
    val currentPreload by rememberUpdatedState(preloadWallpaper)
    val currentFallbackColors by rememberUpdatedState(fallbackThemeColors)

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var stage by remember { mutableStateOf<SweepExecutionStage>(SweepExecutionStage.Idle) }
    // 已开始处理或消费的最后一个事件 id，防止重组重复重启同一事件。
    var handledEventId by remember { mutableStateOf(-1L) }
    // 最近一轮已完成过渡的目标壁纸：当上游观察流（如切回主页重订阅 IO 校验）短暂落后一拍时兜底保持目标壁纸不退回空白。
    var settledTargetWallpaper by remember { mutableStateOf<WallpaperState?>(null) }

    LaunchedEffect(currentWallpaper) {
        if (settledTargetWallpaper != null && currentWallpaper == settledTargetWallpaper) {
            settledTargetWallpaper = null
        }
    }

    val oldCaptureLayer = rememberGraphicsLayer()
    val newCaptureLayer = rememberGraphicsLayer()
    val compositeLayer = rememberGraphicsLayer()

    val runtimeShader = remember {
        runCatching { RuntimeShader(SWEEP_WAVE_AGSL) }
            .onFailure { Log.e("WallpaperSweep", "Failed to compile SWEEP_WAVE_AGSL", it) }
            .getOrNull()
    }
    val shaderPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }

    DisposableEffect(Unit) {
        onDispose {
            (stage as? SweepExecutionStage.Running)?.release()
        }
    }

    // 动画开关关闭或着色器不可用时立即消费事件，直接呈现目标状态。
    LaunchedEffect(event?.id, animationsEnabled, runtimeShader) {
        val incoming = event ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) {
            handledEventId = incoming.id
            settledTargetWallpaper = incoming.newWallpaper
            (stage as? SweepExecutionStage.Running)?.let { running ->
                running.release()
                currentOnConsume(running.eventId)
            }
            stage = SweepExecutionStage.Idle
            currentOnConsume(incoming.id)
        }
    }

    // 新事件到来时进入 Preloading：
    // 若当前已有正在运行的 Sweep，由于主内容槽位绑定的是 running.targetWallpaper（即本轮的旧画面），
    // compositeLayer 此刻定格的画面绝不会混入新一轮的 currentWallpaper，可直接截取作为无缝接力起点。
    LaunchedEffect(event?.id, animationsEnabled, runtimeShader) {
        val incoming = event ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) return@LaunchedEffect
        if (incoming.id == handledEventId) return@LaunchedEffect
        handledEventId = incoming.id

        val previousStage = stage
        val interruptedSnapshot: ImageBitmap? = if (
            previousStage is SweepExecutionStage.Running &&
            containerSize.width > 0 &&
            containerSize.height > 0
        ) {
            runCatching { compositeLayer.toImageBitmap() }.getOrNull()
        } else {
            null
        }
        when (previousStage) {
            is SweepExecutionStage.Preloading -> currentOnConsume(previousStage.event.id)
            is SweepExecutionStage.Capturing -> currentOnConsume(previousStage.event.id)
            is SweepExecutionStage.Running -> {
                previousStage.release()
                currentOnConsume(previousStage.eventId)
            }
            SweepExecutionStage.Idle -> Unit
        }
        stage = SweepExecutionStage.Preloading(
            event = incoming,
            interruptedSnapshot = interruptedSnapshot,
        )
    }

    val activeStage = stage

    // Preloading 阶段：在挂载离屏新壁纸子树之前先完成双壁纸位图、分区亮度与代表色预热，并等待页面 RESUMED。
    LaunchedEffect(activeStage, animationsEnabled) {
        val preloading = activeStage as? SweepExecutionStage.Preloading ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) {
            settledTargetWallpaper = preloading.event.newWallpaper
            stage = SweepExecutionStage.Idle
            currentOnConsume(preloading.event.id)
            return@LaunchedEffect
        }

        val size = if (containerSize.width > 0 && containerSize.height > 0) {
            containerSize
        } else {
            snapshotFlow { containerSize }.first { it.width > 0 && it.height > 0 }
        }

        val accentColors = coroutineScope {
            val warmOldJob = if (preloading.interruptedSnapshot == null) {
                async {
                    runCatching { currentPreload(preloading.event.previousWallpaper, size) }
                }
            } else {
                null
            }
            val warmNewJob = async {
                runCatching { currentPreload(preloading.event.newWallpaper, size) }
            }
            val accentsJob = async {
                if (preloading.event.accentColorsArgb.isNotEmpty()) {
                    preloading.event.accentColorsArgb
                } else {
                    runCatching { currentLoadAccents(preloading.event.newWallpaper) }
                        .getOrDefault(emptyList())
                }
            }
            warmOldJob?.await()
            warmNewJob.await()
            accentsJob.await()
        }

        // 等待页面进入 RESUMED（跨 Activity 返回过渡落地后再录制双画面并起跑蓄力与光波）。
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            snapshotFlow { lifecycleOwner.lifecycle.currentState }
                .first { it.isAtLeast(Lifecycle.State.RESUMED) }
        }

        stage = SweepExecutionStage.Capturing(
            event = preloading.event,
            interruptedSnapshot = preloading.interruptedSnapshot,
            accentColors = accentColors,
        )
    }

    // Capturing 阶段：等待新旧离屏子树所有位图资源真正就绪且完成一次 drawWithContent 录制后，回读快照并预评估首帧波前切入 Running。
    LaunchedEffect(activeStage, animationsEnabled) {
        val capturing = activeStage as? SweepExecutionStage.Capturing ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) {
            settledTargetWallpaper = capturing.event.newWallpaper
            stage = SweepExecutionStage.Idle
            currentOnConsume(capturing.event.id)
            return@LaunchedEffect
        }

        val size = if (containerSize.width > 0 && containerSize.height > 0) {
            containerSize
        } else {
            snapshotFlow { containerSize }.first { it.width > 0 && it.height > 0 }
        }

        // 严格等待 oldCaptureLayer 与 newCaptureLayer 均在所有异步图片非空的前提下完成实际绘制录制。
        withTimeoutOrNull(CAPTURE_READY_TIMEOUT_MS) {
            snapshotFlow {
                capturing.oldGate.recordedReadyFrame && capturing.newGate.recordedReadyFrame
            }.first { it }
        }
        // 等当前绘制帧向 RenderThread 提交完毕后再执行硬件图层回读。
        withFrameNanos { }

        val (oldImage, newImage) = coroutineScope {
            val oldDeferred = async {
                capturing.interruptedSnapshot
                    ?: runCatching { oldCaptureLayer.toImageBitmap() }
                        .onFailure { Log.e("WallpaperSweep", "Failed to capture old layer", it) }
                        .getOrNull()
            }
            val newDeferred = async {
                runCatching { newCaptureLayer.toImageBitmap() }
                    .onFailure { Log.e("WallpaperSweep", "Failed to capture new layer", it) }
                    .getOrNull()
            }
            oldDeferred.await() to newDeferred.await()
        }

        if (oldImage == null || newImage == null ||
            oldImage.width <= 0 || oldImage.height <= 0 ||
            newImage.width <= 0 || newImage.height <= 0
        ) {
            settledTargetWallpaper = capturing.event.newWallpaper
            stage = SweepExecutionStage.Idle
            currentOnConsume(capturing.event.id)
            return@LaunchedEffect
        }

        val widthPx = size.width.toFloat()
        val heightPx = size.height.toFloat()
        val densityValue = density.density.coerceAtLeast(0.5f)
        val widthDp = widthPx / densityValue
        val heightDp = heightPx / densityValue
        val viewportScale = SweepWaveTimeline.resolveViewportScale(widthDp, heightDp)
        val virtualWidth = widthDp / viewportScale
        val virtualHeight = heightDp / viewportScale
        val pxPerPt = widthPx / max(virtualWidth, 1f)
        val cornerPt = (with(density) { cornerRadius.toPx() }) / max(pxPerPt, 0.1f)

        val preparedRunning = withContext(Dispatchers.Default) {
            val (oldTex, newTex) = coroutineScope {
                val oldJob = async {
                    buildSweepScreenTextures(
                        snapshot = oldImage,
                        nearBlurPt = SweepWaveTimeline.NEAR_BLUR_PT,
                        farBlurPt = 18f,
                        pxPerPt = pxPerPt,
                    )
                }
                val newJob = async {
                    buildSweepScreenTextures(
                        snapshot = newImage,
                        nearBlurPt = SweepWaveTimeline.NEAR_BLUR_PT,
                        farBlurPt = 18f,
                        pxPerPt = pxPerPt,
                    )
                }
                oldJob.await() to newJob.await()
            }
            // 按 Distortion Waves 表面明度阈值（相对亮度 > 0.30）决定深色或浅色表面光学参数。
            val isLightSurface = newTex.averageLuminance > 0.30f
            val palette = WallpaperSweepPaletteGenerator.generate(
                wallpaper = capturing.event.newWallpaper,
                isLightSurface = isLightSurface,
                accentColorsArgb = capturing.accentColors,
                fallbackThemeColorsArgb = currentFallbackColors,
            )
            val waveType = when (capturing.event.direction) {
                SweepDirection.CENTER -> SweepWaveType.CENTER
                SweepDirection.LEFT,
                SweepDirection.RIGHT,
                -> SweepWaveType.HORIZONTAL
                SweepDirection.TOP,
                SweepDirection.BOTTOM,
                -> SweepWaveType.VERTICAL
            }
            val rawStyle = SweepWaveTimeline.defaultStyle(
                type = waveType,
                palette = palette,
                cornerRadiusPt = cornerPt,
                viewportScale = viewportScale,
                anticipationOverride = anticipationSeconds,
            )
            val finalStyle = if (isLightSurface) {
                SweepWaveTimeline.applyLightSurfaceStyle(rawStyle)
            } else {
                rawStyle
            }
            val (palOklab, aheadOklab, behindOklab) = precomputePaletteOklab(finalStyle)
            val sourceRect = SweepWaveTimeline.sourceRectFor(
                direction = capturing.event.direction,
                virtualWidth = virtualWidth,
                virtualHeight = virtualHeight,
            )
            val particles = SweepWaveTimeline.createParticles(finalStyle)

            SweepExecutionStage.Running(
                eventId = capturing.event.id,
                previousWallpaper = capturing.event.previousWallpaper,
                targetWallpaper = capturing.event.newWallpaper,
                direction = capturing.event.direction,
                oldTextures = oldTex,
                newTextures = newTex,
                virtualWidth = virtualWidth,
                virtualHeight = virtualHeight,
                pxPerPt = pxPerPt,
                style = finalStyle,
                sourceRect = sourceRect,
                isLightSurface = isLightSurface,
                palOklab = palOklab,
                aheadOklab = aheadOklab,
                behindOklab = behindOklab,
                particles = particles,
                totalDurationSec = SweepWaveTimeline.totalDurationSeconds(finalStyle),
            ).also { initialized ->
                // 在进入 Running 首帧绘制前就预填好 progress = 0f 的蓄力波前几何与光斑，消除首帧未初始化默认值闪跳。
                SweepWaveTimeline.evaluateFront(
                    progress = 0f,
                    source = sourceRect,
                    width = virtualWidth,
                    height = virtualHeight,
                    style = finalStyle,
                    out = initialized.front,
                )
                SweepWaveTimeline.evaluateRimLumps(
                    timeSec = initialized.front.time,
                    width = virtualWidth,
                    height = virtualHeight,
                    cornerRadius = finalStyle.cornerRadius,
                    pulse = finalStyle.rimPulse,
                    out = initialized.lumps,
                )
            }
        }

        settledTargetWallpaper = capturing.event.newWallpaper
        stage = preparedRunning
    }

    var progress by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableIntStateOf(0) }

    // Running 阶段：逐帧推进物理时间轴，波前清场时消费外部事件，余晖结束后释放离屏模糊纹理回到静止态。
    LaunchedEffect(activeStage, animationsEnabled) {
        val running = activeStage as? SweepExecutionStage.Running ?: return@LaunchedEffect
        if (!animationsEnabled) {
            settledTargetWallpaper = running.targetWallpaper
            running.release()
            stage = SweepExecutionStage.Idle
            currentOnConsume(running.eventId)
            return@LaunchedEffect
        }
        progress = 0f
        var consumedEvent = false
        var startNanos = 0L
        while (isActive) {
            val nowNanos = withFrameNanos { it }
            if (startNanos == 0L) startNanos = nowNanos
            val elapsedSec = ((nowNanos - startNanos) / 1_000_000_000.0).toFloat().coerceAtLeast(0f)
            val p = (elapsedSec / max(running.totalDurationSec, 0.1f)).coerceIn(0f, 1f)
            SweepWaveTimeline.evaluateFront(
                progress = p,
                source = running.sourceRect,
                width = running.virtualWidth,
                height = running.virtualHeight,
                style = running.style,
                out = running.front,
            )
            SweepWaveTimeline.evaluateRimLumps(
                timeSec = running.front.time,
                width = running.virtualWidth,
                height = running.virtualHeight,
                cornerRadius = running.style.cornerRadius,
                pulse = running.style.rimPulse,
                out = running.lumps,
            )
            progress = p
            if (running.front.hasCleared != running.frontCleared) {
                running.frontCleared = running.front.hasCleared
                if (running.frontCleared && !consumedEvent) {
                    consumedEvent = true
                    currentOnConsume(running.eventId)
                }
            }
            frameTick++
            if (p >= 1f) {
                if (!consumedEvent) {
                    consumedEvent = true
                    currentOnConsume(running.eventId)
                }
                running.release()
                stage = SweepExecutionStage.Idle
                break
            }
        }
    }

    val pendingUnprocessed = event?.takeIf { incoming ->
        incoming.id != handledEventId && animationsEnabled && runtimeShader != null
    }
    val preloadingStage = activeStage as? SweepExecutionStage.Preloading
    val capturingStage = activeStage as? SweepExecutionStage.Capturing
    val runningStage = activeStage as? SweepExecutionStage.Running
    val runningFrontCleared = runningStage?.frontCleared == true

    // 当前画面在用户视觉上正在呈现的壁纸（供外层描边等 overlay 与波前清场严格同步切换，绝不抢跑）。
    val effectiveDisplayedWallpaper = when {
        preloadingStage != null -> preloadingStage.event.previousWallpaper
        capturingStage != null -> capturingStage.event.previousWallpaper
        runningStage != null -> if (runningFrontCleared) {
            runningStage.targetWallpaper
        } else {
            runningStage.previousWallpaper
        }
        pendingUnprocessed != null -> pendingUnprocessed.previousWallpaper
        currentWallpaper == WallpaperState.None && settledTargetWallpaper != null &&
            settledTargetWallpaper != WallpaperState.None
        -> settledTargetWallpaper!!
        else -> currentWallpaper
    }

    Box(
        modifier = modifier.onSizeChanged { containerSize = it },
    ) {
        // 内部折射合成层：overlay 放在这一层之外，避免卡片边框被 compositeLayer 截入折射纹理。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (activeStage !is SweepExecutionStage.Idle) {
                        Modifier.drawWithContent {
                            compositeLayer.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(compositeLayer)
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            // 仅在 Capturing 阶段（Preloading 已完成缓存预热后）离屏静默录制目标新壁纸画面（屏幕上 0 像素可见）。
            if (capturingStage != null) {
                CompositionLocalProvider(
                    LocalSuppressEnterAnimations provides true,
                    LocalSweepCaptureGate provides capturingStage.newGate,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                newCaptureLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                if (capturingStage.newGate.isContentReady &&
                                    !capturingStage.newGate.recordedReadyFrame
                                ) {
                                    capturingStage.newGate.recordedReadyFrame = true
                                }
                            },
                    ) {
                        content(capturingStage.event.newWallpaper)
                    }
                }
            }

            // 主内容子树全程保持同一组合槽位不销毁重建，保留内部滚动位置与已播放状态：
            // - Running 阶段固定绑定 runningStage.targetWallpaper（而非外部可能已变为下一次点击的 currentWallpaper），
            //   确保余晖期再次点击切换壁纸时不会提前渲染新一轮壁纸并污染 compositeLayer 接力快照。
            val primaryWallpaper = when {
                preloadingStage != null -> preloadingStage.event.previousWallpaper
                capturingStage != null -> capturingStage.event.previousWallpaper
                runningStage != null -> runningStage.targetWallpaper
                pendingUnprocessed != null -> pendingUnprocessed.previousWallpaper
                currentWallpaper == WallpaperState.None && settledTargetWallpaper != null &&
                    settledTargetWallpaper != WallpaperState.None
                -> settledTargetWallpaper!!
                else -> currentWallpaper
            }
            val suppressPrimaryEnter = preloadingStage != null ||
                capturingStage != null ||
                pendingUnprocessed != null ||
                runningStage != null
            val interruptedBitmap = preloadingStage?.interruptedSnapshot
                ?: capturingStage?.interruptedSnapshot
            val showInterruptedCanvas = interruptedBitmap != null
            val primaryCaptureGate = if (capturingStage != null && !showInterruptedCanvas) {
                capturingStage.oldGate
            } else {
                null
            }

            CompositionLocalProvider(
                LocalSuppressEnterAnimations provides (
                    LocalSuppressEnterAnimations.current || suppressPrimaryEnter
                    ),
                LocalSweepCaptureGate provides primaryCaptureGate,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            when {
                                capturingStage != null && !showInterruptedCanvas ->
                                    Modifier.drawWithContent {
                                        oldCaptureLayer.record {
                                            this@drawWithContent.drawContent()
                                        }
                                        drawLayer(oldCaptureLayer)
                                        if (capturingStage.oldGate.isContentReady &&
                                            !capturingStage.oldGate.recordedReadyFrame
                                        ) {
                                            capturingStage.oldGate.recordedReadyFrame = true
                                        }
                                    }
                                runningStage != null || showInterruptedCanvas ->
                                    Modifier.graphicsLayer {
                                        alpha = if (runningFrontCleared) 1f else 0f
                                    }
                                else -> Modifier
                            },
                        ),
                ) {
                    content(primaryWallpaper)
                }
            }

            if (interruptedBitmap != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawImage(interruptedBitmap)
                }
            }

            if (runningStage != null && runtimeShader != null) {
                val shouldBlockInput = blockTouchesWhileCrossing && !runningFrontCleared
                val particleBaseColor = if (runningStage.isLightSurface) {
                    Color(0xFF0D0D0D)
                } else {
                    Color.White
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (shouldBlockInput) {
                                Modifier.pointerInput(runningStage.eventId) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(
                                            requireUnconsumed = false,
                                            pass = PointerEventPass.Initial,
                                        )
                                        down.consume()
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    // 读取 frameTick 订阅逐帧重绘，不触发外层组合与测量。
                    if (frameTick < 0 || size.width <= 1f || size.height <= 1f) return@Canvas

                    val flipX = runningStage.direction == SweepDirection.RIGHT
                    val flipY = runningStage.direction == SweepDirection.TOP
                    val cleared = runningStage.front.hasCleared

                    bindSweepShaderUniforms(
                        shader = runtimeShader,
                        oldTextures = runningStage.oldTextures,
                        newTextures = runningStage.newTextures,
                        virtualWidth = runningStage.virtualWidth,
                        virtualHeight = runningStage.virtualHeight,
                        pixelWidth = size.width,
                        pixelHeight = size.height,
                        flipX = flipX,
                        flipY = flipY,
                        front = runningStage.front,
                        style = runningStage.style,
                        lumps = runningStage.lumps,
                        palOklab = runningStage.palOklab,
                        aheadOklab = runningStage.aheadOklab,
                        behindOklab = runningStage.behindOklab,
                        isLightSurface = runningStage.isLightSurface,
                        floorShare = if (cleared) 0f else 1f,
                        sameScreen = cleared,
                    )
                    // 每次更新 RuntimeShader uniform 后必须显式重绑 Paint.setShader，
                    // 规避 Compose ShaderBrush 在 Paint.shader 引用相同时短路跳过 native SkShader 重建。
                    drawIntoCanvas { canvas ->
                        shaderPaint.shader = null
                        shaderPaint.shader = runtimeShader
                        canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
                    }

                    // 绘制星尘微粒（蓄力汇入 + 波前散逸闪烁）。
                    val scaleX = size.width / max(runningStage.virtualWidth, 1f)
                    val scaleY = size.height / max(runningStage.virtualHeight, 1f)
                    val spot = runningStage.particleSpot
                    val particles = runningStage.particles
                    for (idx in particles.indices) {
                        val particle = particles[idx]
                        SweepWaveTimeline.evaluateParticle(
                            particle = particle,
                            front = runningStage.front,
                            source = runningStage.sourceRect,
                            style = runningStage.style,
                            out = spot,
                        )
                        val alpha = spot.alpha.coerceIn(0f, 1f)
                        if (alpha <= 0.004f) continue
                        val vx = if (flipX) runningStage.virtualWidth - spot.x else spot.x
                        val vy = if (flipY) runningStage.virtualHeight - spot.y else spot.y
                        val px = vx * scaleX
                        val py = vy * scaleY
                        if (px < -8f || px > size.width + 8f || py < -8f || py > size.height + 8f) {
                            continue
                        }
                        val radiusPx = max(particle.size * runningStage.pxPerPt * 0.5f, 1f)
                        drawCircle(
                            color = particleBaseColor.copy(alpha = alpha),
                            radius = radiusPx,
                            center = Offset(px, py),
                        )
                    }
                }
            }
        }

        overlay(effectiveDisplayedWallpaper)
    }
}

private const val CAPTURE_READY_TIMEOUT_MS = 1_500L

private sealed interface SweepExecutionStage {
    data object Idle : SweepExecutionStage

    data class Preloading(
        val event: WallpaperSweepEvent,
        val interruptedSnapshot: ImageBitmap? = null,
    ) : SweepExecutionStage

    class Capturing(
        val event: WallpaperSweepEvent,
        val interruptedSnapshot: ImageBitmap? = null,
        val accentColors: List<Int>,
    ) : SweepExecutionStage {
        val oldGate = SweepCaptureGate(initiallyRecorded = interruptedSnapshot != null)
        val newGate = SweepCaptureGate(initiallyRecorded = false)
    }

    class Running(
        val eventId: Long,
        val previousWallpaper: WallpaperState,
        val targetWallpaper: WallpaperState,
        val direction: SweepDirection,
        val oldTextures: SweepScreenTextures,
        val newTextures: SweepScreenTextures,
        val virtualWidth: Float,
        val virtualHeight: Float,
        val pxPerPt: Float,
        val style: SweepWaveStyle,
        val sourceRect: SweepSourceRect,
        val isLightSurface: Boolean,
        val palOklab: List<OklabColor>,
        val aheadOklab: OklabColor,
        val behindOklab: OklabColor,
        val particles: List<SweepParticle>,
        val totalDurationSec: Float,
    ) : SweepExecutionStage {
        val front = SweepWaveFront()
        val lumps = FloatArray(SweepWaveTimeline.RIM_LUMP_COUNT * 3)
        val particleSpot = SweepParticleSpot()
        var frontCleared by mutableStateOf(false)

        fun release() {
            oldTextures.release()
            newTextures.release()
        }
    }
}
