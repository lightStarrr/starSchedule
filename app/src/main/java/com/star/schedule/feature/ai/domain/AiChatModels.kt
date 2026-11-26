package com.star.schedule.feature.ai.domain

import com.star.schedule.feature.settings.domain.AiReasoningEffort
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

enum class AiChatRole(val wireValue: String) {
    System("system"),
    User("user"),
    Assistant("assistant"),
    Tool("tool"),
    ;

    companion object {
        fun fromWire(value: String?): AiChatRole? = entries.firstOrNull { it.wireValue == value }
    }
}

data class AiToolFunction(
    val name: String,
    val description: String? = null,
    val parameters: JsonObject? = null,
    val strict: Boolean? = null,
)

data class AiTool(
    val function: AiToolFunction,
    val type: String = TYPE_FUNCTION,
) {
    companion object {
        const val TYPE_FUNCTION = "function"
    }
}

data class AiToolCallFunction(
    val name: String,
    val arguments: String,
)

data class AiToolCall(
    val id: String,
    val function: AiToolCallFunction,
    val type: String = AiTool.TYPE_FUNCTION,
    val extraContent: JsonElement? = null,
)

sealed interface AiToolChoice {
    data object None : AiToolChoice
    data object Auto : AiToolChoice
    data object Required : AiToolChoice
    data class Function(val name: String) : AiToolChoice
}

data class AiChatMessage(
    val role: AiChatRole,
    val content: String = "",
    val reasoningContent: String? = null,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<AiToolCall> = emptyList(),
)

data class AiChatRequest(
    val messages: List<AiChatMessage>,
    val modelAlias: String? = null,
    val reasoningEffort: AiReasoningEffort? = null,
    val topP: Double? = null,
    val stop: List<String> = emptyList(),
    val tools: List<AiTool> = emptyList(),
    val toolChoice: AiToolChoice? = null,
    val parallelToolCalls: Boolean? = null,
)

/**
 * 校验对话请求参数，边界与后端 `aiproxy.ChatRequest.Validate` 保持一致。
 */
object AiChatRequestValidator {
    const val MAX_MESSAGES = 100
    const val MAX_TOOLS = 128
    const val MAX_TOOL_NAME_BYTES = 128
    const val DEFAULT_MAX_INPUT_BYTES = 131_072
    const val MAX_STOP_SEQUENCES = 4

    fun validate(
        request: AiChatRequest,
        maxInputBytes: Int = DEFAULT_MAX_INPUT_BYTES,
    ): AiChatError? {
        val messageBytes = validateMessages(request.messages)
            .getOrElse { return it }
        val (toolBytes, toolNames) = validateTools(request.tools)
            .getOrElse { return it }
        val toolChoiceBytes = validateToolChoice(
            toolChoice = request.toolChoice,
            hasTools = request.tools.isNotEmpty(),
            toolNames = toolNames,
        ).getOrElse { return it }

        if (request.parallelToolCalls != null && request.tools.isEmpty()) {
            return AiChatError.InvalidRequest("未提供 tools 时不能设置 parallel_tool_calls")
        }
        if (messageBytes + toolBytes + toolChoiceBytes > maxInputBytes) {
            return AiChatError.PayloadTooLarge(
                maxInputBytes = maxInputBytes,
                message = "消息内容过长，请精简上下文",
            )
        }
        val topP = request.topP
        if (topP != null && (topP.isNaN() || topP < 0.0 || topP > 1.0)) {
            return AiChatError.InvalidRequest("top_p 必须在 0 到 1 之间")
        }
        if (request.stop.size > MAX_STOP_SEQUENCES) {
            return AiChatError.InvalidRequest("stop 最多 $MAX_STOP_SEQUENCES 条")
        }
        return null
    }

    private fun validateMessages(messages: List<AiChatMessage>): Result<Int> {
        if (messages.isEmpty()) {
            return Result.failure(InvalidRequestException("消息不能为空"))
        }
        if (messages.size > MAX_MESSAGES) {
            return Result.failure(InvalidRequestException("消息最多 $MAX_MESSAGES 条"))
        }

        var totalBytes = 0
        for (message in messages) {
            when (message.role) {
                AiChatRole.System, AiChatRole.User -> {
                    if (message.content.isBlank()) {
                        return Result.failure(InvalidRequestException("消息内容不能为空"))
                    }
                    if (message.toolCalls.isNotEmpty() || !message.toolCallId.isNullOrEmpty()) {
                        return Result.failure(
                            InvalidRequestException("system/user 消息不能包含 tool_calls 或 tool_call_id"),
                        )
                    }
                }

                AiChatRole.Assistant -> {
                    if (!message.toolCallId.isNullOrEmpty()) {
                        return Result.failure(
                            InvalidRequestException("assistant 消息不能包含 tool_call_id"),
                        )
                    }
                    if (message.content.isBlank() && message.toolCalls.isEmpty()) {
                        return Result.failure(
                            InvalidRequestException("assistant 消息的 content 与 tool_calls 不能同时为空"),
                        )
                    }
                    for (toolCall in message.toolCalls) {
                        if (toolCall.id.isBlank()) {
                            return Result.failure(InvalidRequestException("tool_calls.id 不能为空"))
                        }
                        if (toolCall.type != AiTool.TYPE_FUNCTION) {
                            return Result.failure(InvalidRequestException("tool_calls.type 只能是 function"))
                        }
                        if (toolCall.function.name.isBlank()) {
                            return Result.failure(
                                InvalidRequestException("tool_calls.function.name 不能为空"),
                            )
                        }
                        totalBytes += toolCall.id.utf8Size() +
                            toolCall.type.utf8Size() +
                            toolCall.function.name.utf8Size() +
                            toolCall.function.arguments.utf8Size() +
                            (toolCall.extraContent?.toString()?.utf8Size() ?: 0)
                    }
                }

                AiChatRole.Tool -> {
                    if (message.toolCallId.isNullOrBlank()) {
                        return Result.failure(
                            InvalidRequestException("tool 消息必须提供 tool_call_id"),
                        )
                    }
                    if (message.toolCalls.isNotEmpty()) {
                        return Result.failure(
                            InvalidRequestException("tool 消息不能包含 tool_calls"),
                        )
                    }
                }
            }
            totalBytes += message.content.utf8Size() +
                (message.reasoningContent?.utf8Size() ?: 0) +
                (message.toolCallId?.utf8Size() ?: 0) +
                (message.name?.utf8Size() ?: 0)
        }
        return Result.success(totalBytes)
    }

    private fun validateTools(tools: List<AiTool>): Result<Pair<Int, Set<String>>> {
        if (tools.size > MAX_TOOLS) {
            return Result.failure(InvalidRequestException("tools 最多 $MAX_TOOLS 个"))
        }
        val names = LinkedHashSet<String>(tools.size)
        var totalBytes = 0
        for (tool in tools) {
            if (tool.type != AiTool.TYPE_FUNCTION) {
                return Result.failure(InvalidRequestException("tools.type 只能是 function"))
            }
            val trimmedName = tool.function.name.trim()
            if (trimmedName.isEmpty() || trimmedName.utf8Size() > MAX_TOOL_NAME_BYTES) {
                return Result.failure(
                    InvalidRequestException("tools.function.name 不能为空且不超过 $MAX_TOOL_NAME_BYTES 字节"),
                )
            }
            if (!names.add(trimmedName)) {
                return Result.failure(InvalidRequestException("tools.function.name 不能重复"))
            }
            totalBytes += tool.type.utf8Size() +
                tool.function.name.utf8Size() +
                (tool.function.description?.utf8Size() ?: 0) +
                (tool.function.parameters?.toString()?.utf8Size() ?: 0)
        }
        return Result.success(totalBytes to names)
    }

    private fun validateToolChoice(
        toolChoice: AiToolChoice?,
        hasTools: Boolean,
        toolNames: Set<String>,
    ): Result<Int> {
        if (toolChoice == null) return Result.success(0)
        return when (toolChoice) {
            AiToolChoice.None -> Result.success(JsonPrimitive("none").toString().utf8Size())
            AiToolChoice.Auto -> {
                if (!hasTools) {
                    Result.failure(InvalidRequestException("未提供 tools 时 tool_choice 只能为 none"))
                } else {
                    Result.success(JsonPrimitive("auto").toString().utf8Size())
                }
            }

            AiToolChoice.Required -> {
                if (!hasTools) {
                    Result.failure(InvalidRequestException("未提供 tools 时 tool_choice 只能为 none"))
                } else {
                    Result.success(JsonPrimitive("required").toString().utf8Size())
                }
            }

            is AiToolChoice.Function -> {
                val trimmedName = toolChoice.name.trim()
                when {
                    trimmedName.isEmpty() ->
                        Result.failure(InvalidRequestException("tool_choice.function.name 不能为空"))
                    !hasTools ->
                        Result.failure(InvalidRequestException("未提供 tools 时不能指定 tool_choice 函数"))
                    trimmedName !in toolNames ->
                        Result.failure(InvalidRequestException("tool_choice 指定的函数不在 tools 中"))
                    else -> {
                        val jsonBytes = buildJsonObject {
                            put("type", AiTool.TYPE_FUNCTION)
                            putJsonObject("function") { put("name", toolChoice.name) }
                        }.toString().utf8Size()
                        Result.success(jsonBytes)
                    }
                }
            }
        }
    }

    private inline fun <T> Result<T>.getOrElse(onError: (AiChatError.InvalidRequest) -> Nothing): T =
        fold(
            onSuccess = { it },
            onFailure = { err ->
                onError(AiChatError.InvalidRequest(err.message ?: "请求参数无效"))
            },
        )

    private fun String.utf8Size(): Int = encodeToByteArray().size

    private class InvalidRequestException(message: String) : IllegalArgumentException(message)
}

data class AiTokenUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
    val estimated: Boolean = false,
)

data class AiChatMeta(
    val id: String,
    val model: String,
    val alias: String,
    val requestId: String,
)

data class AiChatCompletion(
    val id: String,
    val model: String,
    val content: String,
    val reasoningContent: String? = null,
    val finishReason: String? = null,
    val usage: AiTokenUsage? = null,
    val requestId: String? = null,
    val toolCalls: List<AiToolCall> = emptyList(),
) {
    /** 构造用于多轮 Tool Calls 回传的 `assistant` 消息（保留正文、思考内容与工具调用）。 */
    fun toAssistantMessage(): AiChatMessage = AiChatMessage(
        role = AiChatRole.Assistant,
        content = content,
        reasoningContent = reasoningContent,
        toolCalls = toolCalls,
    )
}

sealed interface AiChatResult {
    data class Success(val completion: AiChatCompletion) : AiChatResult
    data class Failure(val error: AiChatError) : AiChatResult
}

sealed interface AiChatStreamEvent {
    data class Meta(val meta: AiChatMeta) : AiChatStreamEvent
    data class ReasoningDelta(val text: String) : AiChatStreamEvent
    data class ContentDelta(val text: String) : AiChatStreamEvent
    data class ToolCallDelta(
        val index: Int,
        val id: String? = null,
        val type: String? = null,
        val name: String? = null,
        val argumentsDelta: String? = null,
        val extraContent: JsonElement? = null,
    ) : AiChatStreamEvent

    data class Usage(val usage: AiTokenUsage) : AiChatStreamEvent
    data class Completed(
        val finishReason: String? = null,
        val usage: AiTokenUsage? = null,
        val requestId: String? = null,
        val toolCalls: List<AiToolCall> = emptyList(),
    ) : AiChatStreamEvent

    data class Failed(val error: AiChatError) : AiChatStreamEvent
}

/** 覆盖契约第 10 节与客户端前置拦截的全部 AI 错误语义。 */
sealed interface AiChatError {
    val message: String
    val requestId: String?

    data class NotEnabled(
        override val message: String = "AI 功能未启用",
        override val requestId: String? = null,
    ) : AiChatError

    data class UnsupportedProvider(
        val providerId: String,
        override val message: String = "暂不支持当前 AI 服务商",
        override val requestId: String? = null,
    ) : AiChatError

    data class InvalidRequest(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class ModelNotAvailable(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class PayloadTooLarge(
        val maxInputBytes: Int? = null,
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class RateLimited(
        val retryAfterSeconds: Long? = null,
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class QuotaExceeded(
        val dailyQuota: Long? = null,
        val usedTokens: Long? = null,
        val resetAt: String? = null,
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class Unauthorized(
        val code: String,
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class DeviceBanned(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class ServiceNotConfigured(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class QuotaServiceUnavailable(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class Timeout(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class StreamInterrupted(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class UpstreamError(
        val code: String,
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class Network(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class Parse(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError
}
