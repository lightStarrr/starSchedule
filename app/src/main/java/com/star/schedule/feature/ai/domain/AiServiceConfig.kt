package com.star.schedule.feature.ai.domain

import com.star.schedule.feature.settings.domain.AiModel
import com.star.schedule.feature.settings.domain.AiUsage

data class AiLimits(
    val rpm: Int,
    val inflight: Int,
    val maxOutputTokens: Int,
    val maxInputBytes: Int,
    val dailyTokenQuota: Long,
    val quotaUnlimited: Boolean,
)

data class AiServiceConfig(
    val model: AiModel,
    val limits: AiLimits,
    val usage: AiUsage,
)

interface AiConfigRepository {
    suspend fun fetchConfig(): Result<AiServiceConfig>
}
