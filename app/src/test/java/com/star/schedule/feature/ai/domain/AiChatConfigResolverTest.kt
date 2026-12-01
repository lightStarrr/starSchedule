package com.star.schedule.feature.ai.domain

import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.AiModel
import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiReasoning
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import com.star.schedule.feature.settings.domain.AiReasoningMode
import com.star.schedule.feature.settings.domain.AiVisionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatConfigResolverTest {

    private val adjustableModel = AiModel(
        alias = "gpt-adjustable",
        displayName = "Adjustable",
        reasoning = AiReasoning(
            mode = AiReasoningMode.Effort,
            efforts = listOf(AiReasoningEffort.Low, AiReasoningEffort.High),
            defaultEffort = AiReasoningEffort.Low,
        ),
        visionMode = AiVisionMode.Supported,
    )

    private val fixedModel = AiModel(
        alias = "reasoner-fixed",
        displayName = "Fixed",
        reasoning = AiReasoning(mode = AiReasoningMode.Fixed),
        visionMode = AiVisionMode.None,
    )

    private val noneModel = AiModel(
        alias = "plain-none",
        displayName = "Plain",
        reasoning = AiReasoning(mode = AiReasoningMode.None),
        visionMode = AiVisionMode.None,
    )

    private val unknownModel = AiModel(
        alias = "unprobed",
        displayName = "Unknown",
        reasoning = AiReasoning(mode = AiReasoningMode.Unknown),
        visionMode = AiVisionMode.Unknown,
    )

    private val catalog = AiModelCatalog(
        models = listOf(adjustableModel, fixedModel, noneModel, unknownModel),
        defaultAlias = "gpt-adjustable",
    )

    @Test
    fun `preference snapshot disables cloud provider when privacy analytics is off`() {
        val snapshot = AiPreferenceSnapshot(
            cloudEnabled = false,
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
        )

        assertNull(snapshot.effectiveProviderId)
        assertFalse(snapshot.isAiEnabled)

        val customSnapshot = AiPreferenceSnapshot(
            cloudEnabled = false,
            selectedProviderId = "custom-1",
        )
        assertEquals("custom-1", customSnapshot.effectiveProviderId)
        assertTrue(customSnapshot.isAiEnabled)
    }

    @Test
    fun `keeps supported reasoning effort and drops unsupported effort for target model`() {
        val prefs = AiPreferenceSnapshot(
            cloudEnabled = true,
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
            selectedModelAlias = "gpt-adjustable",
            selectedReasoningEffort = AiReasoningEffort.High,
        )
        val request = AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, "hi")))

        assertEquals(
            ResolvedCloudChatOptions("gpt-adjustable", AiReasoningEffort.High),
            AiChatConfigResolver.resolveCloudOptions(prefs, request, catalog),
        )

        val unsupportedPrefs = prefs.copy(selectedReasoningEffort = AiReasoningEffort.Medium)
        assertEquals(
            ResolvedCloudChatOptions("gpt-adjustable", null),
            AiChatConfigResolver.resolveCloudOptions(unsupportedPrefs, request, catalog),
        )
    }

    @Test
    fun `omits reasoning effort for fixed, none, unknown models and when catalog is unavailable`() {
        val request = AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, "hi")))
        listOf("reasoner-fixed", "plain-none", "unprobed").forEach { alias ->
            val prefs = AiPreferenceSnapshot(
                selectedProviderId = Constants.AI_PROVIDER_CLOUD,
                selectedModelAlias = alias,
                selectedReasoningEffort = AiReasoningEffort.High,
            )
            assertEquals(
                ResolvedCloudChatOptions(alias, null),
                AiChatConfigResolver.resolveCloudOptions(prefs, request, catalog),
            )
        }

        val prefsWithEffort = AiPreferenceSnapshot(
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
            selectedModelAlias = "gpt-adjustable",
            selectedReasoningEffort = AiReasoningEffort.High,
        )
        assertEquals(
            ResolvedCloudChatOptions("gpt-adjustable", null),
            AiChatConfigResolver.resolveCloudOptions(prefsWithEffort, request, catalog = null),
        )
    }

    @Test
    fun `falls back to server default when preferred model is missing from catalog`() {
        val prefs = AiPreferenceSnapshot(
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
            selectedModelAlias = "removed-model",
            selectedReasoningEffort = AiReasoningEffort.Low,
        )
        val request = AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, "hi")))

        // 偏好模型已下架 -> 退回服务端默认（alias = null），此时默认模型是 gpt-adjustable，支持 Low
        assertEquals(
            ResolvedCloudChatOptions(null, AiReasoningEffort.Low),
            AiChatConfigResolver.resolveCloudOptions(prefs, request, catalog),
        )
    }

    @Test
    fun `request overrides take precedence over stored preferences`() {
        val prefs = AiPreferenceSnapshot(
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
            selectedModelAlias = "plain-none",
            selectedReasoningEffort = AiReasoningEffort.Low,
        )
        val request = AiChatRequest(
            messages = listOf(AiChatMessage(AiChatRole.User, "hi")),
            modelAlias = "gpt-adjustable",
            reasoningEffort = AiReasoningEffort.High,
        )

        assertEquals(
            ResolvedCloudChatOptions("gpt-adjustable", AiReasoningEffort.High),
            AiChatConfigResolver.resolveCloudOptions(prefs, request, catalog),
        )
    }

    @Test
    fun `checkVisionSupport blocks confirmed none models and allows supported, unknown, or missing catalog`() {
        val imageRequest = AiChatRequest(
            messages = listOf(
                AiChatMessage(
                    role = AiChatRole.User,
                    parts = listOf(
                        AiContentPart.Text("识别"),
                        AiContentPart.ImageUrl.fromBytes("image/png", byteArrayOf(1, 2, 3)),
                    ),
                ),
            ),
        )
        val textRequest = AiChatRequest(messages = listOf(AiChatMessage(AiChatRole.User, "hi")))

        val blockedPrefs = AiPreferenceSnapshot(
            selectedProviderId = Constants.AI_PROVIDER_CLOUD,
            selectedModelAlias = "plain-none",
        )
        val visionError = AiChatConfigResolver.checkVisionSupport(blockedPrefs, imageRequest, catalog)
        assertEquals("plain-none", visionError?.modelAlias)
        assertEquals("Plain", visionError?.modelDisplayName)
        assertNull(AiChatConfigResolver.checkVisionSupport(blockedPrefs, textRequest, catalog))
        assertNull(AiChatConfigResolver.checkVisionSupport(blockedPrefs, imageRequest, catalog = null))

        // Supported / Unknown / 显式请求覆盖为 Supported 均放行
        assertNull(
            AiChatConfigResolver.checkVisionSupport(
                AiPreferenceSnapshot(selectedProviderId = Constants.AI_PROVIDER_CLOUD, selectedModelAlias = "gpt-adjustable"),
                imageRequest,
                catalog,
            ),
        )
        assertNull(
            AiChatConfigResolver.checkVisionSupport(
                AiPreferenceSnapshot(selectedProviderId = Constants.AI_PROVIDER_CLOUD, selectedModelAlias = "unprobed"),
                imageRequest,
                catalog,
            ),
        )
        assertNull(
            AiChatConfigResolver.checkVisionSupport(
                blockedPrefs,
                imageRequest.copy(modelAlias = "gpt-adjustable"),
                catalog,
            ),
        )
    }
}
