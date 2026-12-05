package com.star.schedule.core.designsystem.optical

import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 纯 Kotlin 的 `ImageVector` 光学几何分析器。
 *
 * 直接解析 `VectorGroup` / `VectorPath` 的 `PathNode` 轮廓，不依赖 Android `Canvas` 或 `Bitmap`，
 * 可在 JVM 单元测试中直接运行：
 * 1. 将直线、二次/三次贝塞尔曲线与椭圆弧细分为折线段，精确提取墨迹紧致外接框 `inkBounds`；
 * 2. 通过 32 条水平扫描线（同时支持 `NonZero` 与 `EvenOdd` 填充规则，自动扣除镂空孔洞）积分求取填充面积质心；
 * 3. 按感知权重融合外接框中心与面积质心，并对偏移幅度做 `±8%` 安全限幅，产出稳定的 [IconOpticalMetrics]。
 */
object IconOpticalAnalyzer {

    private val cache = ConcurrentHashMap<ImageVector, IconOpticalMetrics>()

    fun analyze(imageVector: ImageVector): IconOpticalMetrics =
        cache.getOrPut(imageVector) { computeMetrics(imageVector) }

    internal fun computeMetrics(imageVector: ImageVector): IconOpticalMetrics {
        val vpW = imageVector.viewportWidth
        val vpH = imageVector.viewportHeight
        if (vpW <= 0f || vpH <= 0f) {
            return IconOpticalMetrics(autoMirror = imageVector.autoMirror)
        }

        val shapes = ArrayList<FlattenedShape>()
        collectGroupShapes(
            group = imageVector.root,
            parentTransform = Affine2D.Identity,
            out = shapes,
        )
        if (shapes.isEmpty()) {
            return IconOpticalMetrics(autoMirror = imageVector.autoMirror)
        }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (shape in shapes) {
            val pad = shape.strokeHalfWidth
            val pts = shape.points
            var i = 0
            while (i < pts.size) {
                val x = pts[i]
                val y = pts[i + 1]
                if (x - pad < minX) minX = x - pad
                if (y - pad < minY) minY = y - pad
                if (x + pad > maxX) maxX = x + pad
                if (y + pad > maxY) maxY = y + pad
                i += 2
            }
        }

        if (!minX.isFinite() || !minY.isFinite() || maxX <= minX || maxY <= minY) {
            return IconOpticalMetrics(autoMirror = imageVector.autoMirror)
        }

        val inkLeft = (minX / vpW).coerceIn(0f, 1f)
        val inkTop = (minY / vpH).coerceIn(0f, 1f)
        val inkRight = (maxX / vpW).coerceIn(0f, 1f)
        val inkBottom = (maxY / vpH).coerceIn(0f, 1f)

        val bboxCenterX = (inkLeft + inkRight) * 0.5f
        val bboxCenterY = (inkTop + inkBottom) * 0.5f

        val (centroidX, centroidY) = integrateVisualCentroid(
            shapes = shapes,
            minY = minY,
            maxY = maxY,
            vpW = vpW,
            vpH = vpH,
            fallbackX = bboxCenterX,
            fallbackY = bboxCenterY,
        )

        // 人眼对图形重心的感知介于外接框几何中心与纯物理面积质心之间（约 45% 面积权重）。
        val rawOpticalX = lerpFloat(bboxCenterX, centroidX, MASS_CENTROID_WEIGHT)
        val rawOpticalY = lerpFloat(bboxCenterY, centroidY, MASS_CENTROID_WEIGHT)

        // 水平偏移限制在 ±8%，防止三角形尖端贴靠圆形容器边缘；
        // 垂直方向允许更大范围（±16%，常见于 EditNote 等墨迹集中在下半画布的图标），同时保证平移后墨迹不越出安全边界。
        val minCenterX = max(0.5f - MAX_HORIZONTAL_CENTER_SHIFT, 0.5f - max(0f, 1f - SAFE_INK_MARGIN - inkRight))
        val maxCenterX = min(0.5f + MAX_HORIZONTAL_CENTER_SHIFT, 0.5f + max(0f, inkLeft - SAFE_INK_MARGIN))
        val minCenterY = max(0.5f - MAX_VERTICAL_CENTER_SHIFT, 0.5f - max(0f, 1f - SAFE_INK_MARGIN - inkBottom))
        val maxCenterY = min(0.5f + MAX_VERTICAL_CENTER_SHIFT, 0.5f + max(0f, inkTop - SAFE_INK_MARGIN))

        val opticalCenterX = if (minCenterX <= maxCenterX) {
            rawOpticalX.coerceIn(minCenterX, maxCenterX)
        } else {
            0.5f
        }
        val opticalCenterY = if (minCenterY <= maxCenterY) {
            rawOpticalY.coerceIn(minCenterY, maxCenterY)
        } else {
            0.5f
        }

        return IconOpticalMetrics(
            inkLeft = inkLeft,
            inkTop = inkTop,
            inkRight = inkRight,
            inkBottom = inkBottom,
            opticalCenterX = opticalCenterX,
            opticalCenterY = opticalCenterY,
            autoMirror = imageVector.autoMirror,
        )
    }

    private fun collectGroupShapes(
        group: VectorGroup,
        parentTransform: Affine2D,
        out: MutableList<FlattenedShape>,
    ) {
        val localTransform = Affine2D.fromGroup(
            rotationDeg = group.rotation,
            pivotX = group.pivotX,
            pivotY = group.pivotY,
            scaleX = group.scaleX,
            scaleY = group.scaleY,
            translationX = group.translationX,
            translationY = group.translationY,
        )
        val combined = parentTransform.preConcat(localTransform)

        for (node in group) {
            when (node) {
                is VectorGroup -> collectGroupShapes(node, combined, out)
                is VectorPath -> {
                    val hasFill = node.fill != null && node.fillAlpha > 0.01f
                    val hasStroke = node.stroke != null &&
                        node.strokeAlpha > 0.01f &&
                        node.strokeLineWidth > 0f
                    if (!hasFill && !hasStroke) continue

                    val flattened = flattenPathNodes(node.pathData, combined)
                    if (flattened.points.isNotEmpty()) {
                        val strokeScale = hypot(combined.m00, combined.m10).let { s ->
                            if (s > 0f) s else 1f
                        }
                        out += FlattenedShape(
                            points = flattened.points,
                            segments = flattened.segments,
                            fillType = node.pathFillType,
                            hasFill = hasFill,
                            hasStroke = hasStroke,
                            strokeHalfWidth = if (hasStroke) {
                                node.strokeLineWidth * strokeScale * 0.5f
                            } else {
                                0f
                            },
                            weight = max(
                                if (hasFill) node.fillAlpha else 0f,
                                if (hasStroke) node.strokeAlpha else 0f,
                            ).coerceIn(0f, 1f),
                        )
                    }
                }
            }
        }
    }

    private fun integrateVisualCentroid(
        shapes: List<FlattenedShape>,
        minY: Float,
        maxY: Float,
        vpW: Float,
        vpH: Float,
        fallbackX: Float,
        fallbackY: Float,
    ): Pair<Float, Float> {
        val spanY = maxY - minY
        if (spanY <= 1e-4f) return fallbackX to fallbackY

        var totalArea = 0.0
        var momentX = 0.0
        var momentY = 0.0
        val stripHeight = spanY / SCANLINE_COUNT

        val crossingsX = FloatArray(INITIAL_CROSSINGS_CAPACITY)
        val crossingsDir = IntArray(INITIAL_CROSSINGS_CAPACITY)
        var crossingBufX = crossingsX
        var crossingBufDir = crossingsDir

        for (shape in shapes) {
            val weight = shape.weight.toDouble()
            if (weight <= 0.0) continue

            if (shape.hasFill && shape.segments.isNotEmpty()) {
                val segs = shape.segments
                val evenOdd = shape.fillType == PathFillType.EvenOdd

                for (row in 0 until SCANLINE_COUNT) {
                    val y = minY + (row + 0.5f) * stripHeight
                    var count = 0
                    var s = 0
                    while (s < segs.size) {
                        val x0 = segs[s]
                        val y0 = segs[s + 1]
                        val x1 = segs[s + 2]
                        val y1 = segs[s + 3]
                        s += 4

                        if ((y0 <= y && y1 > y) || (y1 <= y && y0 > y)) {
                            val t = (y - y0) / (y1 - y0)
                            val ix = x0 + t * (x1 - x0)
                            val dir = if (y1 > y0) 1 else -1
                            if (count >= crossingBufX.size) {
                                crossingBufX = crossingBufX.copyOf(crossingBufX.size * 2)
                                crossingBufDir = crossingBufDir.copyOf(crossingBufDir.size * 2)
                            }
                            crossingBufX[count] = ix
                            crossingBufDir[count] = dir
                            count++
                        }
                    }

                    if (count >= 2) {
                        sortCrossings(crossingBufX, crossingBufDir, count)
                        var winding = 0
                        var prevX = crossingBufX[0]
                        for (k in 0 until count) {
                            val currX = crossingBufX[k]
                            val filled = if (evenOdd) (winding and 1) != 0 else winding != 0
                            if (filled && currX > prevX) {
                                val len = (currX - prevX).toDouble()
                                val stripArea = len * stripHeight * weight
                                totalArea += stripArea
                                momentX += stripArea * ((prevX + currX) * 0.5)
                                momentY += stripArea * y
                            }
                            winding += crossingBufDir[k]
                            prevX = currX
                        }
                    }
                }
            }

            if (shape.hasStroke && shape.segments.isNotEmpty()) {
                val strokeWidth = (shape.strokeHalfWidth * 2f).coerceAtLeast(0.5f).toDouble()
                val segs = shape.segments
                var s = 0
                while (s < segs.size) {
                    val x0 = segs[s]
                    val y0 = segs[s + 1]
                    val x1 = segs[s + 2]
                    val y1 = segs[s + 3]
                    s += 4
                    val segLen = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble())
                    if (segLen > 1e-5) {
                        val segArea = segLen * strokeWidth * weight
                        totalArea += segArea
                        momentX += segArea * ((x0 + x1) * 0.5)
                        momentY += segArea * ((y0 + y1) * 0.5)
                    }
                }
            }
        }

        if (totalArea <= 1e-5) return fallbackX to fallbackY
        val cx = ((momentX / totalArea) / vpW).toFloat().coerceIn(0f, 1f)
        val cy = ((momentY / totalArea) / vpH).toFloat().coerceIn(0f, 1f)
        return cx to cy
    }

    private fun sortCrossings(xs: FloatArray, dirs: IntArray, count: Int) {
        for (i in 1 until count) {
            val keyX = xs[i]
            val keyDir = dirs[i]
            var j = i - 1
            while (j >= 0 && xs[j] > keyX) {
                xs[j + 1] = xs[j]
                dirs[j + 1] = dirs[j]
                j--
            }
            xs[j + 1] = keyX
            dirs[j + 1] = keyDir
        }
    }

    private class FlattenedPathData(
        val points: FloatArray,
        val segments: FloatArray,
    )

    private class FlattenedShape(
        val points: FloatArray,
        val segments: FloatArray,
        val fillType: PathFillType,
        val hasFill: Boolean,
        val hasStroke: Boolean,
        val strokeHalfWidth: Float,
        val weight: Float,
    )

    private fun flattenPathNodes(
        nodes: List<PathNode>,
        transform: Affine2D,
    ): FlattenedPathData {
        val points = FloatBuffer()
        val segments = FloatBuffer()

        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f
        var lastCtrlX = 0f
        var lastCtrlY = 0f
        var prevWasCubic = false
        var prevWasQuad = false
        var hasSubpath = false

        fun emitPoint(x: Float, y: Float) {
            points.add(transform.mapX(x, y))
            points.add(transform.mapY(x, y))
        }

        fun emitSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
            val tx0 = transform.mapX(x0, y0)
            val ty0 = transform.mapY(x0, y0)
            val tx1 = transform.mapX(x1, y1)
            val ty1 = transform.mapY(x1, y1)
            points.add(tx1)
            points.add(ty1)
            if (abs(tx1 - tx0) > 1e-5f || abs(ty1 - ty0) > 1e-5f) {
                segments.add(tx0)
                segments.add(ty0)
                segments.add(tx1)
                segments.add(ty1)
            }
        }

        fun closeIfOpen() {
            if (hasSubpath && (abs(curX - startX) > 1e-4f || abs(curY - startY) > 1e-4f)) {
                emitSegment(curX, curY, startX, startY)
                curX = startX
                curY = startY
            }
        }

        for (node in nodes) {
            when (node) {
                is PathNode.MoveTo -> {
                    closeIfOpen()
                    curX = node.x
                    curY = node.y
                    startX = curX
                    startY = curY
                    hasSubpath = true
                    emitPoint(curX, curY)
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.RelativeMoveTo -> {
                    closeIfOpen()
                    curX += node.dx
                    curY += node.dy
                    startX = curX
                    startY = curY
                    hasSubpath = true
                    emitPoint(curX, curY)
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.LineTo -> {
                    emitSegment(curX, curY, node.x, node.y)
                    curX = node.x
                    curY = node.y
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.RelativeLineTo -> {
                    val nx = curX + node.dx
                    val ny = curY + node.dy
                    emitSegment(curX, curY, nx, ny)
                    curX = nx
                    curY = ny
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.HorizontalTo -> {
                    emitSegment(curX, curY, node.x, curY)
                    curX = node.x
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.RelativeHorizontalTo -> {
                    val nx = curX + node.dx
                    emitSegment(curX, curY, nx, curY)
                    curX = nx
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.VerticalTo -> {
                    emitSegment(curX, curY, curX, node.y)
                    curY = node.y
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.RelativeVerticalTo -> {
                    val ny = curY + node.dy
                    emitSegment(curX, curY, curX, ny)
                    curY = ny
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.CurveTo -> {
                    flattenCubic(curX, curY, node.x1, node.y1, node.x2, node.y2, node.x3, node.y3, ::emitSegment)
                    lastCtrlX = node.x2
                    lastCtrlY = node.y2
                    curX = node.x3
                    curY = node.y3
                    prevWasCubic = true
                    prevWasQuad = false
                }

                is PathNode.RelativeCurveTo -> {
                    val x1 = curX + node.dx1
                    val y1 = curY + node.dy1
                    val x2 = curX + node.dx2
                    val y2 = curY + node.dy2
                    val x3 = curX + node.dx3
                    val y3 = curY + node.dy3
                    flattenCubic(curX, curY, x1, y1, x2, y2, x3, y3, ::emitSegment)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    curX = x3
                    curY = y3
                    prevWasCubic = true
                    prevWasQuad = false
                }

                is PathNode.ReflectiveCurveTo -> {
                    val c1x = if (prevWasCubic) 2f * curX - lastCtrlX else curX
                    val c1y = if (prevWasCubic) 2f * curY - lastCtrlY else curY
                    flattenCubic(curX, curY, c1x, c1y, node.x1, node.y1, node.x2, node.y2, ::emitSegment)
                    lastCtrlX = node.x1
                    lastCtrlY = node.y1
                    curX = node.x2
                    curY = node.y2
                    prevWasCubic = true
                    prevWasQuad = false
                }

                is PathNode.RelativeReflectiveCurveTo -> {
                    val c1x = if (prevWasCubic) 2f * curX - lastCtrlX else curX
                    val c1y = if (prevWasCubic) 2f * curY - lastCtrlY else curY
                    val x2 = curX + node.dx1
                    val y2 = curY + node.dy1
                    val x3 = curX + node.dx2
                    val y3 = curY + node.dy2
                    flattenCubic(curX, curY, c1x, c1y, x2, y2, x3, y3, ::emitSegment)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    curX = x3
                    curY = y3
                    prevWasCubic = true
                    prevWasQuad = false
                }

                is PathNode.QuadTo -> {
                    flattenQuad(curX, curY, node.x1, node.y1, node.x2, node.y2, ::emitSegment)
                    lastCtrlX = node.x1
                    lastCtrlY = node.y1
                    curX = node.x2
                    curY = node.y2
                    prevWasCubic = false
                    prevWasQuad = true
                }

                is PathNode.RelativeQuadTo -> {
                    val x1 = curX + node.dx1
                    val y1 = curY + node.dy1
                    val x2 = curX + node.dx2
                    val y2 = curY + node.dy2
                    flattenQuad(curX, curY, x1, y1, x2, y2, ::emitSegment)
                    lastCtrlX = x1
                    lastCtrlY = y1
                    curX = x2
                    curY = y2
                    prevWasCubic = false
                    prevWasQuad = true
                }

                is PathNode.ReflectiveQuadTo -> {
                    val cx = if (prevWasQuad) 2f * curX - lastCtrlX else curX
                    val cy = if (prevWasQuad) 2f * curY - lastCtrlY else curY
                    flattenQuad(curX, curY, cx, cy, node.x, node.y, ::emitSegment)
                    lastCtrlX = cx
                    lastCtrlY = cy
                    curX = node.x
                    curY = node.y
                    prevWasCubic = false
                    prevWasQuad = true
                }

                is PathNode.RelativeReflectiveQuadTo -> {
                    val cx = if (prevWasQuad) 2f * curX - lastCtrlX else curX
                    val cy = if (prevWasQuad) 2f * curY - lastCtrlY else curY
                    val nx = curX + node.dx
                    val ny = curY + node.dy
                    flattenQuad(curX, curY, cx, cy, nx, ny, ::emitSegment)
                    lastCtrlX = cx
                    lastCtrlY = cy
                    curX = nx
                    curY = ny
                    prevWasCubic = false
                    prevWasQuad = true
                }

                is PathNode.ArcTo -> {
                    flattenArc(
                        x0 = curX,
                        y0 = curY,
                        rxRaw = node.horizontalEllipseRadius,
                        ryRaw = node.verticalEllipseRadius,
                        xAxisRotationDeg = node.theta,
                        largeArc = node.isMoreThanHalf,
                        sweep = node.isPositiveArc,
                        x1 = node.arcStartX,
                        y1 = node.arcStartY,
                        emitSegment = ::emitSegment,
                    )
                    curX = node.arcStartX
                    curY = node.arcStartY
                    prevWasCubic = false
                    prevWasQuad = false
                }

                is PathNode.RelativeArcTo -> {
                    val nx = curX + node.arcStartDx
                    val ny = curY + node.arcStartDy
                    flattenArc(
                        x0 = curX,
                        y0 = curY,
                        rxRaw = node.horizontalEllipseRadius,
                        ryRaw = node.verticalEllipseRadius,
                        xAxisRotationDeg = node.theta,
                        largeArc = node.isMoreThanHalf,
                        sweep = node.isPositiveArc,
                        x1 = nx,
                        y1 = ny,
                        emitSegment = ::emitSegment,
                    )
                    curX = nx
                    curY = ny
                    prevWasCubic = false
                    prevWasQuad = false
                }

                PathNode.Close -> {
                    closeIfOpen()
                    prevWasCubic = false
                    prevWasQuad = false
                }
            }
        }
        closeIfOpen()
        return FlattenedPathData(points.toArray(), segments.toArray())
    }

    private inline fun flattenCubic(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        x3: Float,
        y3: Float,
        emitSegment: (Float, Float, Float, Float) -> Unit,
    ) {
        var px = x0
        var py = y0
        for (i in 1..CURVE_STEPS) {
            val t = i.toFloat() / CURVE_STEPS
            val u = 1f - t
            val b0 = u * u * u
            val b1 = 3f * u * u * t
            val b2 = 3f * u * t * t
            val b3 = t * t * t
            val nx = b0 * x0 + b1 * x1 + b2 * x2 + b3 * x3
            val ny = b0 * y0 + b1 * y1 + b2 * y2 + b3 * y3
            emitSegment(px, py, nx, ny)
            px = nx
            py = ny
        }
    }

    private inline fun flattenQuad(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        emitSegment: (Float, Float, Float, Float) -> Unit,
    ) {
        var px = x0
        var py = y0
        for (i in 1..CURVE_STEPS) {
            val t = i.toFloat() / CURVE_STEPS
            val u = 1f - t
            val nx = u * u * x0 + 2f * u * t * x1 + t * t * x2
            val ny = u * u * y0 + 2f * u * t * y1 + t * t * y2
            emitSegment(px, py, nx, ny)
            px = nx
            py = ny
        }
    }

    /** SVG 标准椭圆弧转中心参数化采样。 */
    private inline fun flattenArc(
        x0: Float,
        y0: Float,
        rxRaw: Float,
        ryRaw: Float,
        xAxisRotationDeg: Float,
        largeArc: Boolean,
        sweep: Boolean,
        x1: Float,
        y1: Float,
        emitSegment: (Float, Float, Float, Float) -> Unit,
    ) {
        if (abs(x0 - x1) < 1e-5f && abs(y0 - y1) < 1e-5f) return
        var rx = abs(rxRaw).toDouble()
        var ry = abs(ryRaw).toDouble()
        if (rx < 1e-5 || ry < 1e-5) {
            emitSegment(x0, y0, x1, y1)
            return
        }

        val phi = xAxisRotationDeg.toDouble() * PI / 180.0
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)

        val dx2 = (x0 - x1) * 0.5
        val dy2 = (y0 - y1) * 0.5
        val x1p = cosPhi * dx2 + sinPhi * dy2
        val y1p = -sinPhi * dx2 + cosPhi * dy2

        var rxSq = rx * rx
        var rySq = ry * ry
        val x1pSq = x1p * x1p
        val y1pSq = y1p * y1p

        val radiiCheck = x1pSq / rxSq + y1pSq / rySq
        if (radiiCheck > 1.0) {
            val scale = sqrt(radiiCheck)
            rx *= scale
            ry *= scale
            rxSq = rx * rx
            rySq = ry * ry
        }

        val sign = if (largeArc == sweep) -1.0 else 1.0
        val num = (rxSq * rySq - rxSq * y1pSq - rySq * x1pSq).coerceAtLeast(0.0)
        val den = rxSq * y1pSq + rySq * x1pSq
        val coef = if (den > 1e-9) sign * sqrt(num / den) else 0.0
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * (-ry * x1p / rx)

        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x1) * 0.5
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y1) * 0.5

        val ux = (x1p - cxp) / rx
        val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx
        val vy = (-y1p - cyp) / ry

        val theta1 = vecAngle(1.0, 0.0, ux, uy)
        var dTheta = vecAngle(ux, uy, vx, vy)
        if (!sweep && dTheta > 0.0) dTheta -= 2.0 * PI
        if (sweep && dTheta < 0.0) dTheta += 2.0 * PI

        val steps = ceil(abs(dTheta) / (PI / 8.0)).toInt().coerceIn(2, 24)
        var px = x0
        var py = y0
        for (i in 1..steps) {
            val angle = theta1 + dTheta * (i.toDouble() / steps)
            val cosA = cos(angle)
            val sinA = sin(angle)
            val nx = (cosPhi * rx * cosA - sinPhi * ry * sinA + cx).toFloat()
            val ny = (sinPhi * rx * cosA + cosPhi * ry * sinA + cy).toFloat()
            emitSegment(px, py, nx, ny)
            px = nx
            py = ny
        }
    }

    private fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val len = hypot(ux, uy) * hypot(vx, vy)
        if (len < 1e-12) return 0.0
        val cosA = (dot / len).coerceIn(-1.0, 1.0)
        val angle = kotlin.math.acos(cosA)
        return if (ux * vy - uy * vx < 0.0) -angle else angle
    }

    private class FloatBuffer(initialCapacity: Int = 64) {
        private var data = FloatArray(initialCapacity)
        var size: Int = 0
            private set

        fun add(value: Float) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }

    private class Affine2D(
        val m00: Float,
        val m01: Float,
        val m02: Float,
        val m10: Float,
        val m11: Float,
        val m12: Float,
    ) {
        fun mapX(x: Float, y: Float): Float = m00 * x + m01 * y + m02
        fun mapY(x: Float, y: Float): Float = m10 * x + m11 * y + m12

        fun preConcat(other: Affine2D): Affine2D = Affine2D(
            m00 = m00 * other.m00 + m01 * other.m10,
            m01 = m00 * other.m01 + m01 * other.m11,
            m02 = m00 * other.m02 + m01 * other.m12 + m02,
            m10 = m10 * other.m00 + m11 * other.m10,
            m11 = m10 * other.m01 + m11 * other.m11,
            m12 = m10 * other.m02 + m11 * other.m12 + m12,
        )

        companion object {
            val Identity = Affine2D(1f, 0f, 0f, 0f, 1f, 0f)

            fun fromGroup(
                rotationDeg: Float,
                pivotX: Float,
                pivotY: Float,
                scaleX: Float,
                scaleY: Float,
                translationX: Float,
                translationY: Float,
            ): Affine2D {
                if (rotationDeg == 0f &&
                    scaleX == 1f &&
                    scaleY == 1f &&
                    translationX == 0f &&
                    translationY == 0f
                ) {
                    return Identity
                }
                val rad = (rotationDeg * PI / 180.0)
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                // T(translation + pivot) * R(rotation) * S(scale) * T(-pivot)
                val m00 = c * scaleX
                val m01 = -s * scaleY
                val m10 = s * scaleX
                val m11 = c * scaleY
                val m02 = translationX + pivotX - m00 * pivotX - m01 * pivotY
                val m12 = translationY + pivotY - m10 * pivotX - m11 * pivotY
                return Affine2D(m00, m01, m02, m10, m11, m12)
            }
        }
    }

    private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction

    private const val CURVE_STEPS = 8
    private const val SCANLINE_COUNT = 32
    private const val INITIAL_CROSSINGS_CAPACITY = 16
    private const val MASS_CENTROID_WEIGHT = 0.45f
    private const val MAX_HORIZONTAL_CENTER_SHIFT = 0.08f
    private const val MAX_VERTICAL_CENTER_SHIFT = 0.16f
    private const val SAFE_INK_MARGIN = 0.04f
}
