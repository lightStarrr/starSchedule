package com.star.schedule.feature.importing.ai.domain

import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import com.star.schedule.feature.timetable.domain.CourseRules

/**
 * 预览课表中单条课程与 AI 上一次提交基准之间的关联记录：
 * [baselineIndex] 指向 AI 最近一次 `submit_timetable` 返回的课程下标，手动新增时为 `null`。
 */
data class AiTrackedPreviewCourse(
    val baselineIndex: Int?,
    val course: ImportedCourse,
)

/**
 * 规范化用户在预览底部弹窗中手动编辑后的课程数据。
 */
internal fun normalizeEditedPreviewCourse(raw: ImportedCourse): ImportedCourse {
    val cleanName = raw.name.trim().take(CourseRules.COURSE_NAME_MAX_LENGTH)
    val cleanLocation = raw.location.trim().take(CourseRules.COURSE_LOCATION_MAX_LENGTH)
    val cleanTeacher = raw.teacher.trim().take(CourseRules.COURSE_TEACHER_MAX_LENGTH)
    val cleanDay = raw.dayOfWeek.coerceIn(1, 7)
    val cleanPeriods = raw.periods.filter { it in 1..24 }.distinct().sorted()
    val cleanWeeks = raw.weeks
        .filter { it in CourseRules.MIN_WEEK..CourseRules.MAX_WEEK }
        .distinct()
        .sorted()
    return ImportedCourse(
        name = cleanName,
        location = cleanLocation,
        dayOfWeek = cleanDay,
        periods = cleanPeriods,
        weeks = cleanWeeks,
        teacher = cleanTeacher,
    )
}

/**
 * 当用户在预览页手动修改过课程、随后又通过底部输入框向 AI 发起自然语言修改请求时，
 * 自动对比 [baselinePlan]（AI 上次提交的内容）与 [currentPlan]（用户手动调整后的最新内容），
 * 将用户的手动改动明细与当前最新课表快照一并告知 AI，防止 AI 基于旧状态覆盖用户的手动修改。
 */
internal fun buildPreviewRevisionPromptWithManualEdits(
    userFeedback: String,
    baselinePlan: ImportedTimetablePlan?,
    currentPlan: ImportedTimetablePlan,
    trackedCourses: List<AiTrackedPreviewCourse>,
): String {
    val trimmedFeedback = userFeedback.trim()
    if (baselinePlan == null || baselinePlan == currentPlan) {
        return trimmedFeedback
    }

    val changeLines = ArrayList<String>()

    if (baselinePlan.timetableName != currentPlan.timetableName) {
        changeLines += "- 修改了课表名称：「${baselinePlan.timetableName.orEmpty()}」→「${currentPlan.timetableName.orEmpty()}」"
    }
    if (baselinePlan.startDate != currentPlan.startDate) {
        changeLines += "- 修改了开学日期：「${baselinePlan.startDate.orEmpty()}」→「${currentPlan.startDate.orEmpty()}」"
    }

    val survivingBaselineIndices = trackedCourses.mapNotNullTo(HashSet()) { it.baselineIndex }
    baselinePlan.courses.forEachIndexed { idx, removed ->
        if (idx !in survivingBaselineIndices) {
            changeLines += "- 删除了课程：${formatCourseBrief(removed)}"
        }
    }

    trackedCourses.forEach { tracked ->
        val originIdx = tracked.baselineIndex
        if (originIdx == null) {
            changeLines += "- 新增了课程：${formatCourseBrief(tracked.course)}"
        } else {
            val before = baselinePlan.courses.getOrNull(originIdx)
            val after = tracked.course
            if (before != null && before != after) {
                val diffs = buildCourseFieldDiffs(before, after)
                if (diffs.isNotEmpty()) {
                    val originTag = "${weekdayNameZh(before.dayOfWeek)} 第${CourseRules.formatCompactRanges(before.periods)}节"
                    changeLines += "- 修改了「${before.name}」（原 $originTag）：${diffs.joinToString("；")}"
                }
            }
        }
    }

    if (changeLines.isEmpty()) {
        changeLines += "- 用户在预览界面手动调整了部分课程安排。"
    }

    val snapshotLines = currentPlan.courses.mapIndexed { index, c ->
        val loc = c.location.ifBlank { "无" }
        val teacher = c.teacher.ifBlank { "无" }
        "${index + 1}. 名称=${c.name} | 星期=${c.dayOfWeek}(${weekdayNameZh(c.dayOfWeek)}) | " +
            "节次=${c.periods} | 周次=${CourseRules.formatCompactRanges(c.weeks)}(${c.weeks}) | " +
            "地点=$loc | 教师=$teacher"
    }

    return buildString {
        appendLine("【重要上下文：用户在刚才的预览界面中已经手动修改了以下内容】")
        changeLines.forEach { appendLine(it) }
        appendLine()
        appendLine("【手动修改后的当前最新课程列表（请以此为最新基准，务必保留用户的手动修改）】")
        snapshotLines.forEach { appendLine(it) }
        appendLine()
        appendLine("【用户现在提出的新修改要求】")
        append(trimmedFeedback)
    }
}

private fun buildCourseFieldDiffs(
    before: ImportedCourse,
    after: ImportedCourse,
): List<String> = buildList {
    if (before.name != after.name) {
        add("名称由「${before.name}」改为「${after.name}」")
    }
    if (before.dayOfWeek != after.dayOfWeek) {
        add("星期由${weekdayNameZh(before.dayOfWeek)}改为${weekdayNameZh(after.dayOfWeek)}")
    }
    if (before.periods != after.periods) {
        add(
            "节次由第${CourseRules.formatCompactRanges(before.periods)}节改为" +
                "第${CourseRules.formatCompactRanges(after.periods)}节",
        )
    }
    if (before.weeks != after.weeks) {
        add(
            "周次由${CourseRules.formatCompactRanges(before.weeks)}周改为" +
                "${CourseRules.formatCompactRanges(after.weeks)}周",
        )
    }
    if (before.location != after.location) {
        add("地点由「${before.location.ifBlank { "无" }}」改为「${after.location.ifBlank { "无" }}」")
    }
    if (before.teacher != after.teacher) {
        add("教师由「${before.teacher.ifBlank { "无" }}」改为「${after.teacher.ifBlank { "无" }}」")
    }
}

private fun formatCourseBrief(course: ImportedCourse): String {
    val parts = buildList {
        add("${weekdayNameZh(course.dayOfWeek)} 第${CourseRules.formatCompactRanges(course.periods)}节")
        add("${CourseRules.formatCompactRanges(course.weeks)}周")
        if (course.location.isNotBlank()) add(course.location)
        if (course.teacher.isNotBlank()) add(course.teacher)
    }
    return "「${course.name}」（${parts.joinToString(" · ")}）"
}

private fun weekdayNameZh(dayOfWeek: Int): String = when (dayOfWeek) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    7 -> "周日"
    else -> "周$dayOfWeek"
}
