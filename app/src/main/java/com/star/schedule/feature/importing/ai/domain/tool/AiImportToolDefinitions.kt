package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.feature.ai.domain.AiTool
import com.star.schedule.feature.ai.domain.AiToolFunction
import com.star.schedule.feature.timetable.domain.CourseRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 供 AI 课表识别使用的 OpenAI 兼容工具定义。
 */
object AiImportToolDefinitions {
    const val TOOL_READ_DOCUMENT = "read_document"
    const val TOOL_INSPECT_VISUAL_PAGES = "inspect_visual_pages"
    const val TOOL_LIST_LESSON_TIME_TEMPLATES = "list_lesson_time_templates"
    const val TOOL_GET_LESSON_TIME_TEMPLATE = "get_lesson_time_template"
    const val TOOL_ASK_USER = "ask_user"
    const val TOOL_SUBMIT_TIMETABLE = "submit_timetable"

    fun buildTools(
        includeVisualTool: Boolean,
        includeTemplateTool: Boolean = true,
        includeAskUserTool: Boolean = true,
        includeSubmitTool: Boolean = true,
    ): List<AiTool> = buildList {
        add(readDocumentTool())
        if (includeVisualTool) {
            add(inspectVisualPagesTool())
        }
        if (includeTemplateTool) {
            add(listLessonTimeTemplatesTool())
            add(getLessonTimeTemplateTool())
        }
        if (includeAskUserTool) {
            add(askUserTool())
        }
        if (includeSubmitTool) {
            add(submitTimetableTool())
        }
    }

    private fun readDocumentTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_READ_DOCUMENT,
            description = "读取文档或表格附件内容。Excel/Word/CSV/HTML 表格会以保留 rowspan/colspan 的精简 HTML table 返回；支持指定 sheet_name 与分段读取。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("attachment_id") {
                        put("type", "string")
                        put("description", "附件标识，例如 att_1")
                    }
                    putJsonObject("sheet_name") {
                        put("type", "string")
                        put("description", "可选。读取多工作表 Excel 时指定工作表名称")
                    }
                    putJsonObject("offset_chars") {
                        put("type", "integer")
                        put("description", "可选，从第几个字符开始分段读取，默认 0")
                    }
                    putJsonObject("max_chars") {
                        put("type", "integer")
                        put("description", "可选，本次最多返回字符数（500-24000），默认 12000")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("attachment_id"))))
            },
        ),
    )

    private fun inspectVisualPagesTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_INSPECT_VISUAL_PAGES,
            description = "按需渲染 PDF 指定页为高清图片，或对已有照片进行局部归一化矩形放大裁切。调用后图片将在下一条 user 消息中提供。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("attachment_id") {
                        put("type", "string")
                        put("description", "PDF 或照片附件标识，例如 att_1")
                    }
                    putJsonObject("pages") {
                        put("type", "array")
                        put("description", "可选。查看 PDF 时指定 1-based 页码列表，单次最多 5 页；不传默认第 1 页")
                        putJsonObject("items") {
                            put("type", "integer")
                        }
                    }
                    putJsonObject("crop_box") {
                        put("type", "object")
                        put("description", "可选。局部放大裁切的归一化区域（坐标均在 0-1 之间，原点为左上角）")
                        putJsonObject("properties") {
                            putJsonObject("x") { put("type", "number") }
                            putJsonObject("y") { put("type", "number") }
                            putJsonObject("width") { put("type", "number") }
                            putJsonObject("height") { put("type", "number") }
                        }
                        put(
                            "required",
                            JsonArray(listOf("x", "y", "width", "height").map(::JsonPrimitive)),
                        )
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("attachment_id"))))
            },
        ),
    )

    private fun listLessonTimeTemplatesTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_LIST_LESSON_TIME_TEMPLATES,
            description = "获取用户本机已保存的节次时间模板列表（仅包含模板 ID、名称、节数与时间范围）。当附件未提供上下课时间时可用它先了解有哪些模板，再向用户询问是否使用及使用哪一个。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            },
        ),
    )

    private fun getLessonTimeTemplateTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_GET_LESSON_TIME_TEMPLATE,
            description = "获取指定节次时间模板的完整每节课上下课时间明细。请先通过 ask_user 确认用户同意使用并选定某个模板后再调用。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("template_id") {
                        put("type", "integer")
                        put("description", "可选，从 list_lesson_time_templates 获取的模板 ID")
                    }
                    putJsonObject("template_name") {
                        put("type", "string")
                        put("description", "可选，模板名称，当未传 template_id 时用于匹配")
                    }
                }
            },
        ),
    )

    private fun askUserTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_ASK_USER,
            description = "向用户提出简短明确的问题以补全关键缺失信息或澄清歧义（如材料中无法确认周次/节次/课表归属，或材料中未找到课程信息）。一次聚焦核心问题即可，不要为了教师或地点等非关键字段频繁打扰。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("question") {
                        put("type", "string")
                        put("description", "向用户展示的清晰、简短问题")
                    }
                    putJsonObject("options") {
                        put("type", "array")
                        put("description", "可选，2-6 个快捷建议选项，便于用户一键回复")
                        putJsonObject("items") { put("type", "string") }
                    }
                    putJsonObject("allow_multiple") {
                        put("type", "boolean")
                        put("description", "可选，是否允许用户多选，默认 false")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("question"))))
            },
        ),
    )

    private fun submitTimetableTool() = AiTool(
        function = AiToolFunction(
            name = TOOL_SUBMIT_TIMETABLE,
            description = "提交最终识别出的结构化课表。若参数不合法，工具会返回具体错误列表以便修正并重新提交。",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("timetable_name") {
                        put("type", "string")
                        put("description", "建议的新课表名称，例如 2026春课表")
                    }
                    putJsonObject("start_date") {
                        put("type", "string")
                        put("description", "可选，学期第一周周一日期，格式 yyyy-MM-dd")
                    }
                    putJsonObject("lesson_times") {
                        put("type", "array")
                        put("description", "必填，完整的每节课上下课时间表，需按节次顺序连续覆盖从第 1 节到课程最高节次的全部节次")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("period") {
                                    put("type", "integer")
                                    put("description", "第几节，正整数")
                                }
                                putJsonObject("start_time") {
                                    put("type", "string")
                                    put("description", "开始时间 HH:mm")
                                }
                                putJsonObject("end_time") {
                                    put("type", "string")
                                    put("description", "结束时间 HH:mm")
                                }
                            }
                            put(
                                "required",
                                JsonArray(listOf("period", "start_time", "end_time").map(::JsonPrimitive)),
                            )
                        }
                    }
                    putJsonObject("courses") {
                        put("type", "array")
                        put("description", "识别到的全部课程排课条目")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("name") {
                                    put("type", "string")
                                    put("description", "课程名称")
                                }
                                putJsonObject("teacher") {
                                    put("type", "string")
                                    put("description", "任课教师，无则为空串")
                                }
                                putJsonObject("location") {
                                    put("type", "string")
                                    put("description", "上课地点，无则为空串")
                                }
                                putJsonObject("day_of_week") {
                                    put("type", "integer")
                                    put("description", "星期几，1=周一 到 7=周日")
                                }
                                putJsonObject("periods") {
                                    put("type", "array")
                                    put("description", "上课节次数组，例如 [1, 2]")
                                    putJsonObject("items") { put("type", "integer") }
                                }
                                putJsonObject("weeks") {
                                    put("type", "array")
                                    put("description", "上课周次数组，范围 ${CourseRules.MIN_WEEK}-${CourseRules.MAX_WEEK}")
                                    putJsonObject("items") { put("type", "integer") }
                                }
                            }
                            put(
                                "required",
                                JsonArray(
                                    listOf("name", "day_of_week", "periods", "weeks").map(::JsonPrimitive),
                                ),
                            )
                        }
                    }
                    putJsonObject("warnings") {
                        put("type", "array")
                        put("description", "可选，需要提醒用户在导入前人工确认的模糊或存疑项说明")
                        putJsonObject("items") { put("type", "string") }
                    }
                }
                put("required", JsonArray(listOf("lesson_times", "courses").map(::JsonPrimitive)))
            },
        ),
    )
}
