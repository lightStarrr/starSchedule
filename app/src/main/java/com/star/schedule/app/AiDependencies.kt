package com.star.schedule.app

import com.star.schedule.BuildConfig
import com.star.schedule.core.database.DatabaseProvider
import com.star.schedule.core.telemetry.Telemetry
import com.star.schedule.feature.ai.data.CachedAiModelCatalogProvider
import com.star.schedule.feature.ai.data.CloudAiChatTransport
import com.star.schedule.feature.ai.data.DefaultAiChatClient
import com.star.schedule.feature.ai.data.RemoteAiConfigRepository
import com.star.schedule.feature.ai.data.RoomAiPreferenceSource
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiConfigRepository
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import com.star.schedule.feature.settings.data.RemoteAiModelRepository
import com.star.schedule.feature.settings.data.RemoteAiUsageRepository
import com.star.schedule.feature.settings.domain.AiModelRepository
import com.star.schedule.feature.settings.domain.AiUsageRepository

/**
 * AI 功能模块的应用级依赖装配（惰性构造，不拖慢冷启动）。
 */
class AiDependencies {

    val preferenceSource: AiPreferenceSource by lazy {
        RoomAiPreferenceSource(DatabaseProvider.preferenceDao())
    }

    val modelRepository: AiModelRepository by lazy {
        RemoteAiModelRepository()
    }

    val usageRepository: AiUsageRepository by lazy {
        RemoteAiUsageRepository()
    }

    val configRepository: AiConfigRepository by lazy {
        RemoteAiConfigRepository()
    }

    val chatClient: AiChatClient by lazy {
        DefaultAiChatClient(
            preferenceSource = preferenceSource,
            catalogProvider = CachedAiModelCatalogProvider(modelRepository),
            cloudTransport = CloudAiChatTransport(
                baseUrl = BuildConfig.API_BASE_URL.trim(),
                nonStreamClientProvider = { Telemetry.aiApiClient() },
                streamClientProvider = { Telemetry.aiStreamApiClient() },
            ),
        )
    }
}
