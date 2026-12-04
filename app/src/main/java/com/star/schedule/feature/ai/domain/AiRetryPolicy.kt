package com.star.schedule.feature.ai.domain

/**
 * AI 模型请求自动重试策略与退避时间表：
 * - 允许配置范围 `[0, 10]`，默认重试 `5` 次（`0` 表示关闭自动重试）；
 * - 第 1 次重试立即发起（`0ms`），第 2 次等待 `5s`，后续按 `5s` 递增并封顶 `30s`；
 * - 若服务端 `429` 明确携带 `Retry-After`，优先尊重服务端建议等待时长（同样封顶 `30s`）。
 */
object AiRetryPolicy {
    const val MIN_MAX_RETRIES = 0
    const val DEFAULT_MAX_RETRIES = 5
    const val MAX_MAX_RETRIES = 10
    const val STEP_DELAY_MILLIS = 5_000L
    const val MAX_RETRY_DELAY_MILLIS = 30_000L

    val PRESET_COUNTS: List<Int> = listOf(0, 1, 3, 5, 10)

    fun normalizeMaxRetries(value: Int): Int =
        value.coerceIn(MIN_MAX_RETRIES, MAX_MAX_RETRIES)

    fun parseMaxRetries(raw: String?): Int =
        raw?.trim()?.toIntOrNull()?.let(::normalizeMaxRetries) ?: DEFAULT_MAX_RETRIES

    fun isRetryable(error: AiChatError): Boolean = when (error) {
        is AiChatError.Network,
        is AiChatError.Timeout,
        is AiChatError.StreamInterrupted,
        is AiChatError.UpstreamError,
        is AiChatError.RateLimited,
        is AiChatError.QuotaServiceUnavailable,
        is AiChatError.Parse,
        -> true

        is AiChatError.NotEnabled,
        is AiChatError.UnsupportedProvider,
        is AiChatError.InvalidRequest,
        is AiChatError.VisionNotSupported,
        is AiChatError.ModelNotAvailable,
        is AiChatError.PayloadTooLarge,
        is AiChatError.QuotaExceeded,
        is AiChatError.Unauthorized,
        is AiChatError.DeviceBanned,
        is AiChatError.ServiceNotConfigured,
        -> false
    }

    /**
     * 计算第 [retryAttempt] 次重试（从 `1` 开始计数）前的等待毫秒数。
     */
    fun retryDelayMillis(retryAttempt: Int, error: AiChatError? = null): Long {
        val safeAttempt = retryAttempt.coerceAtLeast(1)
        val scheduledMs = ((safeAttempt - 1).toLong() * STEP_DELAY_MILLIS)
            .coerceIn(0L, MAX_RETRY_DELAY_MILLIS)
        val serverRetryAfterMs = (error as? AiChatError.RateLimited)
            ?.retryAfterSeconds
            ?.takeIf { it > 0L }
            ?.let { seconds ->
                (seconds.coerceAtMost(MAX_RETRY_DELAY_MILLIS / 1_000L) * 1_000L)
                    .coerceAtMost(MAX_RETRY_DELAY_MILLIS)
            }
            ?: 0L
        return maxOf(scheduledMs, serverRetryAfterMs)
    }
}
