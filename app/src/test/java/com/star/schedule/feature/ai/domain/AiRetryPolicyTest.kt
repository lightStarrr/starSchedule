package com.star.schedule.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRetryPolicyTest {

    @Test
    fun `defaults to 5 retries and clamps custom values into 0 to 10`() {
        assertEquals(5, AiRetryPolicy.DEFAULT_MAX_RETRIES)
        assertEquals(0, AiRetryPolicy.MIN_MAX_RETRIES)
        assertEquals(10, AiRetryPolicy.MAX_MAX_RETRIES)

        assertEquals(0, AiRetryPolicy.normalizeMaxRetries(-4))
        assertEquals(0, AiRetryPolicy.normalizeMaxRetries(0))
        assertEquals(5, AiRetryPolicy.normalizeMaxRetries(5))
        assertEquals(10, AiRetryPolicy.normalizeMaxRetries(10))
        assertEquals(10, AiRetryPolicy.normalizeMaxRetries(42))

        assertEquals(5, AiRetryPolicy.parseMaxRetries(null))
        assertEquals(5, AiRetryPolicy.parseMaxRetries(""))
        assertEquals(5, AiRetryPolicy.parseMaxRetries("  "))
        assertEquals(5, AiRetryPolicy.parseMaxRetries("abc"))
        assertEquals(0, AiRetryPolicy.parseMaxRetries("0"))
        assertEquals(7, AiRetryPolicy.parseMaxRetries(" 7 "))
        assertEquals(0, AiRetryPolicy.parseMaxRetries("-2"))
        assertEquals(10, AiRetryPolicy.parseMaxRetries("99"))
    }

    @Test
    fun `first retry is immediate, second is 5s, subsequent retries step by 5s capped at 30s`() {
        assertEquals(0L, AiRetryPolicy.retryDelayMillis(1))
        assertEquals(5_000L, AiRetryPolicy.retryDelayMillis(2))
        assertEquals(10_000L, AiRetryPolicy.retryDelayMillis(3))
        assertEquals(15_000L, AiRetryPolicy.retryDelayMillis(4))
        assertEquals(20_000L, AiRetryPolicy.retryDelayMillis(5))
        assertEquals(25_000L, AiRetryPolicy.retryDelayMillis(6))
        assertEquals(30_000L, AiRetryPolicy.retryDelayMillis(7))
        assertEquals(30_000L, AiRetryPolicy.retryDelayMillis(10))

        // 429 Retry-After 若大于本地退避档位则采用服务端等待时长，但仍受 30s 上限约束
        assertEquals(
            8_000L,
            AiRetryPolicy.retryDelayMillis(
                1,
                AiChatError.RateLimited(retryAfterSeconds = 8L, message = "限流"),
            ),
        )
        assertEquals(
            10_000L,
            AiRetryPolicy.retryDelayMillis(
                3,
                AiChatError.RateLimited(retryAfterSeconds = 2L, message = "限流"),
            ),
        )
        assertEquals(
            30_000L,
            AiRetryPolicy.retryDelayMillis(
                2,
                AiChatError.RateLimited(retryAfterSeconds = 120L, message = "限流"),
            ),
        )
    }

    @Test
    fun `classifies transient errors as retryable and client or quota errors as non-retryable`() {
        val retryable = listOf(
            AiChatError.Network(message = "离线"),
            AiChatError.Timeout(message = "超时"),
            AiChatError.StreamInterrupted(message = "流中断"),
            AiChatError.UpstreamError(code = "UPSTREAM_ERROR", message = "网关异常"),
            AiChatError.RateLimited(retryAfterSeconds = 3L, message = "请求过快"),
            AiChatError.QuotaServiceUnavailable(message = "额度服务暂不可用"),
            AiChatError.Parse(message = "响应格式异常"),
        )
        retryable.forEach { error ->
            assertTrue("Expected retryable: $error", AiRetryPolicy.isRetryable(error))
        }

        val nonRetryable = listOf(
            AiChatError.NotEnabled(),
            AiChatError.UnsupportedProvider(providerId = "custom"),
            AiChatError.InvalidRequest(message = "参数错误"),
            AiChatError.VisionNotSupported(message = "不支持识图"),
            AiChatError.ModelNotAvailable(message = "模型已下线"),
            AiChatError.PayloadTooLarge(message = "内容过大"),
            AiChatError.QuotaExceeded(message = "今日额度已用完"),
            AiChatError.Unauthorized(code = "UNAUTHORIZED", message = "未授权"),
            AiChatError.DeviceBanned(message = "设备封禁"),
            AiChatError.ServiceNotConfigured(message = "未配置"),
        )
        nonRetryable.forEach { error ->
            assertFalse("Expected non-retryable: $error", AiRetryPolicy.isRetryable(error))
        }
    }
}
