package com.star.schedule.feature.importing.ai.presentation.components

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox

private data class DocumentPalette(
    val accent: Color,
    val badgeBg: Color,
    val badgeText: Color,
    val lineSoft: Color,
)

/**
 * 带右上折角阴影的竖版迷你文档小纸片。
 *
 * 使用 `drawWithCache` 缓存折角 `Path` 与轻量柔影绘制，避免在自定义形状上使用硬件 3D 阴影，
 * 在保持旋转漂浮效果的同时消除逐帧轮廓重建与路径分配开销。
 */
@Composable
fun MiniDocumentSheet(
    kind: AiDocumentKind,
    badge: String,
    title: String,
    elevated: Boolean,
    modifier: Modifier = Modifier,
    visualInspectActive: Boolean = false,
    cropBox: AiNormalizedCropBox? = null,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val darkTheme = isSystemInDarkTheme()
    val palette = documentPalette(kind = kind, darkTheme = darkTheme)
    val inspectRevealState = animateFloatAsState(
        targetValue = if (visualInspectActive) 1f else 0f,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.80f, stiffness = 340f)
        } else {
            snap()
        },
        label = "mini_document_visual_inspect",
    )
    val targetAspect = if (cropBox != null && cropBox.height > 0.01f) {
        (cropBox.width * 0.75f / cropBox.height).coerceIn(0.55f, 1.85f)
    } else {
        1.15f
    }
    val reticleAspectState = animateFloatAsState(
        targetValue = targetAspect,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.78f, stiffness = 310f)
        } else {
            snap()
        },
        label = "mini_document_reticle_aspect",
    )

    val paperColor = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val foldColor = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(
        alpha = if (darkTheme) 0.55f else 0.7f,
    )
    val shadowColor = Color.Black.copy(
        alpha = when {
            darkTheme && elevated -> 0.38f
            darkTheme -> 0.26f
            elevated -> 0.16f
            else -> 0.10f
        },
    )

    Box(
        modifier = modifier.drawWithCache {
            val cornerPx = 10.dp.toPx().coerceAtMost(size.minDimension / 3f)
            val foldPx = FOLD_SIZE.toPx().coerceAtMost(size.minDimension / 2.2f)
            val paperPath = buildDogEarPaperPath(
                w = size.width,
                h = size.height,
                r = cornerPx,
                f = foldPx,
            )
            val nativePaperPath = paperPath.asAndroidPath()
            val foldPath = buildFoldTrianglePath(w = size.width, f = foldPx)
            val borderStroke = Stroke(width = 1.dp.toPx())
            val creaseStroke = 1.dp.toPx()
            val shadowOffsetY = (if (elevated) 3.5.dp else 2.dp).toPx()
            val shadowBlurPx = (if (elevated) 7.dp else 4.dp).toPx()
            val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.FILL
                color = shadowColor.toArgb()
                maskFilter = BlurMaskFilter(shadowBlurPx, BlurMaskFilter.Blur.NORMAL)
            }

            onDrawBehind {
                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas
                    nativeCanvas.save()
                    nativeCanvas.translate(0f, shadowOffsetY)
                    nativeCanvas.drawPath(nativePaperPath, shadowPaint)
                    nativeCanvas.restore()
                }
                drawPath(path = paperPath, color = paperColor)
                drawDocumentGraphic(
                    kind = kind,
                    accent = palette.accent,
                    lineSoft = palette.lineSoft,
                    foldPx = foldPx,
                )
                drawPath(path = paperPath, color = borderColor, style = borderStroke)
                drawPath(path = foldPath, color = foldColor)
                drawLine(
                    color = borderColor,
                    start = Offset(size.width - foldPx, foldPx),
                    end = Offset(size.width, foldPx),
                    strokeWidth = creaseStroke,
                )
                drawLine(
                    color = borderColor,
                    start = Offset(size.width - foldPx, 0f),
                    end = Offset(size.width - foldPx, foldPx),
                    strokeWidth = creaseStroke,
                )
                val inspectReveal = inspectRevealState.value
                if (inspectReveal > 0.01f) {
                    val areaLeft = 8.dp.toPx()
                    val areaRight = (size.width - 8.dp.toPx()).coerceAtLeast(areaLeft + 8f)
                    val areaTop = (foldPx + 3.dp.toPx()).coerceAtMost(size.height * 0.30f)
                    val areaBottom = (size.height * 0.60f).coerceAtLeast(areaTop + 8f)
                    val maxW = areaRight - areaLeft
                    val maxH = areaBottom - areaTop
                    val aspect = reticleAspectState.value
                    val boxW: Float
                    val boxH: Float
                    if (maxW / maxH > aspect) {
                        boxH = maxH
                        boxW = (maxH * aspect).coerceIn(maxW * 0.48f, maxW)
                    } else {
                        boxW = maxW
                        boxH = (maxW / aspect).coerceIn(maxH * 0.48f, maxH)
                    }
                    val left = (areaLeft + areaRight - boxW) / 2f
                    val right = left + boxW
                    val top = (areaTop + areaBottom - boxH) / 2f
                    val bottom = top + boxH
                    val arm = 4.5.dp.toPx().coerceAtMost(minOf(boxW, boxH) * 0.32f)
                    val reticleStroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                    val reticleColor = palette.accent.copy(alpha = inspectReveal.coerceIn(0f, 1f))
                    val reticlePath = Path().apply {
                        moveTo(left, top + arm)
                        lineTo(left, top)
                        lineTo(left + arm, top)
                        moveTo(right - arm, top)
                        lineTo(right, top)
                        lineTo(right, top + arm)
                        moveTo(right, bottom - arm)
                        lineTo(right, bottom)
                        lineTo(right - arm, bottom)
                        moveTo(left + arm, bottom)
                        lineTo(left, bottom)
                        lineTo(left, bottom - arm)
                    }
                    drawPath(path = reticlePath, color = reticleColor, style = reticleStroke)
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 5.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.Bottom,
            horizontalAlignment = Alignment.Start,
        ) {
            val badgeRadius = 4.dp
            val badgeBg = palette.badgeBg
            Box(
                modifier = Modifier
                    .drawBehind {
                        val r = badgeRadius.toPx()
                        drawRoundRect(
                            color = badgeBg,
                            cornerRadius = CornerRadius(r, r),
                        )
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = badge,
                    color = palette.badgeText,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }

            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                fontSize = 8.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun documentPalette(
    kind: AiDocumentKind,
    darkTheme: Boolean,
): DocumentPalette = when (kind) {
    AiDocumentKind.Word -> if (darkTheme) {
        DocumentPalette(
            accent = Color(0xFF60A5FA),
            badgeBg = Color(0xFF1E3A8A).copy(alpha = 0.85f),
            badgeText = Color(0xFFDBEAFE),
            lineSoft = Color(0xFF93C5FD).copy(alpha = 0.45f),
        )
    } else {
        DocumentPalette(
            accent = Color(0xFF2563EB),
            badgeBg = Color(0xFFDBEAFE),
            badgeText = Color(0xFF1D4ED8),
            lineSoft = Color(0xFF3B82F6).copy(alpha = 0.35f),
        )
    }

    AiDocumentKind.Excel -> if (darkTheme) {
        DocumentPalette(
            accent = Color(0xFF4ADE80),
            badgeBg = Color(0xFF14532D).copy(alpha = 0.85f),
            badgeText = Color(0xFFDCFCE7),
            lineSoft = Color(0xFF86EFAC).copy(alpha = 0.42f),
        )
    } else {
        DocumentPalette(
            accent = Color(0xFF16A34A),
            badgeBg = Color(0xFFDCFCE7),
            badgeText = Color(0xFF15803D),
            lineSoft = Color(0xFF22C55E).copy(alpha = 0.35f),
        )
    }

    AiDocumentKind.Csv -> if (darkTheme) {
        DocumentPalette(
            accent = Color(0xFF2DD4BF),
            badgeBg = Color(0xFF134E4A).copy(alpha = 0.85f),
            badgeText = Color(0xFFCCFBF1),
            lineSoft = Color(0xFF5EEAD4).copy(alpha = 0.42f),
        )
    } else {
        DocumentPalette(
            accent = Color(0xFF0D9488),
            badgeBg = Color(0xFFCCFBF1),
            badgeText = Color(0xFF0F766E),
            lineSoft = Color(0xFF14B8A6).copy(alpha = 0.35f),
        )
    }

    AiDocumentKind.Pdf -> if (darkTheme) {
        DocumentPalette(
            accent = Color(0xFFF87171),
            badgeBg = Color(0xFF7F1D1D).copy(alpha = 0.85f),
            badgeText = Color(0xFFFEE2E2),
            lineSoft = Color(0xFFFCA5A5).copy(alpha = 0.42f),
        )
    } else {
        DocumentPalette(
            accent = Color(0xFFDC2626),
            badgeBg = Color(0xFFFEE2E2),
            badgeText = Color(0xFFB91C1C),
            lineSoft = Color(0xFFEF4444).copy(alpha = 0.35f),
        )
    }

    AiDocumentKind.Text -> DocumentPalette(
        accent = MaterialTheme.colorScheme.secondary,
        badgeBg = MaterialTheme.colorScheme.secondaryContainer,
        badgeText = MaterialTheme.colorScheme.onSecondaryContainer,
        lineSoft = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    )

    AiDocumentKind.Markdown -> if (darkTheme) {
        DocumentPalette(
            accent = Color(0xFFA5B4FC),
            badgeBg = Color(0xFF312E81).copy(alpha = 0.85f),
            badgeText = Color(0xFFE0E7FF),
            lineSoft = Color(0xFFA5B4FC).copy(alpha = 0.45f),
        )
    } else {
        DocumentPalette(
            accent = Color(0xFF4F46E5),
            badgeBg = Color(0xFFE0E7FF),
            badgeText = Color(0xFF4338CA),
            lineSoft = Color(0xFF6366F1).copy(alpha = 0.35f),
        )
    }
}

private fun buildDogEarPaperPath(
    w: Float,
    h: Float,
    r: Float,
    f: Float,
): Path = Path().apply {
    moveTo(r, 0f)
    lineTo(w - f, 0f)
    lineTo(w, f)
    lineTo(w, h - r)
    quadraticTo(w, h, w - r, h)
    lineTo(r, h)
    quadraticTo(0f, h, 0f, h - r)
    lineTo(0f, r)
    quadraticTo(0f, 0f, r, 0f)
    close()
}

private fun buildFoldTrianglePath(
    w: Float,
    f: Float,
): Path = Path().apply {
    moveTo(w - f, 0f)
    lineTo(w - f, f)
    lineTo(w, f)
    close()
}

private fun DrawScope.drawDocumentGraphic(
    kind: AiDocumentKind,
    accent: Color,
    lineSoft: Color,
    foldPx: Float,
) {
    val left = 7.dp.toPx()
    val right = size.width - 7.dp.toPx()
    val maxWidth = (right - left).coerceAtLeast(12f)
    val top = foldPx + 4.dp.toPx()
    val stroke = 2.dp.toPx()
    val barCapHalf = stroke / 2f
    val barStart = left + barCapHalf
    val barMaxWidth = (maxWidth - stroke).coerceAtLeast(8f)
    val gap = 4.2.dp.toPx()

    when (kind) {
        AiDocumentKind.Word -> {
            val y0 = top + 1.5.dp.toPx()
            drawBar(barStart, y0, barMaxWidth * 0.72f, stroke, accent)
            drawBar(barStart, y0 + gap, barMaxWidth * 0.96f, stroke, lineSoft)
            drawBar(barStart, y0 + gap * 2f, barMaxWidth * 0.80f, stroke, lineSoft)
        }

        AiDocumentKind.Excel -> {
            val rowH = 4.dp.toPx()
            val startY = top
            drawRoundRect(
                color = accent.copy(alpha = 0.25f),
                topLeft = Offset(left, startY),
                size = Size(maxWidth, rowH),
                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            )
            val cellBorder = 1.dp.toPx()
            for (row in 0..3) {
                val y = startY + row * rowH
                drawLine(accent.copy(alpha = 0.6f), Offset(left, y), Offset(left + maxWidth, y), cellBorder)
            }
            for (col in 0..2) {
                val x = left + col * (maxWidth / 2f)
                drawLine(accent.copy(alpha = 0.6f), Offset(x, startY), Offset(x, startY + rowH * 3f), cellBorder)
            }
        }

        AiDocumentKind.Csv -> {
            val segGap = 2.5.dp.toPx()
            val usableWidth = (maxWidth - segGap * 2f - stroke * 3f).coerceAtLeast(6f)
            val seg1 = usableWidth * 0.36f
            val seg2 = usableWidth * 0.38f
            val seg3 = usableWidth * 0.26f
            val x1 = barStart
            val x2 = x1 + seg1 + stroke + segGap
            val x3 = x2 + seg2 + stroke + segGap
            val y0 = top + 1.5.dp.toPx()
            for (row in 0..2) {
                val y = y0 + row * gap
                val rowColor = if (row == 0) accent else lineSoft
                drawBar(x1, y, seg1, stroke, rowColor)
                drawBar(x2, y, seg2, stroke, rowColor)
                drawBar(x3, y, seg3, stroke, accent.copy(alpha = 0.7f))
            }
        }

        AiDocumentKind.Pdf -> {
            drawRoundRect(
                color = accent.copy(alpha = 0.88f),
                topLeft = Offset(left, top),
                size = Size(maxWidth * 0.56f, 3.5.dp.toPx()),
                cornerRadius = CornerRadius(1.75.dp.toPx(), 1.75.dp.toPx()),
            )
            drawBar(barStart, top + 6.5.dp.toPx(), barMaxWidth * 0.94f, stroke, lineSoft)
            drawBar(barStart, top + 10.5.dp.toPx(), barMaxWidth * 0.72f, stroke, lineSoft)
        }

        AiDocumentKind.Text -> {
            val y0 = top + 1.5.dp.toPx()
            drawBar(barStart, y0, barMaxWidth * 0.86f, stroke, accent.copy(alpha = 0.85f))
            drawBar(barStart, y0 + gap, barMaxWidth * 0.96f, stroke, lineSoft)
            drawBar(barStart, y0 + gap * 2f, barMaxWidth * 0.68f, stroke, lineSoft)
        }

        AiDocumentKind.Markdown -> {
            val hashW = 5.5.dp.toPx()
            val hashStroke = 1.4.dp.toPx()
            drawLine(accent, Offset(left + 1.5.dp.toPx(), top), Offset(left + 0.5.dp.toPx(), top + hashW), hashStroke, StrokeCap.Round)
            drawLine(accent, Offset(left + 4.dp.toPx(), top), Offset(left + 3.dp.toPx(), top + hashW), hashStroke, StrokeCap.Round)
            drawLine(accent, Offset(left, top + 1.8.dp.toPx()), Offset(left + hashW, top + 1.8.dp.toPx()), hashStroke, StrokeCap.Round)
            drawLine(accent, Offset(left, top + 3.8.dp.toPx()), Offset(left + hashW, top + 3.8.dp.toPx()), hashStroke, StrokeCap.Round)

            val rightBarStart = left + hashW + 3.dp.toPx() + barCapHalf
            val rightBarWidth = (right - rightBarStart - barCapHalf).coerceAtLeast(6f)
            drawBar(rightBarStart, top + 2.8.dp.toPx(), rightBarWidth, stroke, accent.copy(alpha = 0.8f))
            drawBar(barStart, top + 8.dp.toPx(), barMaxWidth * 0.90f, stroke, lineSoft)
            drawBar(barStart, top + 12.2.dp.toPx(), barMaxWidth * 0.68f, stroke, lineSoft)
        }
    }
}

private fun DrawScope.drawBar(
    x: Float,
    y: Float,
    width: Float,
    strokeWidth: Float,
    color: Color,
) {
    drawLine(
        color = color,
        start = Offset(x, y),
        end = Offset(x + width, y),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round,
    )
}

private val FOLD_SIZE = 12.dp
