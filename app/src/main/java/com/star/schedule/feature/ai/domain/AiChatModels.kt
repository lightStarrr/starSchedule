package com.star.schedule.feature.ai.domain

import com.star.schedule.feature.settings.domain.AiReasoningEffort

enum class AiChatRole(val wireValue: String) {
    System("system"),
    User("user"),
    Assistant("assistant"),
    ;

    companion object {
        fun fromWire(value: String?): AiChatRole? = entries.firstOrNull { it.wireValue == value }
    }
}

data class AiChatMessage(
    val role: AiChatRole,
    val content: String,
)

data class AiChatRequest(
    val messages: List<AiChatMessage>,
    val modelAlias: String? = null,
    val reasoningEffort: AiReasoningEffort? = null,
    val topP: Double? = null,
    val stop: List<String> = emptyList(),
)

/**
 * 校验对话请求参数，边界与后端 `aiproxy.ChatRequest.Validate` 保持一致。
 */
object AiChatRequestValidator {
    const val MAX_MESSAGES = 100
    const val DEFAULT_MAX_INPUT_BYTES = 131_072
    const val MAX_STOP_SEQUENCES = 4

    fun validate(
        request: AiChatRequest,
        maxInputBytes: Int = DEFAULT_MAX_INPUT_BYTES,
    ): AiChatError? {
        if (request.messages.isEmpty()) {
            return AiChatError.InvalidRequest("消息不能为空")
        }
        if (request.messages.size > MAX_MESSAGES) {
            return AiChatError.InvalidRequest("消息最多 $MAX_MESSAGES 条")
        }
        var totalBytes = 0
        for (message in request.messages) {
            if (message.content.isBlank()) {
                return AiChatError.InvalidRequest("消息内容不能为空")
            }
            totalBytes += message.content.encodeToByteArray().size
        }
        if (totalBytes > maxInputBytes) {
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
)

sealed interface AiChatResult {
    data class Success(val completion: AiChatCompletion) : AiChatResult
    data class Failure(val error: AiChatError) : AiChatResult
}

sealed interface AiChatStreamEvent {
    data class Meta(val meta: AiChatMeta) : AiChatStreamEvent
    data class ReasoningDelta(val text: String) : AiChatStreamEvent
    data class ContentDelta(val text: String) : AiChatStreamEvent
    data class Usage(val usage: AiTokenUsage) : AiChatStreamEvent
    data class Completed(
        val finishReason: String? = null,
        val usage: AiTokenUsage? = null,
        val requestId: String? = null,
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
