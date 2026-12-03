package com.star.schedule.feature.ai.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class CloudChatRequestDto(
    @SerialName("messages") val messages: List<CloudChatMessageDto>,
    @SerialName("tools") val tools: List<CloudToolDto>? = null,
    @SerialName("tool_choice") val toolChoice: JsonElement? = null,
    @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("stop") val stop: List<String>? = null,
    // 不给默认值：确保无论 true/false 都显式写入 JSON。
    @SerialName("stream") val stream: Boolean,
)

@Serializable
internal data class CloudToolDto(
    @SerialName("type") val type: String,
    @SerialName("function") val function: CloudToolFunctionDto,
)

@Serializable
internal data class CloudToolFunctionDto(
    @SerialName("name") val name: String,
    @SerialName("description") val description: String? = null,
    @SerialName("parameters") val parameters: JsonObject? = null,
    @SerialName("strict") val strict: Boolean? = null,
)

@Serializable
internal data class CloudRequestToolCallDto(
    // 请求侧禁止设置默认值，确保 ApiJson(encodeDefaults=false) 始终显式写入 "type":"function" 等字段。
    @SerialName("id") val id: String,
    @SerialName("type") val type: String,
    @SerialName("function") val function: CloudRequestToolCallFunctionDto,
    @SerialName("extra_content") val extraContent: JsonElement? = null,
)

@Serializable
internal data class CloudRequestToolCallFunctionDto(
    @SerialName("name") val name: String,
    @SerialName("arguments") val arguments: String,
)

@Serializable
internal data class CloudToolCallDto(
    @SerialName("id") val id: String = "",
    @SerialName("type") val type: String = "function",
    @SerialName("function") val function: CloudToolCallFunctionDto = CloudToolCallFunctionDto(),
    @SerialName("extra_content") val extraContent: JsonElement? = null,
)

@Serializable
internal data class CloudToolCallFunctionDto(
    @SerialName("name") val name: String = "",
    @SerialName("arguments") val arguments: String = "",
)

@Serializable
internal data class CloudChatMessageDto(
    @SerialName("role") val role: String,
    // 不给默认值：支持多模态分片数组（JsonArray）、assistant 仅带 tool_calls 时的 JsonNull 以及普通字符串（JsonPrimitive）。
    @SerialName("content") val content: JsonElement,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("name") val name: String? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("tool_calls") val toolCalls: List<CloudRequestToolCallDto>? = null,
)

@Serializable
internal data class CloudChatResponseDto(
    @SerialName("id") val id: String = "",
    @SerialName("model") val model: String = "",
    @SerialName("choices") val choices: List<CloudChatChoiceDto> = emptyList(),
    @SerialName("usage") val usage: CloudTokenUsageDto? = null,
    @SerialName("request_id") val requestId: String? = null,
)

@Serializable
internal data class CloudChatChoiceDto(
    @SerialName("index") val index: Int = 0,
    @SerialName("message") val message: CloudChatResponseMessageDto,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
internal data class CloudChatResponseMessageDto(
    @SerialName("role") val role: String = "assistant",
    @SerialName("content") val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("reasoning") val reasoning: String? = null,
    @SerialName("tool_calls") val toolCalls: List<CloudToolCallDto> = emptyList(),
)

@Serializable
internal data class CloudSseMetaDto(
    @SerialName("id") val id: String = "",
    @SerialName("model") val model: String = "",
    @SerialName("alias") val alias: String = "",
    @SerialName("request_id") val requestId: String = "",
)

@Serializable
internal data class CloudSseChunkDto(
    @SerialName("choices") val choices: List<CloudSseChoiceDto> = emptyList(),
    @SerialName("usage") val usage: CloudTokenUsageDto? = null,
)

@Serializable
internal data class CloudSseChoiceDto(
    @SerialName("index") val index: Int = 0,
    @SerialName("delta") val delta: CloudSseDeltaDto = CloudSseDeltaDto(),
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
internal data class CloudSseDeltaDto(
    @SerialName("role") val role: String? = null,
    @SerialName("content") val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("reasoning") val reasoning: String? = null,
    @SerialName("tool_calls") val toolCalls: List<CloudSseToolCallDeltaDto> = emptyList(),
)

@Serializable
internal data class CloudSseToolCallDeltaDto(
    @SerialName("index") val index: Int = 0,
    @SerialName("id") val id: String? = null,
    @SerialName("type") val type: String? = null,
    @SerialName("function") val function: CloudSseToolCallFunctionDeltaDto? = null,
    @SerialName("extra_content") val extraContent: JsonElement? = null,
)

@Serializable
internal data class CloudSseToolCallFunctionDeltaDto(
    @SerialName("name") val name: String? = null,
    @SerialName("arguments") val arguments: String? = null,
)

@Serializable
internal data class CloudTokenUsageDto(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
    @SerialName("cached_tokens") val cachedTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0,
    @SerialName("estimated") val estimated: Boolean = false,
)

@Serializable
internal data class CloudSseErrorEnvelopeDto(
    @SerialName("error") val error: CloudSseErrorBodyDto,
)

@Serializable
internal data class CloudSseErrorBodyDto(
    @SerialName("code") val code: String = "UPSTREAM_ERROR",
    @SerialName("message") val message: String = "",
    @SerialName("request_id") val requestId: String? = null,
)
