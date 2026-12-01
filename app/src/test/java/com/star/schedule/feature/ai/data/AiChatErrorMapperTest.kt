package com.star.schedule.feature.ai.data

import com.star.schedule.core.network.ApiError
import com.star.schedule.core.network.ApiJson
import com.star.schedule.feature.ai.domain.AiChatError
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatErrorMapperTest {

    @Test
    fun `maps all contract HTTP errors accurately`() {
        assertTrue(
            mapApiErrorToAiChatError(
                ApiError.Http(400, "INVALID_ARGUMENT", "参数错误", "req-1"),
            ) is AiChatError.InvalidRequest,
        )
        assertTrue(
            mapApiErrorToAiChatError(
                ApiError.Http(400, "MODEL_NOT_AVAILABLE", "模型不可用", "req-2"),
            ) is AiChatError.ModelNotAvailable,
        )

        val payloadTooLarge = mapApiErrorToAiChatError(
            ApiError.Http(
                status = 413,
                code = "PAYLOAD_TOO_LARGE",
                message = "内容过长",
                requestId = "req-3",
                details = ApiJson.decodeFromString<JsonObject>("""{"max_input_bytes":131072}"""),
            ),
        ) as AiChatError.PayloadTooLarge
        assertEquals(131072, payloadTooLarge.maxInputBytes)

        val imageTooLarge = mapApiErrorToAiChatError(
            ApiError.Http(
                status = 413,
                code = "PAYLOAD_TOO_LARGE",
                message = "图片体积超过上限",
                requestId = "req-3b",
                details = ApiJson.decodeFromString<JsonObject>(
                    """{"max_images":5,"max_image_bytes":4194304,"max_total_image_bytes":12582912}""",
                ),
            ),
        ) as AiChatError.PayloadTooLarge
        assertEquals(5, imageTooLarge.maxImages)
        assertEquals(4194304, imageTooLarge.maxImageBytes)
        assertEquals(12582912, imageTooLarge.maxTotalImageBytes)

        val rateLimited = mapApiErrorToAiChatError(
            ApiError.Http(429, "RATE_LIMITED", "请求过快", "req-4", retryAfterSeconds = 12L),
        ) as AiChatError.RateLimited
        assertEquals(12L, rateLimited.retryAfterSeconds)

        val quotaExceeded = mapApiErrorToAiChatError(
            ApiError.Http(
                status = 429,
                code = "AI_QUOTA_EXCEEDED",
                message = "额度耗尽",
                requestId = "req-5",
                details = ApiJson.decodeFromString<JsonObject>(
                    """{"daily_quota":200000,"used":199800,"reset_at":"2026-11-01T00:00:00+08:00"}""",
                ),
            ),
        ) as AiChatError.QuotaExceeded
        assertEquals(200000L, quotaExceeded.dailyQuota)
        assertEquals(199800L, quotaExceeded.usedTokens)
        assertEquals("2026-11-01T00:00:00+08:00", quotaExceeded.resetAt)

        assertTrue(
            mapApiErrorToAiChatError(
                ApiError.Http(503, "AI_NOT_CONFIGURED", "未配置模型"),
            ) is AiChatError.ServiceNotConfigured,
        )
        assertTrue(
            mapApiErrorToAiChatError(
                ApiError.Http(503, "QUOTA_SERVICE_UNAVAILABLE", "配额不可用"),
            ) is AiChatError.QuotaServiceUnavailable,
        )
        assertTrue(
            mapApiErrorToAiChatError(
                ApiError.Http(504, "UPSTREAM_TIMEOUT", "超时"),
            ) is AiChatError.Timeout,
        )
        val upstream = mapApiErrorToAiChatError(
            ApiError.Http(502, "UPSTREAM_ERROR", "上游失败", "req-6"),
        ) as AiChatError.UpstreamError
        assertEquals("UPSTREAM_ERROR", upstream.code)
        assertEquals("req-6", upstream.requestId)
    }

    @Test
    fun `maps transport level errors`() {
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Banned("req-b")) is AiChatError.DeviceBanned,
        )
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Unauthorized("CLOUD_DISABLED")) is AiChatError.NotEnabled,
        )
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Unauthorized("TOKEN_EXPIRED")) is AiChatError.Unauthorized,
        )
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Network(SocketTimeoutException("timeout"))) is AiChatError.Timeout,
        )
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Network(IOException("offline"))) is AiChatError.Network,
        )
        assertTrue(
            mapApiErrorToAiChatError(ApiError.Parse(IllegalStateException("bad"))) is AiChatError.Parse,
        )
    }

    @Test
    fun `maps SSE error event payloads with JSON and plain text fallback`() {
        val timeout = mapSseErrorEvent(
            """{"error":{"code":"UPSTREAM_TIMEOUT","message":"模型响应超时，请重试","request_id":"req-sse"}}""",
            fallbackRequestId = "req-fallback",
        )
        assertTrue(timeout is AiChatError.Timeout)
        assertEquals("req-sse", timeout.requestId)

        val fallback = mapSseErrorEvent("plain text failure", fallbackRequestId = "req-fallback")
        assertTrue(fallback is AiChatError.UpstreamError)
        assertEquals("req-fallback", fallback.requestId)
        assertEquals("plain text failure", fallback.message)
    }
}
