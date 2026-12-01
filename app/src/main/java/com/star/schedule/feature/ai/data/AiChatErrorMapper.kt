package com.star.schedule.feature.ai.data

import com.star.schedule.core.network.ApiError
import com.star.schedule.core.network.ApiJson
import com.star.schedule.feature.ai.domain.AiChatError
import java.net.SocketTimeoutException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal fun mapApiErrorToAiChatError(error: ApiError): AiChatError = when (error) {
    is ApiError.Banned -> AiChatError.DeviceBanned(
        message = "该设备已被禁用",
        requestId = error.requestId,
    )

    is ApiError.Unauthorized -> if (error.code == CODE_CLOUD_DISABLED) {
        AiChatError.NotEnabled(requestId = error.requestId)
    } else {
        AiChatError.Unauthorized(
            code = error.code,
            message = "设备认证失效，请稍后重试",
            requestId = error.requestId,
        )
    }

    is ApiError.Network -> if (error.cause is SocketTimeoutException) {
        AiChatError.Timeout(
            message = "模型响应超时，请重试",
            requestId = error.requestId,
        )
    } else {
        AiChatError.Network(
            message = "网络连接失败：${error.cause.message ?: "请检查网络"}",
            requestId = error.requestId,
        )
    }

    is ApiError.Parse -> AiChatError.Parse(
        message = "服务端响应格式异常",
        requestId = error.requestId,
    )

    is ApiError.Http -> mapHttpApiError(error)
}

internal fun mapSseErrorEvent(payload: String, fallbackRequestId: String?): AiChatError {
    val parsed = runCatching { ApiJson.decodeFromString<CloudSseErrorEnvelopeDto>(payload).error }
        .getOrNull()
        ?: return AiChatError.UpstreamError(
            code = CODE_UPSTREAM_ERROR,
            message = payload.ifBlank { "模型生成中断，请重试" },
            requestId = fallbackRequestId,
        )

    val requestId = parsed.requestId?.takeIf { it.isNotBlank() } ?: fallbackRequestId
    val message = parsed.message.ifBlank { "模型生成中断，请重试" }
    return mapErrorCode(
        status = null,
        code = parsed.code,
        message = message,
        requestId = requestId,
        retryAfterSeconds = null,
        details = null,
    )
}

private fun mapHttpApiError(error: ApiError.Http): AiChatError = mapErrorCode(
    status = error.status,
    code = error.code,
    message = error.message,
    requestId = error.requestId,
    retryAfterSeconds = error.retryAfterSeconds,
    details = error.details,
)

private fun mapErrorCode(
    status: Int?,
    code: String,
    message: String,
    requestId: String?,
    retryAfterSeconds: Long?,
    details: JsonObject?,
): AiChatError = when {
    code == "MODEL_NOT_AVAILABLE" -> AiChatError.ModelNotAvailable(message, requestId)
    code == "INVALID_ARGUMENT" || status == 400 -> AiChatError.InvalidRequest(message, requestId)
    code in UNAUTHORIZED_CODES || status == 401 -> AiChatError.Unauthorized(code, message, requestId)
    code == ApiError.CODE_DEVICE_BANNED -> AiChatError.DeviceBanned(message, requestId)
    status == 403 -> AiChatError.Unauthorized(code, message, requestId)
    code == "PAYLOAD_TOO_LARGE" || status == 413 -> AiChatError.PayloadTooLarge(
        maxInputBytes = details?.longOrNull("max_input_bytes")?.toInt(),
        maxImages = details?.longOrNull("max_images")?.toInt(),
        maxImageBytes = details?.longOrNull("max_image_bytes")?.toInt(),
        maxTotalImageBytes = details?.longOrNull("max_total_image_bytes")?.toInt(),
        message = message,
        requestId = requestId,
    )

    code == "AI_QUOTA_EXCEEDED" -> AiChatError.QuotaExceeded(
        dailyQuota = details?.longOrNull("daily_quota"),
        usedTokens = details?.longOrNull("used"),
        resetAt = details?.stringOrNull("reset_at"),
        message = message,
        requestId = requestId,
    )

    code == "RATE_LIMITED" || status == 429 -> AiChatError.RateLimited(
        retryAfterSeconds = retryAfterSeconds,
        message = message,
        requestId = requestId,
    )

    code == "AI_NOT_CONFIGURED" -> AiChatError.ServiceNotConfigured(message, requestId)
    code == "QUOTA_SERVICE_UNAVAILABLE" -> AiChatError.QuotaServiceUnavailable(message, requestId)
    code == "UPSTREAM_TIMEOUT" || status == 504 -> AiChatError.Timeout(message, requestId)
    else -> AiChatError.UpstreamError(code, message, requestId)
}

private fun JsonObject.longOrNull(key: String): Long? =
    (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private const val CODE_CLOUD_DISABLED = "CLOUD_DISABLED"
private const val CODE_UPSTREAM_ERROR = "UPSTREAM_ERROR"
private val UNAUTHORIZED_CODES = setOf("UNAUTHENTICATED", "TOKEN_EXPIRED", "TOKEN_INVALID")
