package com.star.schedule.feature.ai.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class CloudChatRequestDto(
    @SerialName("messages") val messages: List<CloudChatMessageDto>,
    @SerialName("model") val model: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("stop") val stop: List<String>? = null,
    // 不给默认值：确保无论 true/false 都显式写入 JSON。
    @SerialName("stream") val stream: Boolean,
)

@Serializable
internal data class CloudChatMessageDto(
    @SerialName("role") val role: String,
    @SerialName("content") val content: String,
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
    @SerialName("content") val content: String = "",
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("reasoning") val reasoning: String? = null,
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
)

@Serializable
internal data class CloudTokenUsageDto(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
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
