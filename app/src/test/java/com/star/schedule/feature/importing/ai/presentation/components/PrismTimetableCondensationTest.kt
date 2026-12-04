package com.star.schedule.feature.importing.ai.presentation.components

import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import org.junit.Assert.assertEquals
import org.junit.Test

class PrismTimetableCondensationTest {

    @Test
    fun `formatWeeksCompact and formatShortWeekTag format contiguous, odd, even and segmented weeks`() {
        assertEquals("1-16", formatWeeksCompact((1..16).toList()))
        assertEquals("1-15单", formatWeeksCompact((1..15 step 2).toList()))
        assertEquals("2-16双", formatWeeksCompact((2..16 step 2).toList()))
        assertEquals("1-4,6,8-10", formatWeeksCompact(listOf(1, 2, 3, 4, 6, 8, 9, 10)))

        assertEquals("单周", formatShortWeekTag((1..15 step 2).toList()))
        assertEquals("双周", formatShortWeekTag((2..16 step 2).toList()))
        assertEquals("1-8周", formatShortWeekTag((1..8).toList()))
    }

    @Test
    fun `buildPreviewTimetableSpec places equal-span multi-course slot side-by-side up to 2 lanes with overflow badge`() {
        val plan = ImportedTimetablePlan(
            timetableName = "2026秋课表",
            startDate = "2026-09-07",
            lessonTimes = (1..8).map { p ->
                ImportedLessonTime(period = p, startTime = "08:00", endTime = "08:45")
            },
            courses = listOf(
                ImportedCourse(
                    name = "高等数学A",
                    location = "一教204",
                    dayOfWeek = 1,
                    periods = listOf(1, 2, 5, 6),
                    weeks = (1..15 step 2).toList(),
                    teacher = "张老师",
                ),
                ImportedCourse(
                    name = "大学物理",
                    location = "二教101",
                    dayOfWeek = 1,
                    periods = listOf(1, 2),
                    weeks = (2..16 step 2).toList(),
                    teacher = "李老师",
                ),
                ImportedCourse(
                    name = "工程制图",
                    location = "三教302",
                    dayOfWeek = 1,
                    periods = listOf(1, 2),
                    weeks = listOf(4, 8, 12, 16),
                    teacher = "赵老师",
                ),
                ImportedCourse(
                    name = "周末选修",
                    location = "线上",
                    dayOfWeek = 6,
                    periods = listOf(3, 4),
                    weeks = (1..8).toList(),
                    teacher = "",
                ),
            ),
        )

        val spec = buildPreviewTimetableSpec(plan)
        assertEquals((1..7).toList(), spec.visibleDays)
        assertEquals(4, spec.cells.size)

        val morningCells = spec.cells.filter { it.dayOfWeek == 1 && it.startPeriod == 1 }
        assertEquals(2, morningCells.size)

        val leftLane = morningCells.single { it.laneIndex == 0 }
        assertEquals(PreviewCellShapeKind.ParallelLane, leftLane.shapeKind)
        assertEquals(2, leftLane.laneCount)
        assertEquals("高等数学A", leftLane.primaryName)
        assertEquals(PreviewCellTone.Primary, leftLane.tone)
        assertEquals("单周", leftLane.shortTag)
        assertEquals(0, leftLane.extraCourseCount)

        val rightLane = morningCells.single { it.laneIndex == 1 }
        assertEquals(PreviewCellShapeKind.ParallelLane, rightLane.shapeKind)
        assertEquals(2, rightLane.laneCount)
        assertEquals("大学物理", rightLane.primaryName)
        assertEquals(PreviewCellTone.Tertiary, rightLane.tone)
        assertEquals("双周", rightLane.shortTag)
        assertEquals(1, rightLane.extraCourseCount)
        assertEquals(2, rightLane.courses.size)

        // 点击左列或右列时，底部弹窗均可解析出该冲突时段内的全部 3 门独立课程（点选列排最前）
        val resolvedFromLeft = resolveClusterCoursesForCell(leftLane, spec.cells)
        assertEquals(listOf(0, 1, 2), resolvedFromLeft.map { it.indexInPlan })
        val resolvedFromRight = resolveClusterCoursesForCell(rightLane, spec.cells)
        assertEquals(listOf(1, 2, 0), resolvedFromRight.map { it.indexInPlan })

        val splitAfternoon = spec.cells.single { it.dayOfWeek == 1 && it.startPeriod == 5 }
        assertEquals(PreviewCellShapeKind.Single, splitAfternoon.shapeKind)
        assertEquals(5, splitAfternoon.startPeriod)
        assertEquals(6, splitAfternoon.endPeriod)
    }

    @Test
    fun `buildPreviewTimetableSpec places unequal-span wrapped courses into parallel time-axis lanes`() {
        val plan = ImportedTimetablePlan(
            timetableName = "长短课跨节包裹测试",
            startDate = "2026-09-07",
            lessonTimes = (1..8).map { p ->
                ImportedLessonTime(period = p, startTime = "08:00", endTime = "08:45")
            },
            courses = listOf(
                // 周二：中段被完全包裹（3-4节 短课 被 2-5节 综合实验 包在中间）
                ImportedCourse(
                    name = "综合工程训练",
                    location = "实训楼",
                    dayOfWeek = 2,
                    periods = listOf(2, 3, 4, 5),
                    weeks = (9..16).toList(),
                    teacher = "刘老师",
                ),
                ImportedCourse(
                    name = "算法设计",
                    location = "计科201",
                    dayOfWeek = 2,
                    periods = listOf(3, 4),
                    weeks = (1..8).toList(),
                    teacher = "陈老师",
                ),
                // 周四：一长挑两短（5-6节 + 7-8节 两门短课 vs 5-8节 长大课）
                ImportedCourse(
                    name = "软件工程实训",
                    location = "机房A",
                    dayOfWeek = 4,
                    periods = listOf(5, 6, 7, 8),
                    weeks = (9..16).toList(),
                    teacher = "周老师",
                ),
                ImportedCourse(
                    name = "概率论",
                    location = "一教102",
                    dayOfWeek = 4,
                    periods = listOf(5, 6),
                    weeks = (1..8).toList(),
                    teacher = "吴老师",
                ),
                ImportedCourse(
                    name = "形势与政策",
                    location = "大礼堂",
                    dayOfWeek = 4,
                    periods = listOf(7, 8),
                    weeks = listOf(2, 4, 6, 8),
                    teacher = "孙老师",
                ),
            ),
        )

        val spec = buildPreviewTimetableSpec(plan)
        assertEquals((1..5).toList(), spec.visibleDays)

        // 周二：左轨（Lane 0, Primary）放短课 3-4节，右轨（Lane 1, Tertiary）放长课 2-5节
        val tueCells = spec.cells.filter { it.dayOfWeek == 2 }
        assertEquals(2, tueCells.size)
        val tueShort = tueCells.single { it.laneIndex == 0 }
        val tueLong = tueCells.single { it.laneIndex == 1 }
        assertEquals(PreviewCellShapeKind.ParallelLane, tueShort.shapeKind)
        assertEquals(PreviewCellTone.Primary, tueShort.tone)
        assertEquals("算法设计", tueShort.primaryName)
        assertEquals(3, tueShort.startPeriod)
        assertEquals(4, tueShort.endPeriod)
        assertEquals("3-4节", tueShort.shortTag)

        assertEquals(PreviewCellShapeKind.ParallelLane, tueLong.shapeKind)
        assertEquals(PreviewCellTone.Tertiary, tueLong.tone)
        assertEquals("综合工程训练", tueLong.primaryName)
        assertEquals(2, tueLong.startPeriod)
        assertEquals(5, tueLong.endPeriod)
        assertEquals("2-5节", tueLong.shortTag)

        // 周四：连通冲突簇把两门短课（5-6节、7-8节）排入左轨，5-8节 长课独立排入右轨
        val thuCells = spec.cells.filter { it.dayOfWeek == 4 }
        assertEquals(3, thuCells.size)
        val thuLeft = thuCells.filter { it.laneIndex == 0 }.sortedBy { it.startPeriod }
        val thuRight = thuCells.single { it.laneIndex == 1 }
        assertEquals(listOf("概率论", "形势与政策"), thuLeft.map { it.primaryName })
        assertEquals(listOf(5 to 6, 7 to 8), thuLeft.map { it.startPeriod to it.endPeriod })
        assertEquals("软件工程实训", thuRight.primaryName)
        assertEquals(5 to 8, thuRight.startPeriod to thuRight.endPeriod)
        assertEquals(PreviewCellTone.Tertiary, thuRight.tone)
    }
}
