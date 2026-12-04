package com.star.schedule.feature.ai.data

import com.star.schedule.core.common.Constants
import com.star.schedule.core.database.dao.PreferenceDao
import com.star.schedule.feature.ai.domain.AiPreferenceSnapshot
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import com.star.schedule.feature.ai.domain.AiRetryPolicy
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 从 Room 偏好表读取并订阅当前 AI 服务商、模型、思考强度与最大重试次数配置。
 */
class RoomAiPreferenceSource(
    private val preferenceDao: PreferenceDao,
) : AiPreferenceSource {

    override fun observePreferences(): Flow<AiPreferenceSnapshot> = combine(
        preferenceDao.getPreferenceFlow(Constants.PREF_PRIVACY_DATA_ENABLED),
        preferenceDao.getPreferenceFlow(Constants.PREF_AI_PROVIDER_ID),
        preferenceDao.getPreferenceFlow(Constants.PREF_AI_MODEL_ALIAS),
        preferenceDao.getPreferenceFlow(Constants.PREF_AI_REASONING_EFFORT),
        preferenceDao.getPreferenceFlow(Constants.PREF_AI_MAX_RETRIES),
    ) { dataCollection, providerId, modelAlias, effortRaw, maxRetriesRaw ->
        AiPreferenceSnapshot(
            cloudEnabled = Constants.isDataCollectionEnabled(dataCollection),
            selectedProviderId = providerId?.takeIf { it != Constants.AI_PROVIDER_NONE },
            selectedModelAlias = modelAlias?.takeIf { it.isNotEmpty() },
            selectedReasoningEffort = AiReasoningEffort.fromWire(effortRaw),
            maxRetries = AiRetryPolicy.parseMaxRetries(maxRetriesRaw),
        )
    }

    override suspend fun currentPreferences(): AiPreferenceSnapshot = observePreferences().first()

    override fun observeAiEnabled(): Flow<Boolean> =
        observePreferences()
            .map { it.isAiEnabled }
            .distinctUntilChanged()
}
