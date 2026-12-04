package com.star.schedule.feature.importing.ai.presentation.components

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 预览课程格的 M3E 配色角色：
 * - [Primary]：标准单课或并排双轨左列（`primaryContainer` / `onPrimaryContainer`）
 * - [Tertiary]：并排双轨右列（`tertiaryContainer` / `onTertiaryContainer`）
 */
enum class PreviewCellTone {
    Primary,
    Tertiary,
}

/**
 * 预览课程格的几何形态：
 * - [Single]：独占该时间段的普通单门课
 * - [ParallelLane]：同一时间段多门课（含同起止节次重叠、长课包短课、中段包裹、一长挑多短）时的左右并排分轨
 */
enum class PreviewCellShapeKind {
    Single,
    ParallelLane,
}

@Immutable
data class IndexedPreviewCourse(
    val indexInPlan: Int,
    val course: ImportedCourse,
    val tone: PreviewCellTone = PreviewCellTone.Primary,
)

@Immutable
data class PreviewCourseCell(
    val id: String,
    val clusterId: String,
    val dayOfWeek: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    val laneIndex: Int = 0,
    val laneCount: Int = 1,
    val tone: PreviewCellTone = PreviewCellTone.Primary,
    val shapeKind: PreviewCellShapeKind = PreviewCellShapeKind.Single,
    val primaryName: String,
    val extraCourseCount: Int = 0,
    val location: String,
    val teacher: String,
    val weeksSummary: String,
    val shortTag: String,
    val indexedCourses: List<IndexedPreviewCourse>,
    val boundsInTablePx: Rect = Rect.Zero,
) {
    val courses: List<ImportedCourse> get() = indexedCourses.map { it.course }
}

@Immutable
data class PreviewTimetableSpec(
    val visibleDays: List<Int>,
    val lessonTimes: List<ImportedLessonTime>,
    val cells: List<PreviewCourseCell>,
)

/**
 * 根据用户点选的课程格，解析同一冲突簇内与该格时间段重叠的全部课程（被点选列的课程排在首位，其余并排列紧随其后），
 * 供底部弹窗按「一个课程一张卡片」完整展示。
 */
internal fun resolveClusterCoursesForCell(
    tappedCell: PreviewCourseCell,
    allCells: List<PreviewCourseCell>,
): List<IndexedPreviewCourse> {
    val ordered = LinkedHashMap<Int, IndexedPreviewCourse>()
    tappedCell.indexedCourses.forEach { item ->
        ordered[item.indexInPlan] = item.copy(tone = tappedCell.tone)
    }
    allCells.forEach { other ->
        if (other.clusterId == tappedCell.clusterId &&
            other.startPeriod <= tappedCell.endPeriod &&
            other.endPeriod >= tappedCell.startPeriod
        ) {
            other.indexedCourses.forEach { item ->
                ordered.putIfAbsent(item.indexInPlan, item.copy(tone = other.tone))
            }
        }
    }
    return ordered.values.toList()
}

@Immutable
data class AuroraCondenseParticle(
    val originOffsetFromAuraCenterDpX: Float,
    val originOffsetFromAuraCenterDpY: Float,
    val targetInTablePxX: Float,
    val targetInTablePxY: Float,
    val isDetailStroke: Boolean,
    val seed: Float,
    val swirlAmplitudeDp: Float,
)

/**
 * 供 `PrismRadialAurora` 着色器与粒子层消费的双纹理多尺度凝结势能场：
 *
 * - [sharpBlockBitmap] (`ARGB_8888`, 原生分辨率，纯黑零色安全边):
 *   - `R`：`Primary` 课程块 (`primaryContainer`)
 *   - `G`：`Tertiary` 课程块 (`tertiaryContainer`)
 *   - `B`：`+N` 溢出角标实心胶囊 (`tertiary`)
 * - [sharpTextBitmap] (`ARGB_8888`, 原生分辨率，纯黑零色安全边):
 *   - `R`：`Primary` 块内文字 (`onPrimaryContainer`)
 *   - `G`：`Tertiary` 块内文字 (`onTertiaryContainer`) 与角标字
 *   - `B`：星期表头与左侧节次/时间文字 (`onSurface` / `onSurfaceVariant`)
 * - [softBitmap] (`ARGB_8888`, `0.25x` 缩放分辨率):
 *   - `R`：`~13dp` 中距高斯势能场
 *   - `G`：`~34dp` 宽域星云包络场
 */
class TimetableCondensationField(
    val widthPx: Int,
    val heightPx: Int,
    val sharpBlockBitmap: Bitmap,
    val sharpTextBitmap: Bitmap,
    val softBitmap: Bitmap,
    val cellsWithBounds: List<PreviewCourseCell>,
    val particles: List<AuroraCondenseParticle>,
) {
    val softScaleX: Float get() = softBitmap.width.toFloat() / widthPx.coerceAtLeast(1).toFloat()
    val softScaleY: Float get() = softBitmap.height.toFloat() / heightPx.coerceAtLeast(1).toFloat()
}

/**
 * 预览课表左右并排双轨布局算法（纯 Kotlin）：
 * 1. 按天划分连通冲突簇（Connected Overlap Clusters），确保同节次多课、「长课包短课」及「一长挑多短」全部纳入同一簇统一排布；
 * 2. 若簇内仅有 1 门课切片，独占整列宽度（[PreviewCellShapeKind.Single]）；
 * 3. 若簇内存在 2 门及以上重叠课程（无论起止节次相同还是长短不一），统一采用左右并排双轨（[PreviewCellShapeKind.ParallelLane]，最多 2 列）：
 *    短跨度/先出现的课程优先入左轨（`Primary`），重叠课程入右轨（`Tertiary`），第 3 门及以上同时重叠课程归入右轨并在右下角标 `+N`。
 */
internal fun buildPreviewTimetableSpec(plan: ImportedTimetablePlan): PreviewTimetableSpec {
    val hasWeekend = plan.courses.any { it.dayOfWeek in 6..7 }
    val visibleDays = if (hasWeekend) (1..7).toList() else (1..5).toList()

    val maxCoursePeriod = plan.courses.maxOfOrNull { it.periods.maxOrNull() ?: 0 } ?: 0
    val sortedTimes = plan.lessonTimes.sortedBy { it.period }
    val maxPeriod = maxOf(sortedTimes.maxOfOrNull { it.period } ?: 0, maxCoursePeriod, 8)
        .coerceAtMost(16)
    val timeByPeriod = sortedTimes.associateBy { it.period }
    val normalizedTimes = (1..maxPeriod).map { p ->
        timeByPeriod[p] ?: ImportedLessonTime(period = p, startTime = "", endTime = "")
    }

    data class RawSlice(
        val indexInPlan: Int,
        val course: ImportedCourse,
        val startPeriod: Int,
        val endPeriod: Int,
    ) {
        val spanLength: Int get() = endPeriod - startPeriod + 1
    }

    val rawSlices = ArrayList<RawSlice>()
    plan.courses.forEachIndexed { courseIdx, course ->
        if (course.dayOfWeek !in visibleDays) return@forEachIndexed
        val sortedPeriods = course.periods.filter { it in 1..maxPeriod }.distinct().sorted()
        if (sortedPeriods.isEmpty()) return@forEachIndexed
        var rangeStart = sortedPeriods.first()
        var prev = rangeStart
        for (i in 1 until sortedPeriods.size) {
            val cur = sortedPeriods[i]
            if (cur == prev + 1) {
                prev = cur
            } else {
                rawSlices += RawSlice(courseIdx, course, rangeStart, prev)
                rangeStart = cur
                prev = cur
            }
        }
        rawSlices += RawSlice(courseIdx, course, rangeStart, prev)
    }

    val cells = ArrayList<PreviewCourseCell>()

    for (day in visibleDays) {
        val daySlices = rawSlices
            .filter { it.course.dayOfWeek == day }
            .sortedWith(
                compareBy<RawSlice> { it.startPeriod }
                    .thenByDescending { it.endPeriod }
                    .thenBy { it.indexInPlan },
            )
        if (daySlices.isEmpty()) continue

        // 1) 连通冲突簇划分：维护当前簇的最大结束节次 clusterMaxEnd，避免长课跨多段短课时漏合入
        val clusters = ArrayList<MutableList<RawSlice>>()
        var currentCluster = mutableListOf(daySlices.first())
        var clusterMaxEnd = daySlices.first().endPeriod
        for (i in 1 until daySlices.size) {
            val slice = daySlices[i]
            if (slice.startPeriod <= clusterMaxEnd) {
                currentCluster += slice
                clusterMaxEnd = max(clusterMaxEnd, slice.endPeriod)
            } else {
                clusters += currentCluster
                currentCluster = mutableListOf(slice)
                clusterMaxEnd = slice.endPeriod
            }
        }
        clusters += currentCluster

        // 2) 逐簇生成单列或左右并排双轨单元
        clusters.forEachIndexed { clusterIdx, cluster ->
            val clusterId = "d${day}_c${clusterIdx}"
            if (cluster.size == 1) {
                val single = cluster.single()
                val c = single.course
                val weeksStr = formatWeeksCompact(c.weeks)
                cells += PreviewCourseCell(
                    id = "${clusterId}_single",
                    clusterId = clusterId,
                    dayOfWeek = day,
                    startPeriod = single.startPeriod,
                    endPeriod = single.endPeriod,
                    tone = PreviewCellTone.Primary,
                    shapeKind = PreviewCellShapeKind.Single,
                    primaryName = c.name.trim(),
                    extraCourseCount = 0,
                    location = c.location.trim(),
                    teacher = c.teacher.trim(),
                    weeksSummary = weeksStr,
                    shortTag = formatShortWeekTag(c.weeks),
                    indexedCourses = listOf(
                        IndexedPreviewCourse(
                            indexInPlan = single.indexInPlan,
                            course = c,
                            tone = PreviewCellTone.Primary,
                        ),
                    ),
                )
            } else {
                val distinctSpans = cluster.map { it.startPeriod to it.endPeriod }.distinct()
                val isEqualSpanCluster = distinctSpans.size == 1

                // 短跨度优先排入左轨（Lane 0 = Primary），同跨度按原顺序依次入左轨/右轨，长跨度自然落入右轨（Lane 1 = Tertiary）
                val sortedSlices = cluster.sortedWith(
                    compareBy<RawSlice> { it.spanLength }
                        .thenBy { it.startPeriod }
                        .thenBy { it.endPeriod }
                        .thenBy { it.indexInPlan },
                )

                data class PlacedLaneItem(
                    val startPeriod: Int,
                    val endPeriod: Int,
                    val slices: MutableList<RawSlice>,
                )

                val lanes = arrayOf(
                    ArrayList<PlacedLaneItem>(),
                    ArrayList<PlacedLaneItem>(),
                )

                for (slice in sortedSlices) {
                    val placedLaneIdx = (0..1).firstOrNull { laneIdx ->
                        lanes[laneIdx].none { existing ->
                            slice.startPeriod <= existing.endPeriod && slice.endPeriod >= existing.startPeriod
                        }
                    }
                    if (placedLaneIdx != null) {
                        lanes[placedLaneIdx] += PlacedLaneItem(
                            startPeriod = slice.startPeriod,
                            endPeriod = slice.endPeriod,
                            slices = mutableListOf(slice),
                        )
                    } else {
                        // 第 3 门及以上同时重叠课程归入右轨对应时段并标 +N（点开底部弹窗仍完整列出每张独立课程卡片）
                        val rightLane = lanes[1]
                        val targetIdx = rightLane.indexOfFirst { existing ->
                            slice.startPeriod <= existing.endPeriod && slice.endPeriod >= existing.startPeriod
                        }
                        if (targetIdx >= 0) {
                            val target = rightLane[targetIdx]
                            rightLane[targetIdx] = PlacedLaneItem(
                                startPeriod = min(target.startPeriod, slice.startPeriod),
                                endPeriod = max(target.endPeriod, slice.endPeriod),
                                slices = (target.slices + slice).toMutableList(),
                            )
                        } else {
                            rightLane += PlacedLaneItem(
                                startPeriod = slice.startPeriod,
                                endPeriod = slice.endPeriod,
                                slices = mutableListOf(slice),
                            )
                        }
                    }
                }

                val activeLaneCount = if (lanes[1].isNotEmpty()) 2 else 1
                for (laneIdx in 0 until activeLaneCount) {
                    val tone = if (laneIdx == 0) PreviewCellTone.Primary else PreviewCellTone.Tertiary
                    lanes[laneIdx]
                        .sortedBy { it.startPeriod }
                        .forEachIndexed { itemIdx, item ->
                            val primarySlice = if (isEqualSpanCluster) {
                                item.slices.first()
                            } else {
                                item.slices.maxByOrNull { it.spanLength } ?: item.slices.first()
                            }
                            val primary = primarySlice.course
                            val periodLabel = if (item.startPeriod == item.endPeriod) {
                                "${item.startPeriod}节"
                            } else {
                                "${item.startPeriod}-${item.endPeriod}节"
                            }
                            val shortTag = if (isEqualSpanCluster) {
                                formatShortWeekTag(primary.weeks)
                            } else {
                                periodLabel
                            }
                            val indexedList = item.slices
                                .distinctBy { it.indexInPlan }
                                .map { s ->
                                    IndexedPreviewCourse(
                                        indexInPlan = s.indexInPlan,
                                        course = s.course,
                                        tone = tone,
                                    )
                                }
                            cells += PreviewCourseCell(
                                id = "${clusterId}_l${laneIdx}_$itemIdx",
                                clusterId = clusterId,
                                dayOfWeek = day,
                                startPeriod = item.startPeriod,
                                endPeriod = item.endPeriod,
                                laneIndex = laneIdx,
                                laneCount = activeLaneCount,
                                tone = tone,
                                shapeKind = if (activeLaneCount > 1) {
                                    PreviewCellShapeKind.ParallelLane
                                } else {
                                    PreviewCellShapeKind.Single
                                },
                                primaryName = primary.name.trim(),
                                extraCourseCount = (indexedList.size - 1).coerceAtLeast(0),
                                location = primary.location.trim(),
                                teacher = primary.teacher.trim(),
                                weeksSummary = formatWeeksCompact(primary.weeks),
                                shortTag = shortTag,
                                indexedCourses = indexedList,
                            )
                        }
                }
            }
        }
    }

    return PreviewTimetableSpec(
        visibleDays = visibleDays,
        lessonTimes = normalizedTimes,
        cells = cells,
    )
}

/**
 * 提取适合分舱小空间展示的超短周次标签（例如 `单周`、`双周`、`1-8周`）。
 */
internal fun formatShortWeekTag(weeks: List<Int>): String {
    val sorted = weeks.distinct().sorted()
    if (sorted.isEmpty()) return ""
    if (sorted.size >= 3 && sorted.zipWithNext().all { (a, b) -> b - a == 2 }) {
        return if (sorted.first() % 2 == 1) "单周" else "双周"
    }
    return "${formatWeeksCompact(sorted)}周"
}

/**
 * 将周次列表压缩为易读短串（例如 `1-16`、`1-15单`、`2-16双`、`1-4,6-8`）。
 */
internal fun formatWeeksCompact(weeks: List<Int>): String {
    val sorted = weeks.distinct().sorted()
    if (sorted.isEmpty()) return ""
    if (sorted.size == 1) return sorted.first().toString()

    val first = sorted.first()
    val last = sorted.last()
    if (sorted.size >= 3) {
        val allStep2 = sorted.zipWithNext().all { (a, b) -> b - a == 2 }
        if (allStep2) {
            val suffix = if (first % 2 == 1) "单" else "双"
            return "$first-$last$suffix"
        }
    }

    val segments = ArrayList<String>()
    var segStart = first
    var prev = first
    for (i in 1 until sorted.size) {
        val cur = sorted[i]
        if (cur == prev + 1) {
            prev = cur
        } else {
            segments += if (segStart == prev) "$segStart" else "$segStart-$prev"
            segStart = cur
            prev = cur
        }
    }
    segments += if (segStart == prev) "$segStart" else "$segStart-$prev"
    return segments.joinToString(",")
}

/**
 * 在后台线程光栅化方案三（同槽上下分舱 + 异长左右双轨）的双纹理凝结势能场与 `5.5dp` 极光点阵粒子映射。
 */
internal fun buildTimetableCondensationField(
    plan: ImportedTimetablePlan,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    dayShortLabels: List<String>,
): TimetableCondensationField {
    val safeW = widthPx.coerceAtLeast(64)
    val safeH = heightPx.coerceAtLeast(64)
    val dpr = density.coerceAtLeast(1f)
    val spec = buildPreviewTimetableSpec(plan)

    // 四周保留 3dp 纯黑零值安全边，使 Shader.TileMode.CLAMP 越界采样恒为 0
    val safeMarginPx = (3f * dpr).roundToInt().coerceAtLeast(2)
    val padX = safeMarginPx + 6f * dpr
    val padY = safeMarginPx + 6f * dpr
    val headerH = 24f * dpr
    val timeColW = 28f * dpr
    val colGap = 3.5f * dpr
    val rowGap = 2.8f * dpr
    val laneGapPx = max(1.5f, 1.8f * dpr)

    val dayCount = spec.visibleDays.size.coerceAtLeast(1)
    val periodCount = spec.lessonTimes.size.coerceAtLeast(1)
    val availGridW = (safeW - padX * 2f - timeColW - colGap * dayCount).coerceAtLeast(dayCount * 16f)
    val dayColW = availGridW / dayCount
    val availBodyH = (safeH - padY * 2f - headerH - 5f * dpr - rowGap * (periodCount - 1))
        .coerceAtLeast(periodCount * 12f)
    val rowH = availBodyH / periodCount
    val outerCornerPx = min(8.5f * dpr, min(dayColW, rowH) * 0.36f)

    // 计算每个单元的精确像素矩形（单列全宽或左右并排双轨切分）
    val positionedCells = spec.cells.mapNotNull { cell ->
        val dayIdx = spec.visibleDays.indexOf(cell.dayOfWeek)
        if (dayIdx < 0) return@mapNotNull null
        val colLeft = padX + timeColW + colGap * (dayIdx + 1) + dayColW * dayIdx
        val fullTop = padY + headerH + 5f * dpr + (cell.startPeriod - 1) * (rowH + rowGap)
        val span = (cell.endPeriod - cell.startPeriod + 1).coerceAtLeast(1)
        val fullHeight = rowH * span + rowGap * (span - 1)
        val fullBottom = fullTop + fullHeight

        val (left, right) = if (cell.laneCount > 1) {
            val laneW = ((dayColW - laneGapPx * (cell.laneCount - 1)) / cell.laneCount).coerceAtLeast(8f)
            val l = colLeft + cell.laneIndex * (laneW + laneGapPx)
            l to (l + laneW)
        } else {
            colLeft to (colLeft + dayColW)
        }

        cell.copy(boundsInTablePx = Rect(left = left, top = fullTop, right = right, bottom = fullBottom))
    }

    val sharpBlockBitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
    val blockCanvas = Canvas(sharpBlockBitmap)
    blockCanvas.drawColor(0xFF000000.toInt())

    val sharpTextBitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
    val textCanvas = Canvas(sharpTextBitmap)
    textCanvas.drawColor(0xFF000000.toInt())

    val addXfer = PorterDuffXfermode(PorterDuff.Mode.ADD)
    val primaryBlockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFF0000.toInt() // R = Primary block
        xfermode = addXfer
    }
    val tertiaryBlockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF00FF00.toInt() // G = Tertiary block
        xfermode = addXfer
    }
    val badgePillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF0000FF.toInt() // B = +N solid tertiary pill
        xfermode = addXfer
    }

    val primaryTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFF0000.toInt() // R = onPrimaryContainer
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        xfermode = addXfer
    }
    val primarySubPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFC80000.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        xfermode = addXfer
    }
    val tertiaryTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF00FF00.toInt() // G = onTertiaryContainer / onTertiary badge
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        xfermode = addXfer
    }
    val tertiarySubPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF00CC00.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        xfermode = addXfer
    }
    val axisPrimaryPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF0000FF.toInt() // B = onSurface
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        xfermode = addXfer
    }
    val axisSecondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF0000AD.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        xfermode = addXfer
    }

    val tmpRect = RectF()
    val cellPath = Path()

    fun buildCellRadii(cell: PreviewCourseCell): FloatArray {
        val b = cell.boundsInTablePx
        val maxAllowed = min(b.width, b.height) * 0.45f
        val outerR = min(outerCornerPx, maxAllowed)
        val laneR = min(outerCornerPx * 0.88f, maxAllowed)
        return when (cell.shapeKind) {
            PreviewCellShapeKind.ParallelLane -> FloatArray(8) { laneR }
            PreviewCellShapeKind.Single -> FloatArray(8) { outerR }
        }
    }

    // 1) 绘制表头星期与左侧节次时间（sharpTextBitmap B 通道）
    axisPrimaryPaint.textAlign = Paint.Align.CENTER
    axisPrimaryPaint.textSize = (if (dayCount > 5) 9.5f else 10.5f) * dpr
    spec.visibleDays.forEachIndexed { idx, day ->
        val cx = padX + timeColW + colGap * (idx + 1) + dayColW * (idx + 0.5f)
        val label = dayShortLabels.getOrNull(day - 1) ?: day.toString()
        textCanvas.drawText(label, cx, padY + headerH * 0.68f, axisPrimaryPaint)
    }

    val periodNumSize = (if (periodCount > 10) 9.2f else 10.2f) * dpr
    val periodTimeSize = (if (periodCount > 10) 6.6f else 7.2f) * dpr
    axisSecondaryPaint.textAlign = Paint.Align.CENTER
    spec.lessonTimes.forEachIndexed { rIdx, lt ->
        val top = padY + headerH + 5f * dpr + rIdx * (rowH + rowGap)
        val cx = padX + timeColW * 0.5f
        axisPrimaryPaint.textSize = periodNumSize
        if (lt.startTime.isNotBlank() && rowH >= 22f * dpr) {
            textCanvas.drawText(lt.period.toString(), cx, top + rowH * 0.45f, axisPrimaryPaint)
            axisSecondaryPaint.textSize = periodTimeSize
            textCanvas.drawText(lt.startTime, cx, top + rowH * 0.78f, axisSecondaryPaint)
        } else {
            textCanvas.drawText(lt.period.toString(), cx, top + rowH * 0.60f, axisPrimaryPaint)
        }
    }

    // 2) 绘制所有单列课程块、左右并排分轨块及内部文字
    positionedCells.forEach { cell ->
        val b = cell.boundsInTablePx
        val radii = buildCellRadii(cell)
        tmpRect.set(b.left, b.top, b.right, b.bottom)
        cellPath.reset()
        cellPath.addRoundRect(tmpRect, radii, Path.Direction.CW)

        val fillPaint = if (cell.tone == PreviewCellTone.Primary) {
            primaryBlockPaint
        } else {
            tertiaryBlockPaint
        }
        blockCanvas.drawPath(cellPath, fillPaint)

        val titlePaint = if (cell.tone == PreviewCellTone.Primary) {
            primaryTitlePaint
        } else {
            tertiaryTitlePaint
        }
        val subPaint = if (cell.tone == PreviewCellTone.Primary) {
            primarySubPaint
        } else {
            tertiarySubPaint
        }

        val isNarrowLane = cell.laneCount > 1
        val innerPadX = (if (isNarrowLane) 2.6f else 4.0f) * dpr
        val innerPadY = 3.4f * dpr
        val titleSize = when {
            isNarrowLane && dayCount > 5 -> 7.6f * dpr
            isNarrowLane -> 8.5f * dpr
            dayCount > 5 -> 8.6f * dpr
            else -> 9.6f * dpr
        }
        val subSize = when {
            isNarrowLane -> 6.8f * dpr
            dayCount > 5 -> 7.2f * dpr
            else -> 7.8f * dpr
        }

        titlePaint.textSize = titleSize
        subPaint.textSize = subSize

        // 若右列还折叠了第 3 门及以上重叠课，在右下角绘制实心 +N 胶囊，避免挤占顶部课程名称宽度
        var bottomBadgeReservePx = 0f
        var badgeHeightReservePx = 0f
        if (cell.extraCourseCount > 0 && b.width >= 14f * dpr) {
            val badgeText = "+${cell.extraCourseCount}"
            val badgeTextSize = 6.6f * dpr
            tertiaryTitlePaint.textSize = badgeTextSize
            val bw = (tertiaryTitlePaint.measureText(badgeText) + 5.2f * dpr)
                .coerceAtMost((b.width - innerPadX * 1.2f).coerceAtLeast(8f))
            val bh = badgeTextSize + 3.2f * dpr
            val bx = b.right - innerPadX * 0.6f - bw
            val by = b.bottom - innerPadY * 0.7f - bh
            tmpRect.set(bx, by, bx + bw, by + bh)
            val br = bh * 0.5f
            blockCanvas.drawRoundRect(tmpRect, br, br, badgePillPaint)
            tertiaryTitlePaint.textAlign = Paint.Align.CENTER
            textCanvas.drawText(
                badgeText,
                bx + bw * 0.5f,
                by + bh * 0.5f + badgeTextSize * 0.34f,
                tertiaryTitlePaint,
            )
            titlePaint.textSize = titleSize
            bottomBadgeReservePx = bw + 2f * dpr
            badgeHeightReservePx = bh + 1.5f * dpr
        }

        titlePaint.textAlign = Paint.Align.LEFT
        subPaint.textAlign = Paint.Align.LEFT

        textCanvas.save()
        textCanvas.clipRect(
            b.left + innerPadX * 0.45f,
            b.top + innerPadY * 0.35f,
            b.right - innerPadX * 0.45f,
            b.bottom - innerPadY * 0.35f,
        )

        val maxFullW = (b.width - innerPadX * 2f).coerceAtLeast(6f)
        val lineH = titleSize * 1.16f
        val bottomReserveH = max(
            badgeHeightReservePx,
            if (b.height >= lineH + subSize + innerPadY * 2f) subSize * 1.2f else 0f,
        )
        val maxTitleLines = ((b.height - innerPadY * 2f - bottomReserveH) / lineH)
            .toInt()
            .coerceIn(1, if (isNarrowLane) 4 else 3)
        val titleLines = wrapTextByWidth(cell.primaryName, titlePaint, maxFullW, maxLines = maxTitleLines)

        var cursorY = b.top + innerPadY + titleSize * 0.90f
        for (line in titleLines) {
            if (cursorY - titleSize * 0.2f > b.bottom - innerPadY * 0.35f - badgeHeightReservePx * 0.6f) break
            textCanvas.drawText(line, b.left + innerPadX, cursorY, titlePaint)
            cursorY += lineH
        }

        val subtitleRaw = if (isNarrowLane) {
            cell.shortTag
        } else {
            when {
                cell.location.isNotEmpty() -> {
                    if (cell.location.startsWith("@")) cell.location else "@${cell.location}"
                }
                cell.weeksSummary.isNotEmpty() -> "${cell.weeksSummary}周"
                else -> ""
            }
        }
        val maxSubW = (maxFullW - bottomBadgeReservePx).coerceAtLeast(0f)
        if (subtitleRaw.isNotEmpty() && maxSubW >= 11f * dpr) {
            val subY = if (isNarrowLane) {
                b.bottom - innerPadY - subSize * 0.15f
            } else {
                cursorY + 1.2f * dpr
            }
            if (subY >= cursorY - lineH * 0.25f && subY + subSize * 0.2f <= b.bottom - innerPadY * 0.25f) {
                val subLine = ellipsizeSingleLine(subtitleRaw, subPaint, maxSubW)
                textCanvas.drawText(subLine, b.left + innerPadX, subY, subPaint)
            }
        }
        textCanvas.restore()
    }

    // 3) 0.25x 双通道高斯吸聚势能场
    val softScale = 0.25f
    val softW = max(32, (safeW * softScale).roundToInt())
    val softH = max(32, (safeH * softScale).roundToInt())
    val softBitmap = Bitmap.createBitmap(softW, softH, Bitmap.Config.ARGB_8888)
    val softCanvas = Canvas(softBitmap)
    softCanvas.drawColor(0xFF000000.toInt())

    val midBlurSigma = max(1.2f, 13f * dpr * softScale)
    val wideBlurSigma = max(2.8f, 34f * dpr * softScale)
    val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFD80000.toInt()
        maskFilter = BlurMaskFilter(midBlurSigma, BlurMaskFilter.Blur.NORMAL)
        xfermode = addXfer
    }
    val widePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF00C800.toInt()
        maskFilter = BlurMaskFilter(wideBlurSigma, BlurMaskFilter.Blur.NORMAL)
        xfermode = addXfer
    }

    val sx = softW.toFloat() / safeW.toFloat()
    val sy = softH.toFloat() / safeH.toFloat()
    tmpRect.set((padX + timeColW) * sx, padY * sy, (safeW - padX) * sx, (padY + headerH) * sy)
    softCanvas.drawRoundRect(tmpRect, 4f, 4f, widePaint)
    softCanvas.drawRoundRect(tmpRect, 4f, 4f, midPaint)

    tmpRect.set(padX * sx, (padY + headerH) * sy, (padX + timeColW) * sx, (safeH - padY) * sy)
    softCanvas.drawRoundRect(tmpRect, 4f, 4f, widePaint)
    softCanvas.drawRoundRect(tmpRect, 4f, 4f, midPaint)

    positionedCells.forEach { cell ->
        val b = cell.boundsInTablePx
        tmpRect.set(b.left * sx, b.top * sy, b.right * sx, b.bottom * sy)
        val cr = outerCornerPx * sx
        softCanvas.drawRoundRect(tmpRect, cr, cr, widePaint)
        softCanvas.drawRoundRect(tmpRect, cr, cr, midPaint)
    }

    val particles = buildCondenseParticles(
        sharpBlockBitmap = sharpBlockBitmap,
        sharpTextBitmap = sharpTextBitmap,
        widthPx = safeW,
        heightPx = safeH,
        dpr = dpr,
    )

    return TimetableCondensationField(
        widthPx = safeW,
        heightPx = safeH,
        sharpBlockBitmap = sharpBlockBitmap,
        sharpTextBitmap = sharpTextBitmap,
        softBitmap = softBitmap,
        cellsWithBounds = positionedCells,
        particles = particles,
    )
}

private fun buildCondenseParticles(
    sharpBlockBitmap: Bitmap,
    sharpTextBitmap: Bitmap,
    widthPx: Int,
    heightPx: Int,
    dpr: Float,
): List<AuroraCondenseParticle> {
    val sampleStep = max(2, (2.2f * dpr).roundToInt())
    val blockStep = max(4, (5.5f * dpr).roundToInt())
    val detailTargets = ArrayList<Offset>(1400)
    val blockTargets = ArrayList<Offset>(600)

    val blockRow = IntArray(widthPx)
    val textRow = IntArray(widthPx)
    var y = 0
    while (y < heightPx) {
        sharpBlockBitmap.getPixels(blockRow, 0, widthPx, 0, y, widthPx, 1)
        sharpTextBitmap.getPixels(textRow, 0, widthPx, 0, y, widthPx, 1)
        var x = 0
        while (x < widthPx) {
            val tArgb = textRow[x]
            val tr = (tArgb ushr 16) and 0xFF
            val tg = (tArgb ushr 8) and 0xFF
            val tb = tArgb and 0xFF
            if (tr > 96 || tg > 96 || tb > 96) {
                detailTargets += Offset(x.toFloat(), y.toFloat())
            } else {
                val bArgb = blockRow[x]
                val br = (bArgb ushr 16) and 0xFF
                val bg = (bArgb ushr 8) and 0xFF
                if ((br > 128 || bg > 128) && (x % blockStep < sampleStep) && (y % blockStep < sampleStep)) {
                    blockTargets += Offset(x.toFloat(), y.toFloat())
                }
            }
            x += sampleStep
        }
        y += sampleStep
    }

    val maxDetail = 760
    val pickedDetails = if (detailTargets.size <= maxDetail) {
        detailTargets
    } else {
        val stride = detailTargets.size.toFloat() / maxDetail.toFloat()
        List(maxDetail) { idx -> detailTargets[(idx * stride).toInt().coerceIn(0, detailTargets.lastIndex)] }
    }
    val maxBlock = 360
    val pickedBlocks = if (blockTargets.size <= maxBlock) {
        blockTargets
    } else {
        val stride = blockTargets.size.toFloat() / maxBlock.toFloat()
        List(maxBlock) { idx -> blockTargets[(idx * stride).toInt().coerceIn(0, blockTargets.lastIndex)] }
    }

    data class TargetPoint(val x: Float, val y: Float, val isDetail: Boolean, val angle: Float)
    val centerX = widthPx * 0.5f
    val centerY = heightPx * 0.5f
    val allTargets = ArrayList<TargetPoint>(pickedDetails.size + pickedBlocks.size)
    pickedDetails.forEach { pt ->
        allTargets += TargetPoint(pt.x, pt.y, true, atan2(pt.y - centerY, pt.x - centerX))
    }
    pickedBlocks.forEach { pt ->
        allTargets += TargetPoint(pt.x, pt.y, false, atan2(pt.y - centerY, pt.x - centerX))
    }
    if (allTargets.isEmpty()) return emptyList()
    allTargets.sortBy { it.angle }

    data class OriginDp(val dxDp: Float, val dyDp: Float, val angle: Float, val distDp: Float)
    val origins = ArrayList<OriginDp>(1600)
    val cellDp = 5.5f
    val maxRadiusDp = 195f
    var dy = -maxRadiusDp
    while (dy <= maxRadiusDp) {
        var dx = -165f
        while (dx <= 165f) {
            val dist = hypot(dx, dy)
            if (dist in 8f..maxRadiusDp) {
                origins += OriginDp(dx, dy, atan2(dy, dx), dist)
            }
            dx += cellDp
        }
        dy += cellDp
    }
    origins.sortWith(compareBy<OriginDp> { it.angle }.thenBy { it.distDp })
    if (origins.isEmpty()) return emptyList()

    return List(allTargets.size) { i ->
        val t = allTargets[i]
        val o = origins[(i.toLong() * origins.size / allTargets.size).toInt().coerceIn(0, origins.lastIndex)]
        val hash = (((i * 2654435761L) and 0xFFFFFFFFL).toFloat() / 4294967295f)
        val side = if (i % 2 == 0) 1f else -1f
        AuroraCondenseParticle(
            originOffsetFromAuraCenterDpX = o.dxDp,
            originOffsetFromAuraCenterDpY = o.dyDp,
            targetInTablePxX = t.x,
            targetInTablePxY = t.y,
            isDetailStroke = t.isDetail,
            seed = hash,
            swirlAmplitudeDp = side * (12f + hash * 24f),
        )
    }
}

private fun wrapTextByWidth(
    text: String,
    paint: Paint,
    maxWidthPx: Float,
    maxLines: Int,
): List<String> {
    if (text.isEmpty() || maxLines <= 0) return emptyList()
    val lines = ArrayList<String>(maxLines)
    var start = 0
    val len = text.length
    while (start < len && lines.size < maxLines) {
        val isLastAllowed = lines.size == maxLines - 1
        val count = paint.breakText(text, start, len, true, maxWidthPx, null)
        if (count <= 0) break
        val end = start + count
        if (isLastAllowed && end < len) {
            lines += ellipsizeSingleLine(text.substring(start), paint, maxWidthPx)
            break
        } else {
            lines += text.substring(start, end)
            start = end
        }
    }
    return lines
}

private fun ellipsizeSingleLine(
    text: String,
    paint: Paint,
    maxWidthPx: Float,
): String {
    if (paint.measureText(text) <= maxWidthPx) return text
    val ellipsis = "…"
    val avail = (maxWidthPx - paint.measureText(ellipsis)).coerceAtLeast(0f)
    val count = paint.breakText(text, 0, text.length, true, avail, null)
    return if (count <= 0) ellipsis else text.substring(0, count) + ellipsis
}
