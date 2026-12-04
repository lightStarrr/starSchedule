package com.star.schedule.feature.importing.ai.domain

import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPreviewManualEditSummaryTest {

    @Test
    fun `buildPreviewRevisionPromptWithManualEdits returns raw feedback when nothing was manually changed`() {
        val baseline = samplePlan()
        val tracked = baseline.courses.mapIndexed { idx, c -> AiTrackedPreviewCourse(idx, c) }

        val prompt = buildPreviewRevisionPromptWithManualEdits(
            userFeedback = "  把周三的课往后顺延一节  ",
            baselinePlan = baseline,
            currentPlan = baseline,
            trackedCourses = tracked,
        )
        assertEquals("把周三的课往后顺延一节", prompt)
    }

    @Test
    fun `buildPreviewRevisionPromptWithManualEdits includes modified and deleted courses plus latest snapshot`() {
        val baseline = samplePlan()
        val editedMath = baseline.courses[0].copy(
            location = "二教105",
            weeks = listOf(1, 3, 5, 7),
        )
        // 修改第 0 门高数，删除第 1 门大学物理
        val tracked = listOf(
            AiTrackedPreviewCourse(baselineIndex = 0, course = editedMath),
        )
        val current = baseline.copy(courses = listOf(editedMath))

        val prompt = buildPreviewRevisionPromptWithManualEdits(
            userFeedback = "再帮我把高数老师改成陈老师",
            baselinePlan = baseline,
            currentPlan = current,
            trackedCourses = tracked,
        )

        assertTrue(prompt.contains("用户在刚才的预览界面中已经手动修改了以下内容"))
        assertTrue(prompt.contains("删除了课程：「大学物理」"))
        assertTrue(prompt.contains("修改了「高等数学A」"))
        assertTrue(prompt.contains("地点由「一教204」改为「二教105」"))
        assertTrue(prompt.contains("周次由1-4周改为1, 3, 5, 7周"))
        assertTrue(prompt.contains("地点=二教105"))
        assertTrue(prompt.endsWith("再帮我把高数老师改成陈老师"))
    }

    private fun samplePlan(): ImportedTimetablePlan = ImportedTimetablePlan(
        timetableName = "2026秋课表",
        startDate = "2026-09-07",
        lessonTimes = listOf(
            ImportedLessonTime(1, "08:00", "08:45"),
            ImportedLessonTime(2, "08:55", "09:40"),
        ),
        courses = listOf(
            ImportedCourse(
                name = "高等数学A",
                location = "一教204",
                dayOfWeek = 1,
                periods = listOf(1, 2),
                weeks = listOf(1, 2, 3, 4),
                teacher = "张老师",
            ),
            ImportedCourse(
                name = "大学物理",
                location = "二教101",
                dayOfWeek = 1,
                periods = listOf(1, 2),
                weeks = listOf(5, 6, 7, 8),
                teacher = "李老师",
            ),
        ),
    )
}
