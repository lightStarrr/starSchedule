package com.star.schedule.feature.importing.ai.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import com.star.schedule.core.designsystem.component.RollingText
import com.star.schedule.core.designsystem.component.rollGlyphs
import com.star.schedule.core.designsystem.component.rollStaggerDelays
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 环绕态下位于角色下方的纯文字轻语流：
 * 无卡片背景与边框，直接在极光背景上展示纯文本；
 * 文本轮廓左上角与右上角贴合与字同尺寸的矢量双引号 `“` / `”`，
 * 并与更新页共享 [RollingText] 的逐字模糊滚动入场、切换与退场动效。
 */
@Composable
fun OrbitingPromptQuote(
    text: String,
    visible: Boolean,
    modifier: Modifier = Modifier,
    showQuotes: Boolean = true,
    maxLines: Int = MAX_TEXT_LINES,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val darkTheme = isSystemInDarkTheme()
    val baseStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
    val rollMeasureStyle = remember(baseStyle) {
        baseStyle.copy(
            fontFeatureSettings = "tnum",
            textAlign = TextAlign.Center,
        )
    }
    val fontSize = if (baseStyle.fontSize.isUnspecified) 16.sp else baseStyle.fontSize
    val density = LocalDensity.current
    val fontSizeDp = with(density) { fontSize.toDp() }
    val fontSizePx = with(density) { fontSize.toPx() }

    // 引号高度按字号等比推导（与文字实际字形高度接近），使引号自然“长”在文字轮廓两侧。
    val quoteHeightDp = fontSizeDp * QUOTE_HEIGHT_TO_FONT_RATIO
    val quoteWidthDp = quoteHeightDp * QUOTE_WIDTH_TO_HEIGHT_RATIO
    val quoteHeightPx = with(density) { quoteHeightDp.toPx() }
    val quoteWidthPx = with(density) { quoteWidthDp.toPx() }
    val quoteGapDp = QUOTE_TO_TEXT_GAP
    val quoteGapPx = with(density) { quoteGapDp.toPx() }
    val blurBleedDp = fontSizeDp * BLUR_BLEED_TO_FONT_RATIO
    val blurBleedPx = with(density) { blurBleedDp.toPx() }
    val topReserveDp = quoteHeightDp * TOP_RESERVE_TO_QUOTE_RATIO
    val topReservePx = with(density) { topReserveDp.toPx() }
    val sideReserveDp = quoteWidthDp + quoteGapDp + blurBleedDp

    val dyPx = fontSizePx * 0.5f
    val maxBlurPx = fontSizePx * 0.5f
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

    val normalized = remember(text) { normalizeDisplayText(text) }
    val measurer = rememberTextMeasurer()

    val initialQuotesVisible = visible && showQuotes && !animationsEnabled && normalized.isNotEmpty()
    val openOffset = remember { Animatable(if (initialQuotesVisible) 0f else 1f) }
    val openAlpha = remember { Animatable(if (initialQuotesVisible) 1f else 0f) }
    val openBlur = remember { Animatable(if (initialQuotesVisible) 0f else 1f) }

    val closeOffset = remember { Animatable(if (initialQuotesVisible) 0f else 1f) }
    val closeAlpha = remember { Animatable(if (initialQuotesVisible) 1f else 0f) }
    val closeBlur = remember { Animatable(if (initialQuotesVisible) 0f else 1f) }

    val quoteLeftAnim = remember { Animatable(0f) }
    val quoteRightAnim = remember { Animatable(0f) }
    var hasQuoteBounds by remember { mutableStateOf(false) }
    var quoteInkTopPx by remember { mutableFloatStateOf(0f) }

    var displayedText by remember {
        mutableStateOf(if (visible && !animationsEnabled) normalized else "")
    }

    val textColor = MaterialTheme.colorScheme.onSurface.copy(
        alpha = if (darkTheme) 0.92f else 0.88f,
    )
    val quoteColor = MaterialTheme.colorScheme.primary.copy(
        alpha = if (darkTheme) 0.84f else 0.74f,
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val sideReservePxInt = with(density) { sideReserveDp.roundToPx().coerceAtLeast(0) }
        val availableWidthPx = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            with(density) { DEFAULT_MAX_CONTAINER_WIDTH.roundToPx() }
        }
        val minTextAreaPx = with(density) { MIN_TEXT_AREA_WIDTH.roundToPx() }
        val maxTextAreaPx = with(density) { MAX_TEXT_AREA_WIDTH.roundToPx() }
        val textAreaWidthPx = (availableWidthPx - sideReservePxInt * 2)
            .coerceAtLeast(minTextAreaPx)
            .coerceAtMost(maxTextAreaPx)
            .coerceAtLeast(1)
        val totalWidthPx = textAreaWidthPx + sideReservePxInt * 2
        val textAreaWidthDp = with(density) { textAreaWidthPx.toDp() }
        val totalWidthDp = with(density) { totalWidthPx.toDp() }
        val sideReservePx = sideReservePxInt.toFloat()

        val resolvedMaxLines = maxLines.coerceAtLeast(1)
        val fittedText = remember(normalized, textAreaWidthPx, resolvedMaxLines, rollMeasureStyle) {
            fitTextWithinMaxLines(
                text = normalized,
                maxLines = resolvedMaxLines,
                maxWidthPx = textAreaWidthPx,
                measureLayout = { candidate ->
                    measurer.measure(
                        text = AnnotatedString(candidate),
                        style = rollMeasureStyle,
                        overflow = TextOverflow.Clip,
                        softWrap = true,
                        maxLines = resolvedMaxLines,
                        constraints = Constraints.fixedWidth(textAreaWidthPx),
                    )
                },
            )
        }

        val activeBounds = remember(fittedText, textAreaWidthPx, resolvedMaxLines, rollMeasureStyle, fontSizePx) {
            if (fittedText.isEmpty()) {
                null
            } else {
                val layout = measurer.measure(
                    text = AnnotatedString(fittedText),
                    style = rollMeasureStyle,
                    overflow = TextOverflow.Clip,
                    softWrap = true,
                    maxLines = resolvedMaxLines,
                    constraints = Constraints.fixedWidth(textAreaWidthPx),
                )
                extractTextOutlineBounds(layout = layout, fontSizePx = fontSizePx)
            }
        }

        LaunchedEffect(visible, fittedText, activeBounds, showQuotes, animationsEnabled) {
            if (!animationsEnabled) {
                if (visible && fittedText.isNotEmpty() && activeBounds != null) {
                    displayedText = fittedText
                    if (showQuotes) {
                        quoteInkTopPx = activeBounds.inkTopPx
                        quoteLeftAnim.snapTo(activeBounds.minLeftPx)
                        quoteRightAnim.snapTo(activeBounds.maxRightPx)
                        hasQuoteBounds = true
                        openOffset.snapTo(0f)
                        openAlpha.snapTo(1f)
                        openBlur.snapTo(0f)
                        closeOffset.snapTo(0f)
                        closeAlpha.snapTo(1f)
                        closeBlur.snapTo(0f)
                    } else {
                        openOffset.snapTo(1f)
                        openAlpha.snapTo(0f)
                        openBlur.snapTo(1f)
                        closeOffset.snapTo(1f)
                        closeAlpha.snapTo(0f)
                        closeBlur.snapTo(1f)
                    }
                } else {
                    displayedText = ""
                    openOffset.snapTo(1f)
                    openAlpha.snapTo(0f)
                    openBlur.snapTo(1f)
                    closeOffset.snapTo(1f)
                    closeAlpha.snapTo(0f)
                    closeBlur.snapTo(1f)
                }
                return@LaunchedEffect
            }

            if (visible && fittedText.isNotEmpty() && activeBounds != null) {
                val wasHidden = displayedText.isEmpty()
                val quotesWereHidden = openAlpha.value <= 0.01f && closeAlpha.value <= 0.01f
                if (wasHidden) {
                    if (showQuotes) {
                        openOffset.snapTo(1f)
                        openAlpha.snapTo(0f)
                        openBlur.snapTo(1f)
                        closeOffset.snapTo(1f)
                        closeAlpha.snapTo(0f)
                        closeBlur.snapTo(1f)
                    }
                    delay(ENTER_DELAY_MS)
                }

                displayedText = fittedText

                if (showQuotes) {
                    val isQuoteEnter = wasHidden || quotesWereHidden || !hasQuoteBounds
                    quoteInkTopPx = activeBounds.inkTopPx
                    if (isQuoteEnter) {
                        quoteLeftAnim.snapTo(activeBounds.minLeftPx)
                        quoteRightAnim.snapTo(activeBounds.maxRightPx)
                        hasQuoteBounds = true
                        openOffset.snapTo(1f)
                        openAlpha.snapTo(0f)
                        openBlur.snapTo(1f)
                        closeOffset.snapTo(1f)
                        closeAlpha.snapTo(0f)
                        closeBlur.snapTo(1f)
                    }

                    val closeDelay = if (isQuoteEnter) {
                        rollStaggerDelays(fittedText.rollGlyphs().size).lastOrNull() ?: 0L
                    } else {
                        0L
                    }

                    coroutineScope {
                        if (!isQuoteEnter) {
                            launch { quoteLeftAnim.animateTo(activeBounds.minLeftPx, spatial) }
                            launch { quoteRightAnim.animateTo(activeBounds.maxRightPx, spatial) }
                        }
                        if (isQuoteEnter || openAlpha.value < 0.99f) {
                            launch {
                                animateQuoteEnter(
                                    offset = openOffset,
                                    alpha = openAlpha,
                                    blur = openBlur,
                                    spatial = spatial,
                                    effects = effects,
                                )
                            }
                        }
                        if (isQuoteEnter || closeAlpha.value < 0.99f) {
                            launch {
                                if (isQuoteEnter) delay(closeDelay)
                                animateQuoteEnter(
                                    offset = closeOffset,
                                    alpha = closeAlpha,
                                    blur = closeBlur,
                                    spatial = spatial,
                                    effects = effects,
                                )
                            }
                        }
                    }
                } else if (openAlpha.value > 0.01f || closeAlpha.value > 0.01f) {
                    coroutineScope {
                        launch {
                            animateQuoteExit(
                                offset = openOffset,
                                alpha = openAlpha,
                                blur = openBlur,
                                spatial = spatial,
                                effects = effects,
                            )
                        }
                        launch {
                            animateQuoteExit(
                                offset = closeOffset,
                                alpha = closeAlpha,
                                blur = closeBlur,
                                spatial = spatial,
                                effects = effects,
                            )
                        }
                    }
                }
            } else if (displayedText.isNotEmpty() || openAlpha.value > 0.01f || closeAlpha.value > 0.01f) {
                displayedText = ""
                coroutineScope {
                    launch {
                        animateQuoteExit(
                            offset = openOffset,
                            alpha = openAlpha,
                            blur = openBlur,
                            spatial = spatial,
                            effects = effects,
                        )
                    }
                    launch {
                        animateQuoteExit(
                            offset = closeOffset,
                            alpha = closeAlpha,
                            blur = closeBlur,
                            spatial = spatial,
                            effects = effects,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .width(totalWidthDp)
                .padding(top = topReserveDp),
            contentAlignment = Alignment.TopStart,
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(textAreaWidthDp),
                contentAlignment = Alignment.TopCenter,
            ) {
                RollingText(
                    text = displayedText,
                    style = baseStyle,
                    color = textColor,
                    horizontalBias = 0f,
                    fallbackMaxLines = resolvedMaxLines,
                    verticalAnchor = Alignment.Bottom,
                    preserveSeparators = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (hasQuoteBounds) {
                val quoteAnchorY = quoteInkTopPx - quoteHeightPx * QUOTE_VERTICAL_LIFT_RATIO - blurBleedPx
                val openX = sideReservePx + quoteLeftAnim.value - quoteWidthPx - quoteGapPx - blurBleedPx
                val closeX = sideReservePx + quoteRightAnim.value + quoteGapPx - blurBleedPx

                AnimatedCornerQuote(
                    isClosing = false,
                    xPx = openX,
                    yPx = quoteAnchorY,
                    offsetFraction = openOffset.value,
                    alphaValue = openAlpha.value,
                    blurFraction = openBlur.value,
                    dyPx = dyPx,
                    maxBlurPx = maxBlurPx,
                    animationsEnabled = animationsEnabled,
                    color = quoteColor,
                    blurBleed = blurBleedDp,
                    quoteWidth = quoteWidthDp,
                    quoteHeight = quoteHeightDp,
                )

                AnimatedCornerQuote(
                    isClosing = true,
                    xPx = closeX,
                    yPx = quoteAnchorY,
                    offsetFraction = closeOffset.value,
                    alphaValue = closeAlpha.value,
                    blurFraction = closeBlur.value,
                    dyPx = dyPx,
                    maxBlurPx = maxBlurPx,
                    animationsEnabled = animationsEnabled,
                    color = quoteColor,
                    blurBleed = blurBleedDp,
                    quoteWidth = quoteWidthDp,
                    quoteHeight = quoteHeightDp,
                )
            }
        }
    }
}

private suspend fun animateQuoteEnter(
    offset: Animatable<Float, AnimationVector1D>,
    alpha: Animatable<Float, AnimationVector1D>,
    blur: Animatable<Float, AnimationVector1D>,
    spatial: AnimationSpec<Float>,
    effects: AnimationSpec<Float>,
) = coroutineScope {
    launch { offset.animateTo(0f, spatial) }
    launch { alpha.animateTo(1f, effects) }
    launch { blur.animateTo(0f, effects) }
}

private suspend fun animateQuoteExit(
    offset: Animatable<Float, AnimationVector1D>,
    alpha: Animatable<Float, AnimationVector1D>,
    blur: Animatable<Float, AnimationVector1D>,
    spatial: AnimationSpec<Float>,
    effects: AnimationSpec<Float>,
) = coroutineScope {
    launch { offset.animateTo(-1f, spatial) }
    launch { alpha.animateTo(0f, effects) }
    launch { blur.animateTo(1f, effects) }
}

private data class TextOutlineBounds(
    val minLeftPx: Float,
    val maxRightPx: Float,
    val inkTopPx: Float,
)

private fun extractTextOutlineBounds(
    layout: TextLayoutResult,
    fontSizePx: Float,
): TextOutlineBounds {
    val lineCount = layout.lineCount.coerceAtLeast(1)
    var minLeft = Float.POSITIVE_INFINITY
    var maxRight = 0f
    for (line in 0 until lineCount) {
        val left = layout.getLineLeft(line)
        val right = layout.getLineRight(line)
        if (left < minLeft) minLeft = left
        if (right > maxRight) maxRight = right
    }
    if (!minLeft.isFinite()) minLeft = 0f
    if (maxRight < minLeft) maxRight = minLeft
    val firstLineHeight = (layout.getLineBottom(0) - layout.getLineTop(0)).coerceAtLeast(fontSizePx)
    val inkTopPx = ((firstLineHeight - fontSizePx) / 2f).coerceAtLeast(0f)
    return TextOutlineBounds(
        minLeftPx = minLeft,
        maxRightPx = maxRight,
        inkTopPx = inkTopPx,
    )
}

internal fun fitTextWithinMaxLines(
    text: String,
    maxLines: Int,
    maxWidthPx: Int,
    measureLayout: (String) -> TextLayoutResult,
): String {
    if (text.isEmpty() || maxLines <= 0 || maxWidthPx <= 0) return ""
    val fullLayout = measureLayout(text)
    if (!fullLayout.didOverflowWidth && !fullLayout.didOverflowHeight && fullLayout.lineCount <= maxLines) {
        return text
    }
    val codePoints = text.codePoints().toArray()
    var low = 1
    var high = codePoints.size
    var best = "…"
    while (low <= high) {
        val mid = (low + high) ushr 1
        val prefix = String(codePoints, 0, mid).trimEnd()
        val candidate = if (prefix.isEmpty()) "…" else "$prefix…"
        val layout = measureLayout(candidate)
        val fits = !layout.didOverflowWidth && !layout.didOverflowHeight && layout.lineCount <= maxLines
        if (fits) {
            best = candidate
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

@Composable
private fun AnimatedCornerQuote(
    isClosing: Boolean,
    xPx: Float,
    yPx: Float,
    offsetFraction: Float,
    alphaValue: Float,
    blurFraction: Float,
    dyPx: Float,
    maxBlurPx: Float,
    animationsEnabled: Boolean,
    color: Color,
    blurBleed: Dp,
    quoteWidth: Dp,
    quoteHeight: Dp,
) {
    if (alphaValue <= 0.005f) return
    CornerDoubleQuoteMark(
        isClosing = isClosing,
        color = color,
        blurBleed = blurBleed,
        quoteWidth = quoteWidth,
        quoteHeight = quoteHeight,
        modifier = Modifier
            .offset { IntOffset(x = xPx.roundToInt(), y = yPx.roundToInt()) }
            .graphicsLayer {
                translationY = offsetFraction * dyPx
                alpha = alphaValue.coerceIn(0f, 1f)
                val blur = blurFraction.coerceIn(0f, 1f)
                renderEffect = if (animationsEnabled && blur > 0.01f) {
                    BlurEffect(blur * maxBlurPx, blur * maxBlurPx, TileMode.Decal)
                } else {
                    null
                }
            },
    )
}

@Composable
private fun CornerDoubleQuoteMark(
    isClosing: Boolean,
    color: Color,
    blurBleed: Dp,
    quoteWidth: Dp,
    quoteHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val openQuotePath = remember { buildDoubleOpenQuotePath() }
    Box(
        modifier = modifier
            .size(
                width = quoteWidth + blurBleed * 2,
                height = quoteHeight + blurBleed * 2,
            )
            .padding(blurBleed),
    ) {
        Canvas(modifier = Modifier.size(width = quoteWidth, height = quoteHeight)) {
            val sx = size.width / QUOTE_VIEWPORT_W
            val sy = size.height / QUOTE_VIEWPORT_H
            withTransform({
                if (isClosing) {
                    rotate(degrees = 180f, pivot = Offset(size.width / 2f, size.height / 2f))
                }
                scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero)
            }) {
                drawPath(path = openQuotePath, color = color)
            }
        }
    }
}

private fun buildDoubleOpenQuotePath(): Path = Path().apply {
    addOpenComma(offsetX = 0f)
    addOpenComma(offsetX = 9.5f)
}

private fun Path.addOpenComma(offsetX: Float) {
    // 18x12 视口内的单个“6”形弯勾引号（圆头在下、弧尾朝右上收尖）。
    moveTo(offsetX + 5.8f, 0.8f)
    cubicTo(
        offsetX + 2.2f, 2.5f,
        offsetX + 0.6f, 5.4f,
        offsetX + 0.6f, 8.2f,
    )
    cubicTo(
        offsetX + 0.6f, 10.3f,
        offsetX + 2.1f, 11.6f,
        offsetX + 4.1f, 11.6f,
    )
    cubicTo(
        offsetX + 6.0f, 11.6f,
        offsetX + 7.4f, 10.2f,
        offsetX + 7.4f, 8.3f,
    )
    cubicTo(
        offsetX + 7.4f, 6.6f,
        offsetX + 6.2f, 5.5f,
        offsetX + 4.5f, 5.5f,
    )
    cubicTo(
        offsetX + 4.0f, 5.5f,
        offsetX + 3.6f, 5.6f,
        offsetX + 3.3f, 5.8f,
    )
    cubicTo(
        offsetX + 3.7f, 4.1f,
        offsetX + 5.0f, 2.7f,
        offsetX + 6.8f, 1.8f,
    )
    close()
}

private fun normalizeDisplayText(raw: String): String =
    raw.trim()
        .replace(Regex("""\s*\n+\s*"""), " · ")
        .replace(Regex("""[ \t]{2,}"""), " ")

private const val ENTER_DELAY_MS = 120L
private const val MAX_TEXT_LINES = 3

private const val QUOTE_HEIGHT_TO_FONT_RATIO = 0.42f
private const val QUOTE_WIDTH_TO_HEIGHT_RATIO = 1.42f
private const val BLUR_BLEED_TO_FONT_RATIO = 0.55f
private const val TOP_RESERVE_TO_QUOTE_RATIO = 0.4f
private const val QUOTE_VERTICAL_LIFT_RATIO = 0.25f

private val QUOTE_TO_TEXT_GAP = 3.dp
private val MIN_TEXT_AREA_WIDTH = 80.dp
private val MAX_TEXT_AREA_WIDTH = 264.dp
private val DEFAULT_MAX_CONTAINER_WIDTH = 328.dp

private const val QUOTE_VIEWPORT_W = 18f
private const val QUOTE_VIEWPORT_H = 12f
