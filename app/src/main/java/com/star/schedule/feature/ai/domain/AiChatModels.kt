package com.star.schedule.feature.ai.domain

import com.star.schedule.feature.settings.domain.AiReasoningEffort
import java.util.Base64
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

enum class AiImageDetail(val wireValue: String) {
    Auto("auto"),
    Low("low"),
    High("high"),
    ;

    companion object {
        fun fromWire(value: String?): AiImageDetail? =
            entries.firstOrNull { it.wireValue == value }
    }
}

sealed interface AiContentPart {
    data class Text(val text: String) : AiContentPart

    data class ImageUrl(
        val url: String,
        val detail: AiImageDetail? = null,
    ) : AiContentPart {
        companion object {
            fun fromBytes(
                mimeType: String,
                bytes: ByteArray,
                detail: AiImageDetail? = null,
            ): ImageUrl {
                val normalizedMime = mimeType.trim().lowercase()
                val encoded = Base64.getEncoder().encodeToString(bytes)
                return ImageUrl(
                    url = "data:$normalizedMime;base64,$encoded",
                    detail = detail,
                )
            }
        }
    }
}

data class AiChatMessage(
    val role: AiChatRole,
    val content: String = "",
    val parts: List<AiContentPart> = emptyList(),
    val reasoningContent: String? = null,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<AiToolCall> = emptyList(),
) {
    val hasImages: Boolean
        get() = parts.any { it is AiContentPart.ImageUrl }
}

data class AiChatRequest(
    val messages: List<AiChatMessage>,
    val modelAlias: String? = null,
    val reasoningEffort: AiReasoningEffort? = null,
    val topP: Double? = null,
    val stop: List<String> = emptyList(),
    val tools: List<AiTool> = emptyList(),
    val toolChoice: AiToolChoice? = null,
    val parallelToolCalls: Boolean? = null,
    val maxRetriesOverride: Int? = null,
) {
    val hasImages: Boolean
        get() = messages.any { it.hasImages }
}

/**
 * 校验对话请求参数，边界与后端 `aiproxy.ChatRequest.Validate` 保持一致。
 */
object AiChatRequestValidator {
    const val MAX_MESSAGES = 100
    const val MAX_TOOLS = 128
    const val MAX_TOOL_NAME_BYTES = 128
    const val DEFAULT_MAX_INPUT_BYTES = 131_072
    const val DEFAULT_MAX_IMAGES = 5
    const val DEFAULT_MAX_IMAGE_BYTES = 4 * 1024 * 1024
    const val DEFAULT_MAX_TOTAL_IMAGE_BYTES = 12 * 1024 * 1024
    const val MAX_STOP_SEQUENCES = 4
    val SUPPORTED_IMAGE_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/gif")

    fun validate(
        request: AiChatRequest,
        maxInputBytes: Int = DEFAULT_MAX_INPUT_BYTES,
        maxImages: Int = DEFAULT_MAX_IMAGES,
        maxImageBytes: Int = DEFAULT_MAX_IMAGE_BYTES,
        maxTotalImageBytes: Int = DEFAULT_MAX_TOTAL_IMAGE_BYTES,
    ): AiChatError? {
        val messageBytes = when (
            val outcome = validateMessages(
                messages = request.messages,
                maxImages = maxImages,
                maxImageBytes = maxImageBytes,
                maxTotalImageBytes = maxTotalImageBytes,
            )
        ) {
            is ValidationOutcome.Success -> outcome.value
            is ValidationOutcome.Failure -> return outcome.error
        }
        val (toolBytes, toolNames) = when (val outcome = validateTools(request.tools)) {
            is ValidationOutcome.Success -> outcome.value
            is ValidationOutcome.Failure -> return outcome.error
        }
        val toolChoiceBytes = when (
            val outcome = validateToolChoice(
                toolChoice = request.toolChoice,
                hasTools = request.tools.isNotEmpty(),
                toolNames = toolNames,
            )
        ) {
            is ValidationOutcome.Success -> outcome.value
            is ValidationOutcome.Failure -> return outcome.error
        }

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

    fun validateDataImageUrl(
        raw: String,
        maxImageBytes: Int = DEFAULT_MAX_IMAGE_BYTES,
    ): AiChatError? = when (
        val outcome = decodeDataImageUrl(
            raw = raw,
            maxImages = DEFAULT_MAX_IMAGES,
            maxImageBytes = maxImageBytes,
            maxTotalImageBytes = DEFAULT_MAX_TOTAL_IMAGE_BYTES,
        )
    ) {
        is ValidationOutcome.Success -> null
        is ValidationOutcome.Failure -> outcome.error
    }

    private fun validateMessages(
        messages: List<AiChatMessage>,
        maxImages: Int,
        maxImageBytes: Int,
        maxTotalImageBytes: Int,
    ): ValidationOutcome<Int> {
        if (messages.isEmpty()) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("消息不能为空"))
        }
        if (messages.size > MAX_MESSAGES) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("消息最多 $MAX_MESSAGES 条"))
        }

        var totalBytes = 0
        var imageCount = 0
        var totalImageBytes = 0L
        for (message in messages) {
            if (message.parts.isNotEmpty() && message.content.isNotEmpty()) {
                return ValidationOutcome.Failure(
                    AiChatError.InvalidRequest("消息不能同时设置 content 与 parts"),
                )
            }

            val textBytes: Int
            val hasText: Boolean
            val hasImage: Boolean
            if (message.parts.isNotEmpty()) {
                var partsTextBytes = 0
                var partsHasText = false
                var partsHasImage = false
                for (part in message.parts) {
                    when (part) {
                        is AiContentPart.Text -> {
                            if (part.text.isNotBlank()) {
                                partsHasText = true
                            }
                            partsTextBytes += part.text.utf8Size()
                        }

                        is AiContentPart.ImageUrl -> {
                            if (message.role != AiChatRole.User) {
                                return ValidationOutcome.Failure(
                                    AiChatError.InvalidRequest("只有 user 消息支持传入图片"),
                                )
                            }
                            imageCount++
                            if (imageCount > maxImages) {
                                return ValidationOutcome.Failure(
                                    AiChatError.InvalidRequest("单次请求最多支持 $maxImages 张图片"),
                                )
                            }
                            val decodedBytes = when (
                                val decoded = decodeDataImageUrl(
                                    raw = part.url,
                                    maxImages = maxImages,
                                    maxImageBytes = maxImageBytes,
                                    maxTotalImageBytes = maxTotalImageBytes,
                                )
                            ) {
                                is ValidationOutcome.Success -> decoded.value
                                is ValidationOutcome.Failure -> return decoded
                            }
                            totalImageBytes += decodedBytes.toLong()
                            if (totalImageBytes > maxTotalImageBytes.toLong()) {
                                return ValidationOutcome.Failure(
                                    AiChatError.PayloadTooLarge(
                                        maxImages = maxImages,
                                        maxImageBytes = maxImageBytes,
                                        maxTotalImageBytes = maxTotalImageBytes,
                                        message = "图片体积超过上限，请压缩后重试",
                                    ),
                                )
                            }
                            partsHasImage = true
                        }
                    }
                }
                textBytes = partsTextBytes
                hasText = partsHasText
                hasImage = partsHasImage
            } else {
                textBytes = message.content.utf8Size()
                hasText = message.content.isNotBlank()
                hasImage = false
            }

            when (message.role) {
                AiChatRole.System, AiChatRole.User -> {
                    if (!hasText && !hasImage) {
                        return ValidationOutcome.Failure(AiChatError.InvalidRequest("消息内容不能为空"))
                    }
                    if (message.toolCalls.isNotEmpty() || !message.toolCallId.isNullOrEmpty()) {
                        return ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("system/user 消息不能包含 tool_calls 或 tool_call_id"),
                        )
                    }
                }

                AiChatRole.Assistant -> {
                    if (!message.toolCallId.isNullOrEmpty()) {
                        return ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("assistant 消息不能包含 tool_call_id"),
                        )
                    }
                    if (!hasText && !hasImage && message.toolCalls.isEmpty()) {
                        return ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("assistant 消息的 content 与 tool_calls 不能同时为空"),
                        )
                    }
                    for (toolCall in message.toolCalls) {
                        if (toolCall.id.isBlank()) {
                            return ValidationOutcome.Failure(
                                AiChatError.InvalidRequest("tool_calls.id 不能为空"),
                            )
                        }
                        if (toolCall.type != AiTool.TYPE_FUNCTION) {
                            return ValidationOutcome.Failure(
                                AiChatError.InvalidRequest("tool_calls.type 只能是 function"),
                            )
                        }
                        if (toolCall.function.name.isBlank()) {
                            return ValidationOutcome.Failure(
                                AiChatError.InvalidRequest("tool_calls.function.name 不能为空"),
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
                        return ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("tool 消息必须提供 tool_call_id"),
                        )
                    }
                    if (message.toolCalls.isNotEmpty()) {
                        return ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("tool 消息不能包含 tool_calls"),
                        )
                    }
                }
            }
            totalBytes += textBytes +
                (message.reasoningContent?.utf8Size() ?: 0) +
                (message.toolCallId?.utf8Size() ?: 0) +
                (message.name?.utf8Size() ?: 0)
        }
        return ValidationOutcome.Success(totalBytes)
    }

    private fun decodeDataImageUrl(
        raw: String,
        maxImages: Int,
        maxImageBytes: Int,
        maxTotalImageBytes: Int,
    ): ValidationOutcome<Int> {
        val url = raw.trim()
        if (!url.startsWith("data:")) {
            return ValidationOutcome.Failure(
                AiChatError.InvalidRequest(
                    "图片仅支持 data:image/(jpeg|png|webp|gif);base64,... 内联格式，不支持外链 URL",
                ),
            )
        }
        val comma = url.indexOf(',')
        if (comma <= 5) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("图片 data URL 格式无效"))
        }
        val header = url.substring(5, comma).lowercase()
        if (!header.endsWith(";base64")) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("图片 data URL 必须使用 base64 编码"))
        }
        val mime = header.removeSuffix(";base64")
        if (mime !in SUPPORTED_IMAGE_MIME_TYPES) {
            return ValidationOutcome.Failure(
                AiChatError.InvalidRequest("图片仅支持 jpeg / png / webp / gif 格式"),
            )
        }

        val payload = buildString(url.length - comma - 1) {
            for (index in (comma + 1) until url.length) {
                val ch = url[index]
                if (!ch.isWhitespace()) {
                    append(ch)
                }
            }
        }
        if (payload.isEmpty()) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("图片内容不能为空"))
        }
        val estimatedDecodedBytes = (payload.length.toLong() * 3L) / 4L
        if (estimatedDecodedBytes > maxImageBytes.toLong() + 2L) {
            return ValidationOutcome.Failure(
                AiChatError.PayloadTooLarge(
                    maxImages = maxImages,
                    maxImageBytes = maxImageBytes,
                    maxTotalImageBytes = maxTotalImageBytes,
                    message = "图片体积超过上限，请压缩后重试",
                ),
            )
        }
        val decoded = try {
            Base64.getDecoder().decode(payload)
        } catch (_: IllegalArgumentException) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("图片 base64 编码无效"))
        }
        if (decoded.isEmpty()) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("图片内容不能为空"))
        }
        if (decoded.size > maxImageBytes) {
            return ValidationOutcome.Failure(
                AiChatError.PayloadTooLarge(
                    maxImages = maxImages,
                    maxImageBytes = maxImageBytes,
                    maxTotalImageBytes = maxTotalImageBytes,
                    message = "图片体积超过上限，请压缩后重试",
                ),
            )
        }
        return ValidationOutcome.Success(decoded.size)
    }

    private fun validateTools(tools: List<AiTool>): ValidationOutcome<Pair<Int, Set<String>>> {
        if (tools.size > MAX_TOOLS) {
            return ValidationOutcome.Failure(AiChatError.InvalidRequest("tools 最多 $MAX_TOOLS 个"))
        }
        val names = LinkedHashSet<String>(tools.size)
        var totalBytes = 0
        for (tool in tools) {
            if (tool.type != AiTool.TYPE_FUNCTION) {
                return ValidationOutcome.Failure(
                    AiChatError.InvalidRequest("tools.type 只能是 function"),
                )
            }
            val trimmedName = tool.function.name.trim()
            if (trimmedName.isEmpty() || trimmedName.utf8Size() > MAX_TOOL_NAME_BYTES) {
                return ValidationOutcome.Failure(
                    AiChatError.InvalidRequest("tools.function.name 不能为空且不超过 $MAX_TOOL_NAME_BYTES 字节"),
                )
            }
            if (!names.add(trimmedName)) {
                return ValidationOutcome.Failure(AiChatError.InvalidRequest("tools.function.name 不能重复"))
            }
            totalBytes += tool.type.utf8Size() +
                tool.function.name.utf8Size() +
                (tool.function.description?.utf8Size() ?: 0) +
                (tool.function.parameters?.toString()?.utf8Size() ?: 0)
        }
        return ValidationOutcome.Success(totalBytes to names)
    }

    private fun validateToolChoice(
        toolChoice: AiToolChoice?,
        hasTools: Boolean,
        toolNames: Set<String>,
    ): ValidationOutcome<Int> {
        if (toolChoice == null) return ValidationOutcome.Success(0)
        return when (toolChoice) {
            AiToolChoice.None -> ValidationOutcome.Success(JsonPrimitive("none").toString().utf8Size())
            AiToolChoice.Auto -> {
                if (!hasTools) {
                    ValidationOutcome.Failure(
                        AiChatError.InvalidRequest("未提供 tools 时 tool_choice 只能为 none"),
                    )
                } else {
                    ValidationOutcome.Success(JsonPrimitive("auto").toString().utf8Size())
                }
            }

            AiToolChoice.Required -> {
                if (!hasTools) {
                    ValidationOutcome.Failure(
                        AiChatError.InvalidRequest("未提供 tools 时 tool_choice 只能为 none"),
                    )
                } else {
                    ValidationOutcome.Success(JsonPrimitive("required").toString().utf8Size())
                }
            }

            is AiToolChoice.Function -> {
                val trimmedName = toolChoice.name.trim()
                when {
                    trimmedName.isEmpty() ->
                        ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("tool_choice.function.name 不能为空"),
                        )

                    !hasTools ->
                        ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("未提供 tools 时不能指定 tool_choice 函数"),
                        )

                    trimmedName !in toolNames ->
                        ValidationOutcome.Failure(
                            AiChatError.InvalidRequest("tool_choice 指定的函数不在 tools 中"),
                        )

                    else -> {
                        val jsonBytes = buildJsonObject {
                            put("type", AiTool.TYPE_FUNCTION)
                            putJsonObject("function") { put("name", toolChoice.name) }
                        }.toString().utf8Size()
                        ValidationOutcome.Success(jsonBytes)
                    }
                }
            }
        }
    }

    private fun String.utf8Size(): Int = encodeToByteArray().size

    private sealed interface ValidationOutcome<out T> {
        data class Success<T>(val value: T) : ValidationOutcome<T>
        data class Failure(val error: AiChatError) : ValidationOutcome<Nothing>
    }
}

data class AiTokenUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
    val estimated: Boolean = false,
    val cachedTokens: Int = 0,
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

    data class Retrying(
        val attempt: Int,
        val maxRetries: Int,
        val delayMillis: Long,
        val error: AiChatError,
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

    data class VisionNotSupported(
        val modelAlias: String? = null,
        val modelDisplayName: String? = null,
        override val message: String = "该模型不支持图片理解，请切换支持识图的模型",
        override val requestId: String? = null,
    ) : AiChatError

    data class ModelNotAvailable(
        override val message: String,
        override val requestId: String? = null,
    ) : AiChatError

    data class PayloadTooLarge(
        val maxInputBytes: Int? = null,
        val maxImages: Int? = null,
        val maxImageBytes: Int? = null,
        val maxTotalImageBytes: Int? = null,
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
