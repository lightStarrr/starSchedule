package com.star.schedule.feature.ai.data

import com.star.schedule.core.network.ApiClient
import com.star.schedule.core.network.TEST_BASE_URL
import com.star.schedule.core.network.errorBody
import com.star.schedule.core.network.fakeTransport
import com.star.schedule.core.network.responseOf
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import com.star.schedule.feature.settings.domain.AiReasoningMode
import com.star.schedule.feature.settings.domain.AiVisionMode
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAiConfigRepositoryTest {

    @Test
    fun `parses default model, limits and quota`() = runTest {
        val repository = repository { request ->
            responseOf(
                request,
                200,
                """
                {
                  "model": {
                    "alias": "deepseek-chat",
                    "display_name": "DeepSeek Chat",
                    "vision_mode": "supported",
                    "supports_vision": true,
                    "reasoning": { "mode": "effort", "efforts": ["minimal", "low", "medium", "high"], "default": "medium" }
                  },
                  "limits": {
                    "rpm": 20,
                    "inflight": 2,
                    "max_output_tokens": 4096,
                    "max_input_bytes": 131072,
                    "max_images": 6,
                    "max_image_bytes": 2097152,
                    "max_total_image_bytes": 8388608,
                    "daily_token_quota": 200000,
                    "quota_unlimited": false
                  },
                  "usage": {
                    "used_tokens": 1500,
                    "remaining_tokens": 198500,
                    "request_count": 3,
                    "reset_at": "2026-11-01T00:00:00+08:00"
                  }
                }
                """.trimIndent(),
            )
        }

        val config = repository.fetchConfig().getOrThrow()

        assertEquals("deepseek-chat", config.model.alias)
        assertEquals(AiVisionMode.Supported, config.model.visionMode)
        assertEquals(AiReasoningMode.Effort, config.model.reasoning.mode)
        assertEquals(AiReasoningEffort.Medium, config.model.reasoning.defaultEffort)
        assertEquals(20, config.limits.rpm)
        assertEquals(131072, config.limits.maxInputBytes)
        assertEquals(6, config.limits.maxImages)
        assertEquals(2097152, config.limits.maxImageBytes)
        assertEquals(8388608, config.limits.maxTotalImageBytes)
        assertEquals(false, config.limits.quotaUnlimited)
        assertEquals(198500L, config.usage.remainingTokens)
    }

    @Test
    fun `supports unlimited quota and treats 503 AI_NOT_CONFIGURED as failure`() = runTest {
        val unlimitedRepo = repository { request ->
            responseOf(
                request,
                200,
                """
                {
                  "model": { "alias": "m1", "display_name": "M1" },
                  "limits": { "rpm": 10, "inflight": 1, "max_output_tokens": 2048, "max_input_bytes": 131072, "daily_token_quota": 0, "quota_unlimited": true },
                  "usage": { "used_tokens": 500, "remaining_tokens": null, "request_count": 1 }
                }
                """.trimIndent(),
            )
        }
        val unlimited = unlimitedRepo.fetchConfig().getOrThrow()
        assertTrue(unlimited.limits.quotaUnlimited)
        assertNull(unlimited.usage.remainingTokens)
        assertEquals(AiVisionMode.Unknown, unlimited.model.visionMode)
        assertEquals(AiChatRequestValidator.DEFAULT_MAX_IMAGES, unlimited.limits.maxImages)
        assertEquals(AiChatRequestValidator.DEFAULT_MAX_IMAGE_BYTES, unlimited.limits.maxImageBytes)
        assertEquals(AiChatRequestValidator.DEFAULT_MAX_TOTAL_IMAGE_BYTES, unlimited.limits.maxTotalImageBytes)

        val unconfiguredRepo = repository { request ->
            responseOf(request, 503, errorBody("AI_NOT_CONFIGURED", "服务端尚未配置可用模型"))
        }
        assertTrue(unconfiguredRepo.fetchConfig().isFailure)
    }

    private fun TestScope.repository(transport: (Request) -> Response): RemoteAiConfigRepository {
        val client = ApiClient(
            httpClient = OkHttpClient.Builder().addInterceptor(fakeTransport(transport)).build(),
            baseUrl = TEST_BASE_URL,
            tokenProvider = { "test-token" },
            onUnauthorized = { null },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        return RemoteAiConfigRepository(TEST_BASE_URL) { client }
    }
}
