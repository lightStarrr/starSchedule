package com.star.schedule.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.isUnspecified
import androidx.compose.ui.unit.sp
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

private class RollGlyph(
    val id: Long,
    val text: String,
    initialOffset: Float = 0f,
    initialAlpha: Float = 1f,
    initialBlur: Float = 0f,
) {
    val offset = Animatable(initialOffset)
    val alpha = Animatable(initialAlpha)
    val blur = Animatable(initialBlur)
    val shiftX = Animatable(0f)
    val shiftY = Animatable(0f)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    var job: Job? = null
    var shiftJob: Job? = null
}

// 退场的字停留在旧布局的坐标上，并记住旧布局高度供垂直锚点换算，不再参与新排版。
private class GhostGlyph(
    val glyph: RollGlyph,
    val x: Float,
    val y: Float,
    val layoutHeightPx: Float,
)

private class RollState {
    var lastText: String? = null
    var inFallback by mutableStateOf(false)
    var nextId = 0L
    var currentLayoutHeightPx by mutableFloatStateOf(0f)
    var heightInitialized by mutableStateOf(false)
    var heightJob: Job? = null
}

@Composable
fun RollingText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    horizontalBias: Float = 0f,
    fallbackMaxLines: Int = 1,
    verticalAnchor: Alignment.Vertical = Alignment.CenterVertically,
    preserveSeparators: Boolean = true,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val anchorFactor = when (verticalAnchor) {
        Alignment.Top -> 0f
        Alignment.Bottom -> 1f
        else -> 0.5f
    }
    val rollStyle = style.copy(fontFeatureSettings = "tnum")
    val textAlign = when {
        horizontalBias < 0f -> TextAlign.Start
        horizontalBias > 0f -> TextAlign.End
        else -> TextAlign.Center
    }
    if (!animationsEnabled) {
        Text(
            text = text,
            style = rollStyle,
            color = color,
            maxLines = fallbackMaxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = modifier,
        )
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fontSize = if (style.fontSize.isUnspecified) 14.sp else style.fontSize
    val dyPx = with(density) { fontSize.toPx() * 0.5f }
    val maxBlurPx = with(density) { fontSize.toPx() * 0.5f }
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val scope = rememberCoroutineScope()
    val state = remember { RollState() }
    val animatedHeightPx = remember { Animatable(0f) }
    val current = remember { mutableStateListOf<RollGlyph>() }
    val ghosts = remember { mutableStateListOf<GhostGlyph>() }
    val measureStyle = rollStyle.copy(textAlign = textAlign)

    fun newGlyph(glyph: String, hiddenForEnter: Boolean = false) = RollGlyph(
        id = state.nextId++,
        text = glyph,
        initialOffset = if (hiddenForEnter) 1f else 0f,
        initialAlpha = if (hiddenForEnter) 0f else 1f,
        initialBlur = if (hiddenForEnter) 1f else 0f,
    )

    suspend fun RollGlyph.enter(delayMillis: Long) {
        offset.snapTo(1f)
        alpha.snapTo(0f)
        blur.snapTo(1f)
        delay(delayMillis)
        coroutineScope {
            launch { offset.animateTo(0f, spatial) }
            launch { alpha.animateTo(1f, effects) }
            launch { blur.animateTo(0f, effects) }
        }
    }

    suspend fun RollGlyph.exit(delayMillis: Long) {
        delay(delayMillis)
        coroutineScope {
            launch { offset.animateTo(-1f, spatial) }
            launch { alpha.animateTo(0f, effects) }
            launch { blur.animateTo(1f, effects) }
        }
    }

    suspend fun RollGlyph.shiftBy(dx: Float, dy: Float) {
        shiftX.snapTo(shiftX.value + dx)
        shiftY.snapTo(shiftY.value + dy)
        coroutineScope {
            launch { shiftX.animateTo(0f, spatial) }
            launch { shiftY.animateTo(0f, spatial) }
        }
    }

    fun launchExit(exiting: List<GhostGlyph>) {
        if (exiting.isEmpty()) return
        ghosts.addAll(exiting)
        val delays = rollStaggerDelays(exiting.size)
        val exitJobs = exiting.mapIndexed { i, ghost ->
            ghost.glyph.job?.cancel()
            scope.launch { ghost.glyph.exit(delays[i]) }
                .also { ghost.glyph.job = it }
        }
        scope.launch {
            exitJobs.joinAll()
            ghosts.removeAll(exiting)
            if (ghosts.isEmpty() && current.isEmpty()) {
                state.heightJob?.cancel()
                animatedHeightPx.snapTo(state.currentLayoutHeightPx)
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier.clearAndSetSemantics {
            if (text.isNotEmpty()) {
                this.text = AnnotatedString(text)
            }
        },
        contentAlignment = BiasAlignment(horizontalBias, 0f),
    ) {
        // 固定到可用宽度测量，逐字坐标才能直接当作渲染坐标；
        // 对齐交给排版本身，不再由宽度差反推偏移。
        fun measureLayout(value: String): TextLayoutResult = measurer.measure(
            text = AnnotatedString(value),
            style = measureStyle,
            overflow = TextOverflow.Clip,
            softWrap = true,
            maxLines = fallbackMaxLines,
            constraints = if (constraints.hasBoundedWidth) {
                Constraints.fixedWidth(constraints.maxWidth)
            } else {
                Constraints()
            },
        )

        fun TextLayoutResult.overflowed(): Boolean = didOverflowWidth || didOverflowHeight

        fun glyphBoxes(layout: TextLayoutResult, value: String): List<Rect> {
            val boxes = ArrayList<Rect>()
            var utf16 = 0
            for (cp in value.codePoints().toArray()) {
                boxes += layout.getBoundingBox(utf16)
                utf16 += Character.charCount(cp)
            }
            return boxes
        }

        val layout = measureLayout(text)
        val overflowed = layout.overflowed()
        val targetHeightPx = layout.size.height.toFloat()

        if (state.lastText == null) {
            state.lastText = text
            state.currentLayoutHeightPx = targetHeightPx
            if (overflowed) {
                state.inFallback = true
            } else {
                val boxes = glyphBoxes(layout, text)
                text.rollGlyphs().forEachIndexed { i, g ->
                    current.add(newGlyph(g).apply {
                        x = boxes[i].left
                        y = boxes[i].top
                    })
                }
            }
        }

        // key 带宽度：文本没变但宽度变化时也要把保留字平移到新排版位置。
        // 宽度变化时 oldList == current，plan 全部命中保留，只剩 shift 动画。
        LaunchedEffect(text, constraints.maxWidth) {
            val oldLayoutHeightPx = if (state.currentLayoutHeightPx > 0f) {
                state.currentLayoutHeightPx
            } else {
                targetHeightPx
            }
            val oldList = if (state.inFallback || state.lastText == null) {
                emptyList()
            } else {
                current.toList()
            }
            val newParts = if (overflowed) emptyList() else text.rollGlyphs()

            if (!state.heightInitialized) {
                animatedHeightPx.snapTo(targetHeightPx)
                state.heightInitialized = true
            } else if (overflowed || oldList.isEmpty()) {
                state.heightJob?.cancel()
                animatedHeightPx.snapTo(targetHeightPx)
            } else if (newParts.isEmpty()) {
                // 退场到空文本期间保持旧高度，避免外层容器与引号提前塌缩；待 ghosts 全部退场后再归位。
                state.heightJob?.cancel()
            } else if (abs(animatedHeightPx.targetValue - targetHeightPx) > 0.5f) {
                state.heightJob?.cancel()
                state.heightJob = scope.launch {
                    animatedHeightPx.animateTo(targetHeightPx, spatial)
                }
            }

            if (overflowed) {
                ghosts.clear()
                current.clear()
                state.inFallback = true
                state.currentLayoutHeightPx = targetHeightPx
                state.lastText = text
                return@LaunchedEffect
            }
            val newBoxes = glyphBoxes(layout, text)
            // 字的 x/y 就是它在旧排版里的位置，不必再测量旧文本。
            val oldPos = oldList.map { it.x to it.y }
            val oldParts = oldList.map { it.text }
            val plan = planTextRoll(oldParts, newParts, preserveSeparators = preserveSeparators)
            val keptByNew = HashMap<Int, Int>()
            val keptOld = HashSet<Int>()
            plan.kept.forEach { (oldI, newI) ->
                keptByNew[newI] = oldI
                keptOld += oldI
            }
            launchExit(
                oldList.mapIndexedNotNull { i, glyph ->
                    if (i in keptOld) {
                        null
                    } else {
                        GhostGlyph(glyph, oldPos[i].first, oldPos[i].second, oldLayoutHeightPx)
                    }
                },
            )
            val entering = ArrayList<RollGlyph>()
            current.clear()
            newParts.forEachIndexed { newI, g ->
                val box = newBoxes[newI]
                val oldI = keptByNew[newI]
                val glyph = if (oldI != null) {
                    oldList[oldI]
                } else {
                    newGlyph(g, hiddenForEnter = true).also(entering::add)
                }
                glyph.x = box.left
                glyph.y = box.top
                current.add(glyph)
            }
            val delaysIn = rollStaggerDelays(entering.size)
            entering.forEachIndexed { i, glyph ->
                glyph.job = scope.launch { glyph.enter(delaysIn[i]) }
            }
            // 保留的字可能还在入场途中，平移单独起协程，不能打断入场动画。
            // 跨行与高度变化时按二维 + 垂直锚点差算位移，保证过渡期屏幕坐标连续无跳变。
            plan.kept.forEach { (oldI, newI) ->
                val glyph = oldList[oldI]
                glyph.shiftJob?.cancel()
                glyph.shiftJob = scope.launch {
                    val dy = rollVerticalShiftDelta(
                        oldY = oldPos[oldI].second,
                        oldHeightPx = oldLayoutHeightPx,
                        newY = newBoxes[newI].top,
                        newHeightPx = targetHeightPx,
                        anchorFactor = anchorFactor,
                    )
                    glyph.shiftBy(
                        oldPos[oldI].first - newBoxes[newI].left,
                        dy,
                    )
                }
            }
            state.inFallback = false
            state.currentLayoutHeightPx = targetHeightPx
            state.lastText = text
        }

        val containerHeightProvider: () -> Float = {
            if (state.heightInitialized) animatedHeightPx.value else targetHeightPx
        }
        val activeLayoutHeightProvider: () -> Float = {
            val h = state.currentLayoutHeightPx
            if (h > 0f) h else targetHeightPx
        }

        if (!state.inFallback) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, measureConstraints ->
                        val placeable = measurable.measure(measureConstraints.copy(minHeight = 0))
                        val measuredHeight = containerHeightProvider().roundToInt().coerceAtLeast(0)
                        val width = if (measureConstraints.hasBoundedWidth) {
                            measureConstraints.maxWidth
                        } else {
                            placeable.width
                        }
                        layout(width = width, height = measuredHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    },
            ) {
                ghosts.forEach { ghost ->
                    key(ghost.glyph.id) {
                        GlyphText(
                            glyph = ghost.glyph,
                            x = ghost.x,
                            y = ghost.y,
                            layoutHeightProvider = { ghost.layoutHeightPx },
                            containerHeightProvider = containerHeightProvider,
                            anchorFactor = anchorFactor,
                            style = rollStyle,
                            color = color,
                            dyPx = dyPx,
                            maxBlurPx = maxBlurPx,
                        )
                    }
                }
                current.forEach { glyph ->
                    key(glyph.id) {
                        GlyphText(
                            glyph = glyph,
                            x = glyph.x,
                            y = glyph.y,
                            layoutHeightProvider = activeLayoutHeightProvider,
                            containerHeightProvider = containerHeightProvider,
                            anchorFactor = anchorFactor,
                            style = rollStyle,
                            color = color,
                            dyPx = dyPx,
                            maxBlurPx = maxBlurPx,
                        )
                    }
                }
            }
        } else {
            Text(
                text = text,
                style = rollStyle,
                color = color,
                maxLines = fallbackMaxLines,
                overflow = TextOverflow.Ellipsis,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GlyphText(
    glyph: RollGlyph,
    x: Float,
    y: Float,
    layoutHeightProvider: () -> Float,
    containerHeightProvider: () -> Float,
    anchorFactor: Float,
    style: TextStyle,
    color: Color,
    dyPx: Float,
    maxBlurPx: Float,
) {
    Text(
        text = glyph.text,
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val anchorOffsetY = rollVerticalAnchorOffset(
                currentContainerHeightPx = containerHeightProvider(),
                layoutHeightPx = layoutHeightProvider(),
                anchorFactor = anchorFactor,
            )
            translationX = x + glyph.shiftX.value
            translationY = y + anchorOffsetY + glyph.shiftY.value + glyph.offset.value * dyPx
            alpha = glyph.alpha.value
            val blur = glyph.blur.value.coerceIn(0f, 1f)
            renderEffect = if (blur > 0.01f) {
                BlurEffect(blur * maxBlurPx, blur * maxBlurPx, TileMode.Decal)
            } else {
                null
            }
        },
    )
}
