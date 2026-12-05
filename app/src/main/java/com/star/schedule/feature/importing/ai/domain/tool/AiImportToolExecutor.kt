package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.core.network.ApiJson
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import com.star.schedule.feature.timetable.domain.CourseRules
import com.star.schedule.feature.timetable.domain.LessonTimeRules
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class AiToolExecutionOutcome(
    val toolMessage: AiChatMessage,
    val pendingImages: List<AiRenderedVisualImage> = emptyList(),
    val submittedTimetable: AiRecognizedTimetable? = null,
)

/**
 * 纯 Kotlin AI 工具调用分发与校验执行器。
 */
class AiImportToolExecutor(
    private val toolbox: AiAttachmentToolbox,
    private val templateReader: AiLessonTimeTemplateReader? = null,
    private val userQuestionPrompter: AiUserQuestionPrompter? = null,
) {

    suspend fun execute(toolCall: AiToolCall): AiToolExecutionOutcome {
        val args = parseArgumentsObject(toolCall.function.arguments)
            ?: return errorOutcome(toolCall.id, "工具参数不是合法的 JSON 对象")

        return when (toolCall.function.name) {
            AiImportToolDefinitions.TOOL_READ_DOCUMENT -> executeReadDocument(toolCall.id, args)
            AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES -> executeInspectVisual(toolCall.id, args)
            AiImportToolDefinitions.TOOL_LIST_LESSON_TIME_TEMPLATES -> executeListTemplates(toolCall.id)
            AiImportToolDefinitions.TOOL_GET_LESSON_TIME_TEMPLATE -> executeGetTemplate(toolCall.id, args)
            AiImportToolDefinitions.TOOL_ASK_USER -> executeAskUser(toolCall.id, args)
            AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE -> executeSubmitTimetable(toolCall.id, args)
            else -> errorOutcome(toolCall.id, "未知工具: ${toolCall.function.name}")
        }
    }

    private suspend fun executeReadDocument(
        toolCallId: String,
        args: JsonObject,
    ): AiToolExecutionOutcome {
        val attachmentId = args.string("attachment_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return errorOutcome(toolCallId, "缺少必填参数 attachment_id")
        val sheetName = args.string("sheet_name")?.trim()?.takeIf { it.isNotEmpty() }
        val offsetChars = (args.int("offset_chars") ?: 0).coerceAtLeast(0)
        val maxChars = (args.int("max_chars") ?: AiAttachmentToolbox.DEFAULT_READ_MAX_CHARS)
            .coerceIn(MIN_READ_CHARS, MAX_READ_CHARS)

        return when (val result = toolbox.readDocument(attachmentId, sheetName, offsetChars, maxChars)) {
            is AiReadDocumentResult.Success -> {
                val payload = buildJsonObject {
                    put("ok", true)
                    put("attachment_id", attachmentId)
                    result.sectionTitle?.let { put("section_title", it) }
                    put("content", result.content)
                    put("offset_chars", result.offsetChars)
                    put("returned_chars", result.returnedChars)
                    put("total_chars", result.totalChars)
                    put("has_more", result.hasMore)
                    if (result.availableSheets.isNotEmpty()) {
                        put("available_sheets", JsonArray(result.availableSheets.map(::JsonPrimitive)))
                    }
                    if (result.warnings.isNotEmpty()) {
                        put("warnings", JsonArray(result.warnings.map(::JsonPrimitive)))
                    }
                }
                toolOutcome(toolCallId, payload)
            }

            is AiReadDocumentResult.Error -> errorOutcome(toolCallId, result.message)
        }
    }

    private suspend fun executeInspectVisual(
        toolCallId: String,
        args: JsonObject,
    ): AiToolExecutionOutcome {
        val attachmentId = args.string("attachment_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return errorOutcome(toolCallId, "缺少必填参数 attachment_id")

        val pages = args["pages"]?.let { element ->
            val arr = element as? JsonArray
                ?: return errorOutcome(toolCallId, "pages 必须是整数数组")
            if (arr.isEmpty() || arr.size > MAX_VISUAL_PAGES_PER_CALL) {
                return errorOutcome(toolCallId, "pages 数量需在 1-$MAX_VISUAL_PAGES_PER_CALL 之间")
            }
            arr.map { item ->
                val page = (item as? JsonPrimitive)?.intOrNull
                if (page == null || page < 1) {
                    return errorOutcome(toolCallId, "pages 中的页码必须是大于等于 1 的整数")
                }
                page
            }
        }

        val cropBox = args["crop_box"]?.let { element ->
            val obj = element as? JsonObject
                ?: return errorOutcome(toolCallId, "crop_box 必须是包含 x, y, width, height 的对象")
            parseAiNormalizedCropBox(obj) ?: return errorOutcome(
                toolCallId,
                "crop_box 无效：x/y 需在 [0,1]，width/height 需 >= $MIN_VISUAL_CROP_SIZE 且不越界",
            )
        }

        return when (val result = toolbox.renderVisualPages(attachmentId, pages, cropBox)) {
            is AiRenderVisualResult.Success -> {
                val payload = buildJsonObject {
                    put("ok", true)
                    put("status", "attached_in_next_user_message")
                    put("attachment_id", attachmentId)
                    put("count", result.images.size)
                    put("labels", JsonArray(result.images.map { JsonPrimitive(it.label) }))
                    result.note?.let { put("note", it) }
                }
                AiToolExecutionOutcome(
                    toolMessage = AiChatMessage(
                        role = AiChatRole.Tool,
                        content = payload.toString(),
                        toolCallId = toolCallId,
                    ),
                    pendingImages = result.images,
                )
            }

            is AiRenderVisualResult.Error -> errorOutcome(toolCallId, result.message)
        }
    }

    private suspend fun executeListTemplates(toolCallId: String): AiToolExecutionOutcome {
        val templates = templateReader?.listTemplates().orEmpty()
        val payload = buildJsonObject {
            put("ok", true)
            put(
                "templates",
                buildJsonArray {
                    for (template in templates) {
                        add(
                            buildJsonObject {
                                put("template_id", template.id)
                                put("name", template.name)
                                put("period_count", template.periodCount)
                                if (template.firstStartTime != null && template.lastEndTime != null) {
                                    put("time_span", "${template.firstStartTime}-${template.lastEndTime}")
                                }
                            },
                        )
                    }
                },
            )
        }
        return toolOutcome(toolCallId, payload)
    }

    private suspend fun executeGetTemplate(
        toolCallId: String,
        args: JsonObject,
    ): AiToolExecutionOutcome {
        val templateId = args.long("template_id")
        val templateName = args.string("template_name")?.trim()?.takeIf { it.isNotEmpty() }
        if (templateId == null && templateName == null) {
            return errorOutcome(toolCallId, "请至少提供 template_id 或 template_name")
        }
        val reader = templateReader
            ?: return errorOutcome(toolCallId, "当前会话未配置作息时间模板读取能力")
        val detail = reader.getTemplate(templateId = templateId, templateName = templateName)
            ?: return errorOutcome(toolCallId, "未找到对应的作息时间模板")

        val payload = buildJsonObject {
            put("ok", true)
            put("template_id", detail.id)
            put("name", detail.name)
            put(
                "lesson_times",
                buildJsonArray {
                    for (item in detail.lessonTimes) {
                        add(
                            buildJsonObject {
                                put("period", item.period)
                                put("start_time", item.startTime)
                                put("end_time", item.endTime)
                            },
                        )
                    }
                },
            )
        }
        return toolOutcome(toolCallId, payload)
    }

    private suspend fun executeAskUser(
        toolCallId: String,
        args: JsonObject,
    ): AiToolExecutionOutcome {
        val question = args.string("question")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return errorOutcome(toolCallId, "缺少必填参数 question")
        val prompter = userQuestionPrompter
            ?: return errorOutcome(toolCallId, "当前会话未配置向用户提问能力")

        val options = (args["options"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?.take(MAX_ASK_USER_OPTIONS)
            .orEmpty()
        val allowMultiple = (args["allow_multiple"] as? JsonPrimitive)?.booleanOrNull ?: false

        val answer = prompter.ask(
            AiAskUserRequest(
                question = question,
                options = options,
                allowMultiple = allowMultiple,
            ),
        )
        val payload = buildJsonObject {
            put("ok", true)
            put("answer", answer)
        }
        return toolOutcome(toolCallId, payload)
    }

    private fun executeSubmitTimetable(
        toolCallId: String,
        args: JsonObject,
    ): AiToolExecutionOutcome {
        val errors = ArrayList<String>()

        val timetableName = args.string("timetable_name")?.trim()?.takeIf { it.isNotEmpty() }
        val startDate = args.string("start_date")?.trim()?.takeIf { it.isNotEmpty() }?.also { raw ->
            if (runCatching { LocalDate.parse(raw) }.isFailure) {
                errors += "start_date「$raw」格式无效，必须为合法的 yyyy-MM-dd 日期"
            }
        }

        val lessonTimes = parseAndValidateLessonTimes(args["lesson_times"], errors)
        val courses = parseAndValidateCourses(args["courses"], errors)
        validateLessonTimesCoverage(lessonTimes, courses, errors)
        val warnings = (args["warnings"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()

        if (errors.isNotEmpty()) {
            val errPayload = buildJsonObject {
                put("ok", false)
                put("errors", JsonArray(errors.take(MAX_VALIDATION_ERRORS).map(::JsonPrimitive)))
            }
            return toolOutcome(toolCallId, errPayload)
        }

        val plan = ImportedTimetablePlan(
            timetableName = timetableName,
            startDate = startDate,
            lessonTimes = lessonTimes,
            courses = courses,
        )
        val okPayload = buildJsonObject {
            put("ok", true)
            put("accepted", true)
            put("course_count", courses.size)
            put("lesson_time_count", lessonTimes.size)
        }
        return AiToolExecutionOutcome(
            toolMessage = AiChatMessage(
                role = AiChatRole.Tool,
                content = okPayload.toString(),
                toolCallId = toolCallId,
            ),
            submittedTimetable = AiRecognizedTimetable(
                plan = plan,
                warnings = warnings,
            ),
        )
    }

    private fun parseAndValidateLessonTimes(
        element: kotlinx.serialization.json.JsonElement?,
        errors: MutableList<String>,
    ): List<ImportedLessonTime> {
        val array = element as? JsonArray ?: run {
            errors += "lesson_times 为必填项，必须是非空数组；若材料未提供上下课时间且未使用模板，请先通过 ask_user 让用户告知各节次时间"
            return emptyList()
        }
        if (array.isEmpty()) {
            errors += "lesson_times 不能为空，必须提供各节次上下课时间；请先通过 ask_user 让用户告知时间或选择模板"
            return emptyList()
        }

        val result = ArrayList<ImportedLessonTime>(array.size)
        val seenPeriods = HashSet<Int>()
        val spans = ArrayList<IntRange>()

        array.forEachIndexed { idx, item ->
            val obj = item as? JsonObject ?: run {
                errors += "lesson_times[$idx] 必须是对象"
                return@forEachIndexed
            }
            val period = obj.int("period")
            val rawStart = obj.string("start_time").orEmpty()
            val rawEnd = obj.string("end_time").orEmpty()

            if (period == null || period !in 1..MAX_PERIOD) {
                errors += "lesson_times[$idx].period 必须在 1-$MAX_PERIOD 之间"
                return@forEachIndexed
            }
            if (!seenPeriods.add(period)) {
                errors += "lesson_times 中第 $period 节重复定义"
                return@forEachIndexed
            }
            val startMin = LessonTimeRules.parseMinutes(rawStart)
            val endMin = LessonTimeRules.parseMinutes(rawEnd)
            if (startMin == null || endMin == null) {
                errors += "第 $period 节的起止时间格式无效（需为 HH:mm）"
                return@forEachIndexed
            }
            if (startMin >= endMin) {
                errors += "第 $period 节的结束时间必须晚于开始时间"
                return@forEachIndexed
            }
            if (LessonTimeRules.overlaps(startMin, endMin, spans)) {
                errors += "第 $period 节的时间与其他节次发生重叠"
                return@forEachIndexed
            }
            spans += startMin..endMin
            result += ImportedLessonTime(
                period = period,
                startTime = LessonTimeRules.formatMinutes(startMin),
                endTime = LessonTimeRules.formatMinutes(endMin),
            )
        }
        val sorted = result.sortedBy { it.period }
        sorted.zipWithNext().forEach { (prev, curr) ->
            val prevStart = LessonTimeRules.parseMinutes(prev.startTime) ?: return@forEach
            val currStart = LessonTimeRules.parseMinutes(curr.startTime) ?: return@forEach
            if (prevStart >= currStart) {
                errors += "lesson_times 中第 ${curr.period} 节的开始时间必须晚于第 ${prev.period} 节，请按时间先后顺序编号"
            }
        }
        return sorted
    }

    private fun validateLessonTimesCoverage(
        lessonTimes: List<ImportedLessonTime>,
        courses: List<ImportedCourse>,
        errors: MutableList<String>,
    ) {
        if (lessonTimes.isEmpty()) return
        val maxCoursePeriod = courses.flatMap { it.periods }.maxOrNull() ?: 0
        val maxRequiredPeriod = maxOf(maxCoursePeriod, lessonTimes.maxOf { it.period })
        val providedPeriods = lessonTimes.map { it.period }.toSet()
        val missingPeriods = (1..maxRequiredPeriod).filter { it !in providedPeriods }
        if (missingPeriods.isEmpty()) return

        if (maxCoursePeriod > 0 && missingPeriods.any { it <= maxCoursePeriod }) {
            errors += "lesson_times 缺少第 ${missingPeriods.joinToString("、")} 节的时间" +
                "（需连续提供第 1 至第 $maxRequiredPeriod 节；课程最高用到第 $maxCoursePeriod 节，缺失请通过 ask_user 向用户确认）"
        } else {
            errors += "lesson_times 节次编号不连续，缺少第 ${missingPeriods.joinToString("、")} 节（需从第 1 节连续编号）"
        }
    }

    private fun parseAndValidateCourses(
        element: kotlinx.serialization.json.JsonElement?,
        errors: MutableList<String>,
    ): List<ImportedCourse> {
        val array = element as? JsonArray ?: run {
            errors += "courses 必须是非空数组"
            return emptyList()
        }
        if (array.isEmpty()) {
            errors += "courses 不能为空，若未识别出课程请说明原因而非提交空课表"
            return emptyList()
        }

        val result = ArrayList<ImportedCourse>(array.size)
        array.forEachIndexed { idx, item ->
            val obj = item as? JsonObject ?: run {
                errors += "courses[$idx] 必须是对象"
                return@forEachIndexed
            }
            val name = obj.string("name")?.trim().orEmpty()
            val teacher = obj.string("teacher")?.trim().orEmpty()
            val location = obj.string("location")?.trim().orEmpty()
            val dayOfWeek = obj.int("day_of_week")
            val rawPeriods = (obj["periods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            val rawWeeks = (obj["weeks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }

            if (name.isEmpty()) {
                errors += "courses[$idx].name 不能为空"
            } else if (name.length > CourseRules.COURSE_NAME_MAX_LENGTH) {
                errors += "courses[$idx].name「$name」超过 ${CourseRules.COURSE_NAME_MAX_LENGTH} 字符"
            }
            if (teacher.length > CourseRules.COURSE_TEACHER_MAX_LENGTH) {
                errors += "courses[$idx].teacher 超过 ${CourseRules.COURSE_TEACHER_MAX_LENGTH} 字符"
            }
            if (location.length > CourseRules.COURSE_LOCATION_MAX_LENGTH) {
                errors += "courses[$idx].location 超过 ${CourseRules.COURSE_LOCATION_MAX_LENGTH} 字符"
            }
            if (dayOfWeek == null || dayOfWeek !in CourseRules.DAY_OF_WEEK_RANGE) {
                errors += "courses[$idx].day_of_week 必须在 1-7 之间"
            }
            val periods = rawPeriods.orEmpty().distinct().sorted()
            if (periods.isEmpty() || periods.any { it < 1 || it > MAX_PERIOD }) {
                errors += "courses[$idx].periods 不能为空且每节必须在 1-$MAX_PERIOD 之间"
            }
            val weeks = rawWeeks.orEmpty().distinct().sorted()
            if (weeks.isEmpty() || weeks.any { it !in CourseRules.MIN_WEEK..CourseRules.MAX_WEEK }) {
                errors += "courses[$idx].weeks 不能为空且周次必须在 ${CourseRules.MIN_WEEK}-${CourseRules.MAX_WEEK} 之间"
            }

            if (errors.isEmpty() && dayOfWeek != null) {
                result += ImportedCourse(
                    name = name,
                    location = location,
                    dayOfWeek = dayOfWeek,
                    periods = periods,
                    weeks = weeks,
                    teacher = teacher,
                )
            }
        }
        return deduplicateAndMergeCourses(result)
    }

    /**
     * 对同名、同星期、同节次、同地点、同教师的重复课程条目自动合并周次并去重，
     * 防止教务课表中跨多个「大节」行重复填写同一条课程串时生成双份重复记录。
     */
    private fun deduplicateAndMergeCourses(courses: List<ImportedCourse>): List<ImportedCourse> {
        if (courses.size <= 1) return courses
        data class CourseIdentityKey(
            val name: String,
            val dayOfWeek: Int,
            val periods: List<Int>,
            val location: String,
            val teacher: String,
        )
        val merged = LinkedHashMap<CourseIdentityKey, ImportedCourse>(courses.size)
        for (course in courses) {
            val key = CourseIdentityKey(
                name = course.name,
                dayOfWeek = course.dayOfWeek,
                periods = course.periods,
                location = course.location,
                teacher = course.teacher,
            )
            val existing = merged[key]
            if (existing == null) {
                merged[key] = course
            } else {
                merged[key] = existing.copy(
                    weeks = (existing.weeks + course.weeks).distinct().sorted(),
                )
            }
        }
        return merged.values.toList()
    }

    private fun parseArgumentsObject(raw: String): JsonObject? =
        runCatching {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) JsonObject(emptyMap()) else ApiJson.parseToJsonElement(trimmed) as? JsonObject
        }.getOrNull()

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun errorOutcome(toolCallId: String, message: String): AiToolExecutionOutcome =
        toolOutcome(
            toolCallId = toolCallId,
            payload = buildJsonObject {
                put("ok", false)
                put("error", message)
            },
        )

    private fun toolOutcome(toolCallId: String, payload: JsonObject): AiToolExecutionOutcome =
        AiToolExecutionOutcome(
            toolMessage = AiChatMessage(
                role = AiChatRole.Tool,
                content = payload.toString(),
                toolCallId = toolCallId,
            ),
        )

    companion object {
        private const val MIN_READ_CHARS = 500
        private const val MAX_READ_CHARS = 24_000
        private const val MAX_VISUAL_PAGES_PER_CALL = 5
        private const val MAX_PERIOD = 24
        private const val MAX_VALIDATION_ERRORS = 12
        private const val MAX_ASK_USER_OPTIONS = 8
    }
}
