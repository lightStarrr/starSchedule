package com.star.schedule.feature.ai.data

import com.star.schedule.core.common.Constants
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatConfigResolver
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiPreferenceSnapshot
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import com.star.schedule.feature.ai.domain.AiRetryPolicy
import com.star.schedule.feature.ai.domain.ResolvedCloudChatOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * 统一 AI 对话客户端：读取当前生效服务商、模型与自动重试偏好，按模型能力收敛参数后路由到底层传输。
 */
internal class DefaultAiChatClient(
    private val preferenceSource: AiPreferenceSource,
    private val catalogProvider: CachedAiModelCatalogProvider,
    private val cloudTransport: CloudAiChatTransport,
    private val delayFn: suspend (Long) -> Unit = { ms -> if (ms > 0L) delay(ms) },
) : AiChatClient {

    override suspend fun complete(request: AiChatRequest): AiChatResult {
        val prepared = prepareCloudOptions(request)
        if (prepared is PreparedOptions.Blocked) {
            return AiChatResult.Failure(prepared.error)
        }
        val cloud = prepared as PreparedOptions.Cloud
        var retriesUsed = 0
        while (true) {
            val result = cloudTransport.complete(request, cloud.options)
            if (result is AiChatResult.Success) {
                return result
            }
            val error = (result as AiChatResult.Failure).error
            if (error is AiChatError.ModelNotAvailable) {
                catalogProvider.invalidate()
            }
            if (retriesUsed >= cloud.maxRetries || !AiRetryPolicy.isRetryable(error)) {
                return result
            }
            retriesUsed++
            delayFn(AiRetryPolicy.retryDelayMillis(retriesUsed, error))
        }
    }

    override fun stream(request: AiChatRequest): Flow<AiChatStreamEvent> = flow {
        when (val prepared = prepareCloudOptions(request)) {
            is PreparedOptions.Blocked -> emit(AiChatStreamEvent.Failed(prepared.error))
            is PreparedOptions.Cloud -> {
                var retriesUsed = 0
                while (true) {
                    var attemptError: AiChatError? = null
                    var completed = false
                    cloudTransport.stream(request, prepared.options).collect { event ->
                        when (event) {
                            is AiChatStreamEvent.Failed -> {
                                attemptError = event.error
                            }

                            is AiChatStreamEvent.Completed -> {
                                completed = true
                                emit(event)
                            }

                            else -> emit(event)
                        }
                    }
                    if (completed) {
                        return@flow
                    }
                    val error = attemptError ?: return@flow
                    if (error is AiChatError.ModelNotAvailable) {
                        catalogProvider.invalidate()
                    }
                    if (retriesUsed >= prepared.maxRetries || !AiRetryPolicy.isRetryable(error)) {
                        emit(AiChatStreamEvent.Failed(error))
                        return@flow
                    }
                    retriesUsed++
                    val waitMs = AiRetryPolicy.retryDelayMillis(retriesUsed, error)
                    emit(
                        AiChatStreamEvent.Retrying(
                            attempt = retriesUsed,
                            maxRetries = prepared.maxRetries,
                            delayMillis = waitMs,
                            error = error,
                        ),
                    )
                    delayFn(waitMs)
                }
            }
        }
    }

    private suspend fun prepareCloudOptions(request: AiChatRequest): PreparedOptions {
        val prefs = preferenceSource.currentPreferences()
        val providerId = prefs.effectiveProviderId
            ?: return PreparedOptions.Blocked(AiChatError.NotEnabled())
        if (providerId != Constants.AI_PROVIDER_CLOUD) {
            return PreparedOptions.Blocked(AiChatError.UnsupportedProvider(providerId))
        }

        // 默认「跟随服务端默认模型 + 跟随服务端默认思考强度」时无需先拉模型列表，零额外往返；
        // 一旦携带思考强度或偏好中指定了模型，则查缓存目录确认模型仍可用且思考档位合法。
        val catalog = if (needsModelCatalog(prefs, request)) {
            catalogProvider.getCatalog()
        } else {
            null
        }
        AiChatConfigResolver.checkVisionSupport(
            preferences = prefs,
            request = request,
            catalog = catalog,
        )?.let { visionError ->
            return PreparedOptions.Blocked(visionError)
        }
        val resolved = AiChatConfigResolver.resolveCloudOptions(
            preferences = prefs,
            request = request,
            catalog = catalog,
        )
        val maxRetries = AiRetryPolicy.normalizeMaxRetries(
            request.maxRetriesOverride ?: prefs.maxRetries,
        )
        return PreparedOptions.Cloud(
            options = resolved,
            maxRetries = maxRetries,
        )
    }

    private fun needsModelCatalog(
        prefs: AiPreferenceSnapshot,
        request: AiChatRequest,
    ): Boolean {
        val hasEffort = (request.reasoningEffort ?: prefs.selectedReasoningEffort) != null
        val hasPreferredModel = !prefs.selectedModelAlias.isNullOrBlank()
        return hasEffort || hasPreferredModel || request.hasImages
    }

    private sealed interface PreparedOptions {
        data class Blocked(val error: AiChatError) : PreparedOptions
        data class Cloud(
            val options: ResolvedCloudChatOptions,
            val maxRetries: Int,
        ) : PreparedOptions
    }
}
