package com.star.schedule.feature.ai.data

import com.star.schedule.BuildConfig
import com.star.schedule.core.network.ApiClient
import com.star.schedule.core.network.ApiJson
import com.star.schedule.core.network.ApiRequest
import com.star.schedule.core.network.ApiResult
import com.star.schedule.core.network.ApiUrlValidator
import com.star.schedule.core.network.RetryPolicy
import com.star.schedule.core.telemetry.Telemetry
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.ai.domain.AiConfigRepository
import com.star.schedule.feature.ai.domain.AiLimits
import com.star.schedule.feature.ai.domain.AiServiceConfig
import com.star.schedule.feature.settings.domain.AiModel
import com.star.schedule.feature.settings.domain.AiReasoning
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import com.star.schedule.feature.settings.domain.AiReasoningMode
import com.star.schedule.feature.settings.domain.AiUsage
import com.star.schedule.feature.settings.domain.AiVisionMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 读取 `GET /ai/config`：当前默认模型、请求限流及当日额度。
 */
class RemoteAiConfigRepository internal constructor(
    private val baseUrl: String,
    clientProvider: () -> ApiClient,
) : AiConfigRepository {

    constructor() : this(
        baseUrl = BuildConfig.API_BASE_URL.trim(),
        clientProvider = { Telemetry.apiClient() },
    )

    private val client by lazy(clientProvider)

    override suspend fun fetchConfig(): Result<AiServiceConfig> {
        if (!ApiUrlValidator.isUsable(baseUrl)) {
            return Result.failure(IllegalStateException("API 地址不可用"))
        }

        return when (
            val result = client.call(
                ApiRequest(method = "GET", path = "ai/config", retryPolicy = RetryPolicy.Read),
            ) { body -> ApiJson.decodeFromString<AiConfigDto>(body).toDomain() }
        ) {
            is ApiResult.Success -> Result.success(result.value)
            is ApiResult.Failure -> Result.failure(IllegalStateException(result.error.toString()))
        }
    }
}

private fun AiConfigDto.toDomain(): AiServiceConfig {
    val alias = model.alias.takeIf { it.isNotBlank() } ?: error("模型 alias 缺失")
    val displayName = model.displayName?.takeIf { it.isNotBlank() } ?: alias
    val unlimited = limits.quotaUnlimited ?: (limits.dailyTokenQuota == 0L)
    require(limits.dailyTokenQuota >= 0L && usage.usedTokens >= 0L && usage.requestCount >= 0L)
    require(unlimited || limits.dailyTokenQuota > 0L)
    val remaining = if (unlimited) {
        null
    } else {
        usage.remainingTokens ?: (limits.dailyTokenQuota - usage.usedTokens).coerceAtLeast(0L)
    }
    return AiServiceConfig(
        model = AiModel(
            alias = alias,
            displayName = displayName,
            reasoning = model.reasoning.toDomain(),
            visionMode = AiVisionMode.fromWire(model.visionMode, model.supportsVision),
        ),
        limits = AiLimits(
            rpm = limits.rpm,
            inflight = limits.inflight,
            maxOutputTokens = limits.maxOutputTokens,
            maxInputBytes = limits.maxInputBytes,
            dailyTokenQuota = limits.dailyTokenQuota,
            quotaUnlimited = unlimited,
            maxImages = limits.maxImages?.takeIf { it > 0 }
                ?: AiChatRequestValidator.DEFAULT_MAX_IMAGES,
            maxImageBytes = limits.maxImageBytes?.takeIf { it > 0 }
                ?: AiChatRequestValidator.DEFAULT_MAX_IMAGE_BYTES,
            maxTotalImageBytes = limits.maxTotalImageBytes?.takeIf { it > 0 }
                ?: AiChatRequestValidator.DEFAULT_MAX_TOTAL_IMAGE_BYTES,
        ),
        usage = AiUsage(
            dailyQuota = limits.dailyTokenQuota,
            quotaUnlimited = unlimited,
            usedTokens = usage.usedTokens,
            remainingTokens = remaining,
            requestCount = usage.requestCount,
            resetAt = usage.resetAt,
        ),
    )
}

private fun AiConfigReasoningDto?.toDomain(): AiReasoning {
    if (this == null) return AiReasoning()
    return AiReasoning(
        mode = AiReasoningMode.fromWire(mode),
        efforts = efforts.mapNotNull(AiReasoningEffort::fromWire).distinct(),
        defaultEffort = AiReasoningEffort.fromWire(defaultEffort),
    )
}

@Serializable
private data class AiConfigDto(
    @SerialName("model") val model: AiConfigModelDto,
    @SerialName("limits") val limits: AiConfigLimitsDto,
    @SerialName("usage") val usage: AiConfigUsageDto,
)

@Serializable
private data class AiConfigModelDto(
    @SerialName("alias") val alias: String = "",
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("reasoning") val reasoning: AiConfigReasoningDto? = null,
    @SerialName("vision_mode") val visionMode: String? = null,
    @SerialName("supports_vision") val supportsVision: Boolean? = null,
)

@Serializable
private data class AiConfigReasoningDto(
    @SerialName("mode") val mode: String? = null,
    @SerialName("efforts") val efforts: List<String> = emptyList(),
    @SerialName("default") val defaultEffort: String? = null,
)

@Serializable
private data class AiConfigLimitsDto(
    @SerialName("rpm") val rpm: Int,
    @SerialName("inflight") val inflight: Int,
    @SerialName("max_output_tokens") val maxOutputTokens: Int,
    @SerialName("max_input_bytes") val maxInputBytes: Int,
    @SerialName("daily_token_quota") val dailyTokenQuota: Long,
    @SerialName("quota_unlimited") val quotaUnlimited: Boolean? = null,
    @SerialName("max_images") val maxImages: Int? = null,
    @SerialName("max_image_bytes") val maxImageBytes: Int? = null,
    @SerialName("max_total_image_bytes") val maxTotalImageBytes: Int? = null,
)

@Serializable
private data class AiConfigUsageDto(
    @SerialName("used_tokens") val usedTokens: Long = 0L,
    @SerialName("remaining_tokens") val remainingTokens: Long? = null,
    @SerialName("request_count") val requestCount: Long = 0L,
    @SerialName("reset_at") val resetAt: String? = null,
)
