package com.star.schedule.feature.ai.domain

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatRequestValidatorTest {

    @Test
    fun `accepts valid request including multi-turn tool calls`() {
        val tool = sampleTool("get_schedule")
        val request = AiChatRequest(
            messages = listOf(
                AiChatMessage(AiChatRole.System, "你是星课表助手"),
                AiChatMessage(AiChatRole.User, "帮我查一下周三有什么课"),
                AiChatMessage(
                    role = AiChatRole.Assistant,
                    content = "",
                    reasoningContent = "需要调用课表查询工具",
                    toolCalls = listOf(
                        AiToolCall(
                            id = "call_001",
                            function = AiToolCallFunction("get_schedule", """{"weekday":3}"""),
                            extraContent = buildJsonObject { put("thought_signature", "sig") },
                        ),
                    ),
                ),
                AiChatMessage(
                    role = AiChatRole.Tool,
                    content = "",
                    toolCallId = "call_001",
                ),
            ),
            topP = 0.8,
            stop = listOf("END", "STOP"),
            tools = listOf(tool),
            toolChoice = AiToolChoice.Function("get_schedule"),
            parallelToolCalls = true,
        )

        assertNull(AiChatRequestValidator.validate(request))
    }

    @Test
    fun `rejects empty messages and over 100 messages`() {
        val emptyError = AiChatRequestValidator.validate(AiChatRequest(messages = emptyList()))
        assertTrue(emptyError is AiChatError.InvalidRequest)

        val tooMany = List(AiChatRequestValidator.MAX_MESSAGES + 1) {
            AiChatMessage(AiChatRole.User, "hi")
        }
        val countError = AiChatRequestValidator.validate(AiChatRequest(messages = tooMany))
        assertTrue(countError is AiChatError.InvalidRequest)
    }

    @Test
    fun `validates role-specific fields for system, user, assistant and tool`() {
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, "   \n\t "))),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(
                        AiChatMessage(
                            role = AiChatRole.User,
                            content = "hi",
                            toolCallId = "call_1",
                        ),
                    ),
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(role = AiChatRole.Assistant, content = "  ")),
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(
                        AiChatMessage(
                            role = AiChatRole.Assistant,
                            content = "",
                            toolCalls = listOf(
                                AiToolCall(
                                    id = "",
                                    function = AiToolCallFunction("fn", "{}"),
                                ),
                            ),
                        ),
                    ),
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(
                        AiChatMessage(role = AiChatRole.Tool, content = "ok", toolCallId = null),
                    ),
                ),
            ) is AiChatError.InvalidRequest,
        )
    }

    @Test
    fun `validates tools, toolChoice and parallelToolCalls constraints`() {
        val tooManyTools = List(AiChatRequestValidator.MAX_TOOLS + 1) { idx ->
            sampleTool("tool_$idx")
        }
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    tools = tooManyTools,
                ),
            ) is AiChatError.InvalidRequest,
        )

        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    tools = listOf(sampleTool("dup"), sampleTool("dup")),
                ),
            ) is AiChatError.InvalidRequest,
        )

        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    tools = listOf(sampleTool("a".repeat(AiChatRequestValidator.MAX_TOOL_NAME_BYTES + 1))),
                ),
            ) is AiChatError.InvalidRequest,
        )

        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    tools = listOf(AiTool(AiToolFunction("fn"), type = "custom")),
                ),
            ) is AiChatError.InvalidRequest,
        )

        // 未提供 tools 时仅允许 toolChoice = None，且禁止 parallelToolCalls
        assertNull(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    toolChoice = AiToolChoice.None,
                ),
            ),
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    toolChoice = AiToolChoice.Auto,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    tools = listOf(sampleTool("get_schedule")),
                    toolChoice = AiToolChoice.Function("missing_fn"),
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    parallelToolCalls = false,
                ),
            ) is AiChatError.InvalidRequest,
        )
    }

    @Test
    fun `checks combined UTF-8 byte boundary for messages, tools and toolChoice`() {
        // 每个中文字符占 3 UTF-8 字节：43690 * 3 + 2 = 131072 刚好合法；再加 1 字节超限
        val exactText = "课".repeat(43_690) + "ab"
        assertEquals(AiChatRequestValidator.DEFAULT_MAX_INPUT_BYTES, exactText.encodeToByteArray().size)
        assertNull(
            AiChatRequestValidator.validate(
                AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, exactText))),
            ),
        )

        val overByOne = exactText + "c"
        val error = AiChatRequestValidator.validate(
            AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, overByOne))),
        )
        assertTrue(error is AiChatError.PayloadTooLarge)
        assertEquals(
            AiChatRequestValidator.DEFAULT_MAX_INPUT_BYTES,
            (error as AiChatError.PayloadTooLarge).maxInputBytes,
        )

        // messages 自身未超限，但加上 tools 后超出总预算 131072 字节
        val slightlyBelowLimit = "课".repeat(43_670)
        val combinedError = AiChatRequestValidator.validate(
            AiChatRequest(
                messages = listOf(AiChatMessage(AiChatRole.User, slightlyBelowLimit)),
                tools = listOf(
                    AiTool(
                        function = AiToolFunction(
                            name = "get_schedule",
                            description = "查询课表".repeat(20),
                            parameters = buildJsonObject {
                                put("type", JsonPrimitive("object"))
                            },
                        ),
                    ),
                ),
            ),
        )
        assertTrue(combinedError is AiChatError.PayloadTooLarge)
    }

    @Test
    fun `rejects invalid topP and more than 4 stop sequences`() {
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = -0.01,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = 1.01,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    topP = Double.NaN,
                ),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            AiChatRequestValidator.validate(
                AiChatRequest(
                    messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
                    stop = listOf("1", "2", "3", "4", "5"),
                ),
            ) is AiChatError.InvalidRequest,
        )
    }

    private fun sampleTool(name: String) = AiTool(
        function = AiToolFunction(
            name = name,
            description = "测试工具",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("weekday") { put("type", "integer") }
                }
            },
        ),
    )
}
