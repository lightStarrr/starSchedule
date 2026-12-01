package com.star.schedule.feature.ai.data

import com.star.schedule.core.common.Constants
import com.star.schedule.core.network.ApiClient
import com.star.schedule.core.network.ApiJson
import com.star.schedule.core.network.TEST_BASE_URL
import com.star.schedule.core.network.errorBody
import com.star.schedule.core.network.fakeTransport
import com.star.schedule.core.network.responseOf
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiContentPart
import com.star.schedule.feature.ai.domain.AiPreferenceSnapshot
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import com.star.schedule.feature.settings.domain.AiModel
import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiModelRepository
import com.star.schedule.feature.settings.domain.AiReasoning
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import com.star.schedule.feature.settings.domain.AiReasoningMode
import com.star.schedule.feature.settings.domain.AiVisionMode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultAiChatClientTest {

    @Test
    fun `blocks request when AI is disabled or provider is unsupported`() = runTest {
        val prefs = MutableStateFlow(AiPreferenceSnapshot(selectedProviderId = null))
        var chatCalls = 0
        val client = buildClient(
            prefs = prefs,
            modelRepo = FakeModelRepo { Result.success(sampleCatalog) },
            transport = { req ->
                chatCalls++
                responseOf(req, 200, successCompletionBody)
            },
        )

        val disabledComplete = client.complete(sampleRequest())
        assertTrue((disabledComplete as AiChatResult.Failure).error is AiChatError.NotEnabled)
        val disabledStream = client.stream(sampleRequest()).toList()
        assertTrue((disabledStream.single() as AiChatStreamEvent.Failed).error is AiChatError.NotEnabled)

        prefs.value = AiPreferenceSnapshot(selectedProviderId = "custom-openai")
        val unsupported = client.complete(sampleRequest())
        assertTrue((unsupported as AiChatResult.Failure).error is AiChatError.UnsupportedProvider)
        assertEquals(0, chatCalls)
    }

    @Test
    fun `skips model catalog fetch for default settings and reuses 60s cache when needed`() = runTest {
        val prefs = MutableStateFlow(
            AiPreferenceSnapshot(
                cloudEnabled = true,
                selectedProviderId = Constants.AI_PROVIDER_CLOUD,
                selectedModelAlias = null,
                selectedReasoningEffort = null,
            ),
        )
        var catalogFetches = 0
        var sentBody = ""
        var nowMs = 1_000L
        val client = buildClient(
            prefs = prefs,
            modelRepo = FakeModelRepo {
                catalogFetches++
                Result.success(sampleCatalog)
            },
            transport = { req ->
                sentBody = Buffer().also { req.body?.writeTo(it) }.readUtf8()
                responseOf(req, 200, successCompletionBody)
            },
            clockNanos = { TimeUnit.MILLISECONDS.toNanos(nowMs) },
        )

        assertTrue(client.complete(sampleRequest()) is AiChatResult.Success)
        assertEquals(0, catalogFetches)

        // 切到带思考强度的模型：第一次拉目录，第二次在 60s TTL 内命中缓存
        prefs.value = prefs.value.copy(
            selectedModelAlias = "deepseek-chat",
            selectedReasoningEffort = AiReasoningEffort.High,
        )
        assertTrue(client.complete(sampleRequest()) is AiChatResult.Success)
        assertEquals(1, catalogFetches)
        assertEquals("high", ApiJson.decodeFromString<JsonObject>(sentBody)["reasoning_effort"]?.jsonPrimitive?.content)

        nowMs += 30_000L
        assertTrue(client.complete(sampleRequest()) is AiChatResult.Success)
        assertEquals(1, catalogFetches)

        // 超过 60s 后刷新缓存
        nowMs += 31_000L
        assertTrue(client.complete(sampleRequest()) is AiChatResult.Success)
        assertEquals(2, catalogFetches)
    }

    @Test
    fun `invalidates model cache on MODEL_NOT_AVAILABLE and degrades safely when catalog fails`() = runTest {
        val prefs = MutableStateFlow(
            AiPreferenceSnapshot(
                cloudEnabled = true,
                selectedProviderId = Constants.AI_PROVIDER_CLOUD,
                selectedModelAlias = "deepseek-chat",
                selectedReasoningEffort = AiReasoningEffort.High,
            ),
        )
        var catalogFetches = 0
        var shouldFailCatalog = false
        var chatCount = 0
        var lastSentBody = ""
        val client = buildClient(
            prefs = prefs,
            modelRepo = FakeModelRepo {
                catalogFetches++
                if (shouldFailCatalog) Result.failure(IllegalStateException("network")) else Result.success(sampleCatalog)
            },
            transport = { req ->
                chatCount++
                lastSentBody = Buffer().also { req.body?.writeTo(it) }.readUtf8()
                if (chatCount == 1) {
                    responseOf(req, 400, errorBody("MODEL_NOT_AVAILABLE", "模型不可用"))
                } else {
                    responseOf(req, 200, successCompletionBody)
                }
            },
        )

        val first = client.complete(sampleRequest())
        assertTrue((first as AiChatResult.Failure).error is AiChatError.ModelNotAvailable)
        assertEquals(1, catalogFetches)

        // 因缓存已失效，即使在 TTL 内，下一次请求仍会重新拉取目录；目录失败时应省略 reasoning_effort 继续请求
        shouldFailCatalog = true
        val second = client.complete(sampleRequest())
        assertTrue(second is AiChatResult.Success)
        assertEquals(2, catalogFetches)
        assertFalse(ApiJson.decodeFromString<JsonObject>(lastSentBody).containsKey("reasoning_effort"))
    }

    @Test
    fun `blocks image request locally when model visionMode is none and allows supported or unknown`() = runTest {
        val prefs = MutableStateFlow(
            AiPreferenceSnapshot(
                cloudEnabled = true,
                selectedProviderId = Constants.AI_PROVIDER_CLOUD,
                selectedModelAlias = null,
            ),
        )
        var chatCalls = 0
        val visionCatalog = AiModelCatalog(
            models = listOf(
                AiModel(alias = "text-only", displayName = "Text Only", visionMode = AiVisionMode.None),
                AiModel(alias = "vision-ok", displayName = "Vision OK", visionMode = AiVisionMode.Supported),
                AiModel(alias = "vision-unknown", displayName = "Vision Unknown", visionMode = AiVisionMode.Unknown),
            ),
            defaultAlias = "text-only",
        )
        val client = buildClient(
            prefs = prefs,
            modelRepo = FakeModelRepo { Result.success(visionCatalog) },
            transport = { req ->
                chatCalls++
                responseOf(req, 200, successCompletionBody)
            },
        )
        val imageRequest = AiChatRequest(
            messages = listOf(
                AiChatMessage(
                    role = AiChatRole.User,
                    parts = listOf(AiContentPart.ImageUrl.fromBytes("image/png", byteArrayOf(1, 2, 3))),
                ),
            ),
        )

        // 默认模型 visionMode == None 时，带图请求直接本地拦截不打网络
        val blocked = client.complete(imageRequest) as AiChatResult.Failure
        assertTrue(blocked.error is AiChatError.VisionNotSupported)
        assertEquals(0, chatCalls)

        val blockedStream = client.stream(imageRequest).toList()
        assertTrue((blockedStream.single() as AiChatStreamEvent.Failed).error is AiChatError.VisionNotSupported)
        assertEquals(0, chatCalls)

        // 切换到 Supported 或 Unknown 模型时正常发送请求
        prefs.value = prefs.value.copy(selectedModelAlias = "vision-ok")
        assertTrue(client.complete(imageRequest) is AiChatResult.Success)
        assertEquals(1, chatCalls)

        prefs.value = prefs.value.copy(selectedModelAlias = "vision-unknown")
        assertTrue(client.complete(imageRequest) is AiChatResult.Success)
        assertEquals(2, chatCalls)
    }

    private fun TestScope.buildClient(
        prefs: MutableStateFlow<AiPreferenceSnapshot>,
        modelRepo: AiModelRepository,
        transport: (Request) -> Response,
        clockNanos: () -> Long = { 0L },
    ): DefaultAiChatClient {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val apiClient = ApiClient(
            httpClient = OkHttpClient.Builder().addInterceptor(fakeTransport(transport)).build(),
            baseUrl = TEST_BASE_URL,
            tokenProvider = { "token" },
            onUnauthorized = { null },
            ioDispatcher = dispatcher,
        )
        val prefSource = object : AiPreferenceSource {
            override fun observePreferences(): Flow<AiPreferenceSnapshot> = prefs
            override suspend fun currentPreferences(): AiPreferenceSnapshot = prefs.value
            override fun observeAiEnabled(): Flow<Boolean> =
                prefs.map { it.isAiEnabled }.distinctUntilChanged()
        }
        return DefaultAiChatClient(
            preferenceSource = prefSource,
            catalogProvider = CachedAiModelCatalogProvider(
                modelRepository = modelRepo,
                clockNanos = clockNanos,
            ),
            cloudTransport = CloudAiChatTransport(
                baseUrl = TEST_BASE_URL,
                nonStreamClientProvider = { apiClient },
                streamClientProvider = { apiClient },
                ioDispatcher = dispatcher,
                watchdogDispatcher = dispatcher,
            ),
        )
    }

    private fun sampleRequest() = AiChatRequest(
        messages = listOf(AiChatMessage(AiChatRole.User, "你好")),
    )

    private class FakeModelRepo(
        private val block: suspend () -> Result<AiModelCatalog>,
    ) : AiModelRepository {
        override suspend fun fetchModels(): Result<AiModelCatalog> = block()
    }

    private val sampleCatalog = AiModelCatalog(
        models = listOf(
            AiModel(
                alias = "deepseek-chat",
                displayName = "DeepSeek Chat",
                reasoning = AiReasoning(
                    mode = AiReasoningMode.Effort,
                    efforts = listOf(AiReasoningEffort.Low, AiReasoningEffort.High),
                    defaultEffort = AiReasoningEffort.Low,
                ),
            ),
        ),
        defaultAlias = "deepseek-chat",
    )

    private val successCompletionBody =
        """{"id":"1","model":"deepseek-chat","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""
}
