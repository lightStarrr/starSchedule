package com.star.schedule.feature.ai.domain

import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import kotlinx.coroutines.flow.Flow

data class AiPreferenceSnapshot(
    val cloudEnabled: Boolean = true,
    val selectedProviderId: String? = null,
    val selectedModelAlias: String? = null,
    val selectedReasoningEffort: AiReasoningEffort? = null,
) {
    /**
     * 实际生效的服务商 id：关闭匿名统计时与 `AiSettingsUiState` 一样强制屏蔽云端服务商。
     */
    val effectiveProviderId: String?
        get() = selectedProviderId?.takeIf { cloudEnabled || it != Constants.AI_PROVIDER_CLOUD }

    val isAiEnabled: Boolean
        get() = effectiveProviderId != null
}

interface AiPreferenceSource {
    fun observePreferences(): Flow<AiPreferenceSnapshot>

    suspend fun currentPreferences(): AiPreferenceSnapshot

    fun observeAiEnabled(): Flow<Boolean>
}

data class ResolvedCloudChatOptions(
    val modelAlias: String?,
    val reasoningEffort: AiReasoningEffort?,
)

/**
 * 结合用户偏好与服务端模型目录收敛云端请求参数。
 *
 * 设置页切换模型时故意保留用户的 `reasoning_effort` 偏好；但服务端对不支持思考、
 * 固定思考或越界档位会直接返回 `400 INVALID_ARGUMENT`，因此下发前必须按当前模型能力裁剪。
 */
object AiChatConfigResolver {

    fun resolveCloudOptions(
        preferences: AiPreferenceSnapshot,
        request: AiChatRequest,
        catalog: AiModelCatalog?,
    ): ResolvedCloudChatOptions {
        val explicitModel = request.modelAlias?.takeIf { it.isNotBlank() }
        val preferredModel = preferences.selectedModelAlias?.takeIf { it.isNotBlank() }
        val resolvedAlias = when {
            explicitModel != null -> explicitModel
            preferredModel == null -> null
            catalog != null && catalog.find(preferredModel) == null -> null
            else -> preferredModel
        }

        val requestedEffort = request.reasoningEffort ?: preferences.selectedReasoningEffort
        val targetModel = when {
            catalog == null -> null
            resolvedAlias == null -> catalog.defaultModel
            else -> catalog.find(resolvedAlias)
        }
        val resolvedEffort = if (
            requestedEffort != null &&
            targetModel != null &&
            targetModel.reasoning.isAdjustable &&
            requestedEffort in targetModel.reasoning.efforts
        ) {
            requestedEffort
        } else {
            null
        }

        return ResolvedCloudChatOptions(
            modelAlias = resolvedAlias,
            reasoningEffort = resolvedEffort,
        )
    }
}
