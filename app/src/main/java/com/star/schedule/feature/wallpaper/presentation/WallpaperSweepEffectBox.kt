package com.star.schedule.feature.wallpaper.presentation

import android.graphics.RuntimeShader
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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

/**
 * 承载壁纸切换 Liquid Glass `Sweep` 光波特效的通用容器：
 * - 静止态下直接渲染 `content(currentWallpaper)`，零额外离屏层与帧循环开销；
 * - 收到匹配当前容器的 [event] 时，先锁存并显示旧壁纸画面（消除跨页面返回首帧闪烁），
 *   并行预热新壁纸位图缓存与多色代表簇，待页面进入 `RESUMED` 后捕获新旧双画面快照并构建多级模糊纹理，
 *   随即由 AGSL [SWEEP_WAVE_AGSL] 单遍渲染蓄力引力吸合、折射色散波前、圆角边缘流光留色与星尘微粒；
 * - 若动画中途再次切换壁纸（如连点不同最近壁纸格），直接从当前正在显示的视觉帧无缝定格接力下一道新配色光波；
 * - 当波前完全扫出视图对角线（`hasCleared == true`）后，底层真实新页面立即露出并恢复交互，仅在顶层透明消散边缘余晖。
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
            (stage as? SweepExecutionStage.Running)?.release()
            stage = SweepExecutionStage.Idle
            currentOnConsume(incoming.id)
        }
    }

    // 新事件到来时进入 Preparing：若当前已有正在运行的 Sweep，直接定格此刻复合视觉帧作为新的旧画面，无缝接力。
    LaunchedEffect(event?.id, animationsEnabled, runtimeShader) {
        val incoming = event ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) return@LaunchedEffect
        if (incoming.id == handledEventId) return@LaunchedEffect
        handledEventId = incoming.id

        val interruptedSnapshot: ImageBitmap? = if (stage is SweepExecutionStage.Running &&
            containerSize.width > 0 &&
            containerSize.height > 0
        ) {
            runCatching { compositeLayer.toImageBitmap() }.getOrNull()
        } else {
            null
        }
        (stage as? SweepExecutionStage.Running)?.release()
        stage = SweepExecutionStage.Preparing(
            event = incoming,
            interruptedSnapshot = interruptedSnapshot,
        )
    }

    val activeStage = stage

    // Preparing 阶段：预热新旧壁纸位图 -> 等待尺寸就绪与页面 RESUMED -> 截取双画面 -> 构建着色器与调色板 -> 切入 Running。
    LaunchedEffect(activeStage, animationsEnabled) {
        val preparing = activeStage as? SweepExecutionStage.Preparing ?: return@LaunchedEffect
        if (!animationsEnabled || runtimeShader == null) {
            stage = SweepExecutionStage.Idle
            currentOnConsume(preparing.event.id)
            return@LaunchedEffect
        }

        val size = if (containerSize.width > 0 && containerSize.height > 0) {
            containerSize
        } else {
            snapshotFlow { containerSize }.first { it.width > 0 && it.height > 0 }
        }

        // 先并行预热新旧壁纸位图缓存与照片多色代表簇，确保接下来录制的图层首帧即贴有完整高清壁纸。
        if (preparing.interruptedSnapshot == null) {
            runCatching { currentPreload(preparing.event.previousWallpaper, size) }
        }
        runCatching { currentPreload(preparing.event.newWallpaper, size) }

        val accentColors = if (preparing.event.accentColorsArgb.isNotEmpty()) {
            preparing.event.accentColorsArgb
        } else {
            runCatching { currentLoadAccents(preparing.event.newWallpaper) }.getOrDefault(emptyList())
        }

        // 等待页面进入 RESUMED（跨 Activity 返回动画落地后再正式起跑蓄力与光波）。
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            snapshotFlow { lifecycleOwner.lifecycle.currentState }
                .first { it.isAtLeast(Lifecycle.State.RESUMED) }
        }

        // 等待一帧确保预热后的位图已在 oldCaptureLayer / newCaptureLayer 完成组合与硬件录制，随即并行回读双图层。
        withFrameNanos { }

        val (oldImage, newImage) = coroutineScope {
            val oldDeferred = async {
                preparing.interruptedSnapshot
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

        currentOnConsume(preparing.event.id)

        if (oldImage == null || newImage == null ||
            oldImage.width <= 0 || oldImage.height <= 0 ||
            newImage.width <= 0 || newImage.height <= 0
        ) {
            stage = SweepExecutionStage.Idle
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
                wallpaper = preparing.event.newWallpaper,
                isLightSurface = isLightSurface,
                accentColorsArgb = accentColors,
                fallbackThemeColorsArgb = currentFallbackColors,
            )
            val waveType = when (preparing.event.direction) {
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
                direction = preparing.event.direction,
                virtualWidth = virtualWidth,
                virtualHeight = virtualHeight,
            )
            val particles = SweepWaveTimeline.createParticles(finalStyle)

            SweepExecutionStage.Running(
                eventId = preparing.event.id,
                direction = preparing.event.direction,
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
            )
        }

        stage = preparedRunning
    }

    var progress by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableIntStateOf(0) }
    var frontHasCleared by remember { mutableStateOf(false) }

    // Running 阶段：逐帧推进物理时间轴，完成后释放离屏模糊纹理并回到零开销静止态。
    LaunchedEffect(activeStage, animationsEnabled) {
        val running = activeStage as? SweepExecutionStage.Running ?: return@LaunchedEffect
        if (!animationsEnabled) {
            running.release()
            stage = SweepExecutionStage.Idle
            return@LaunchedEffect
        }
        progress = 0f
        frontHasCleared = false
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
            if (running.front.hasCleared != frontHasCleared) {
                frontHasCleared = running.front.hasCleared
            }
            frameTick++
            if (p >= 1f) {
                running.release()
                stage = SweepExecutionStage.Idle
                break
            }
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { containerSize = it }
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
        val pendingUnprocessed = (activeStage as? SweepExecutionStage.Idle)?.let {
            event?.takeIf { incoming ->
                incoming.id != handledEventId && animationsEnabled && runtimeShader != null
            }
        }
        val preparingStage = activeStage as? SweepExecutionStage.Preparing
        val runningStage = activeStage as? SweepExecutionStage.Running

        // 仅在 Preparing 阶段离屏静默录制目标新壁纸画面（不调用 drawLayer，因此屏幕上 0 像素可见）。
        if (preparingStage != null) {
            CompositionLocalProvider(LocalSuppressEnterAnimations provides true) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            newCaptureLayer.record {
                                this@drawWithContent.drawContent()
                            }
                        },
                ) {
                    content(preparingStage.event.newWallpaper)
                }
            }
        }

        // 主内容子树全程保持同一组合槽位不销毁重建，保留内部滚动位置与已播放状态：
        // - Idle（含事件刚到达首帧）与 Preparing 阶段展示旧壁纸并供 oldCaptureLayer 录制；
        // - Running 阶段切为最新壁纸，波前越过对角线前 alpha = 0 由顶层 Shader 绘制双画面透镜，越过后立刻显现接管交互。
        val primaryWallpaper = when {
            preparingStage != null -> preparingStage.event.previousWallpaper
            pendingUnprocessed != null -> pendingUnprocessed.previousWallpaper
            else -> currentWallpaper
        }
        val suppressPrimaryEnter = preparingStage != null ||
            pendingUnprocessed != null ||
            runningStage != null
        val showInterruptedCanvas = preparingStage?.interruptedSnapshot != null

        CompositionLocalProvider(
            LocalSuppressEnterAnimations provides (
                LocalSuppressEnterAnimations.current || suppressPrimaryEnter
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            preparingStage != null && !showInterruptedCanvas ->
                                Modifier.drawWithContent {
                                    oldCaptureLayer.record {
                                        this@drawWithContent.drawContent()
                                    }
                                    drawLayer(oldCaptureLayer)
                                }
                            runningStage != null || showInterruptedCanvas ->
                                Modifier.graphicsLayer {
                                    alpha = if (runningStage != null && frontHasCleared) 1f else 0f
                                }
                            else -> Modifier
                        },
                    ),
            ) {
                content(primaryWallpaper)
            }
        }

        if (preparingStage?.interruptedSnapshot != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(preparingStage.interruptedSnapshot)
            }
        }

        if (runningStage != null && runtimeShader != null) {
            val shouldBlockInput = blockTouchesWhileCrossing && !frontHasCleared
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
}

private sealed interface SweepExecutionStage {
    data object Idle : SweepExecutionStage

    data class Preparing(
        val event: WallpaperSweepEvent,
        val interruptedSnapshot: ImageBitmap? = null,
    ) : SweepExecutionStage

    class Running(
        val eventId: Long,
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

        fun release() {
            oldTextures.release()
            newTextures.release()
        }
    }
}
