package com.star.schedule.feature.settings.presentation

import com.star.schedule.core.common.Constants
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatCompletion
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.settings.domain.AiModel
import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiModelRepository
import com.star.schedule.feature.settings.domain.AiReasoning
import com.star.schedule.feature.settings.domain.AiReasoningEffort
import com.star.schedule.feature.settings.domain.AiReasoningMode
import com.star.schedule.feature.settings.domain.AiUsage
import com.star.schedule.feature.settings.domain.AiUsageRepository
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.TimetablePreview
import com.star.schedule.feature.settings.domain.TimetableSummary
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiSettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val settings = FakeSettingsRepository()
    private val usageRepository = FakeUsageRepository()
    private val modelRepository = FakeModelRepository()
    private val chatClient = FakeAiChatClient()
    private val logs = mutableListOf<Pair<Boolean, String>>()
    private var nowMillis = 1_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads models once when cloud provider is selected`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        val state = collectState(viewModel)

        advanceUntilIdle()

        assertEquals(1, modelRepository.fetchCount)
        assertTrue(state.value.models is AiModelUiState.Ready)
        assertEquals(3, (state.value.models as AiModelUiState.Ready).catalog.models.size)
    }

    @Test
    fun `does not touch network when provider is none`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_NONE)

        val viewModel = createViewModel()
        val state = collectState(viewModel)

        advanceUntilIdle()

        assertEquals(0, modelRepository.fetchCount)
        assertEquals(AiModelUiState.Hidden, state.value.models)
        assertEquals(AiUsageUiState.Hidden, viewModel.usage.value)
    }

    @Test
    fun `selecting a model stores its alias and empty alias follows default`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.selectModel("deepseek-reasoner")
        advanceUntilIdle()
        assertEquals("deepseek-reasoner", settings.value(Constants.PREF_AI_MODEL_ALIAS))

        viewModel.selectModel("")
        advanceUntilIdle()
        assertEquals("", settings.value(Constants.PREF_AI_MODEL_ALIAS))
    }

    @Test
    fun `stale alias is cleared once after a successful fetch`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        settings.set(Constants.PREF_AI_MODEL_ALIAS, "retired-model")

        val viewModel = createViewModel()
        val state = collectState(viewModel)

        advanceUntilIdle()

        assertEquals("", settings.value(Constants.PREF_AI_MODEL_ALIAS))
        assertEquals(1, settings.writes(Constants.PREF_AI_MODEL_ALIAS))
        assertNull(state.value.selectedModel)
    }

    @Test
    fun `failed fetch keeps the stored alias`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        settings.set(Constants.PREF_AI_MODEL_ALIAS, "retired-model")
        modelRepository.result = Result.failure(IllegalStateException("offline"))

        val viewModel = createViewModel()
        val state = collectState(viewModel)

        advanceUntilIdle()

        assertEquals(AiModelUiState.Unavailable, state.value.models)
        assertEquals("retired-model", settings.value(Constants.PREF_AI_MODEL_ALIAS))
        assertEquals(0, settings.writes(Constants.PREF_AI_MODEL_ALIAS))
    }

    @Test
    fun `switching away hides models and switching back refetches`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()
        assertEquals(1, modelRepository.fetchCount)

        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_NONE)
        advanceUntilIdle()
        assertEquals(AiModelUiState.Hidden, state.value.models)

        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        advanceUntilIdle()
        assertEquals(2, modelRepository.fetchCount)
    }

    @Test
    fun `refresh only retries from unavailable state`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        modelRepository.result = Result.failure(IllegalStateException("offline"))

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()
        assertEquals(AiModelUiState.Unavailable, state.value.models)

        modelRepository.result = Result.success(sampleCatalog())
        viewModel.refreshModels()
        advanceUntilIdle()
        assertEquals(2, modelRepository.fetchCount)
        assertTrue(state.value.models is AiModelUiState.Ready)

        // 已就绪时再点不该再打网络
        viewModel.refreshModels()
        advanceUntilIdle()
        assertEquals(2, modelRepository.fetchCount)
    }

    @Test
    fun `repeated retry clicks start one model request and switching away cancels it`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        modelRepository.result = Result.failure(IllegalStateException("offline"))
        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        modelRepository.result = Result.success(sampleCatalog())
        modelRepository.delayMillis = 1000
        repeat(3) { viewModel.refreshModels() }
        runCurrent()
        assertEquals(2, modelRepository.fetchCount)
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_NONE)
        advanceUntilIdle()

        assertEquals(AiModelUiState.Hidden, state.value.models)
        assertEquals(AiUsageUiState.Hidden, viewModel.usage.value)
    }

    @Test
    fun `quota failure can retry once without repeating a ready request`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        usageRepository.fails = true
        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()
        assertEquals(AiUsageUiState.Unavailable, viewModel.usage.value)

        usageRepository.fails = false
        repeat(3) { viewModel.refreshUsage() }
        advanceUntilIdle()
        assertTrue(viewModel.usage.value is AiUsageUiState.Ready)
        assertEquals(2, usageRepository.fetchCount)

        viewModel.refreshUsage()
        advanceUntilIdle()
        assertEquals(2, usageRepository.fetchCount)
    }

    @Test
    fun `disabling privacy cancels quota retry and hides the result`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        usageRepository.fails = true
        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        usageRepository.fails = false
        usageRepository.delayMillis = 1000
        viewModel.refreshUsage()
        runCurrent()
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "false")
        advanceUntilIdle()

        assertEquals(AiUsageUiState.Hidden, viewModel.usage.value)
        assertEquals(AiModelUiState.Hidden, state.value.models)
    }

    @Test
    fun `follows server default model when nothing is selected`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertEquals("deepseek-chat", state.value.effectiveModel?.alias)
        assertEquals(AiReasoningAvailability.Adjustable, state.value.reasoningAvailability)
    }

    @Test
    fun `reasoning availability follows the selected model capability`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        settings.set(Constants.PREF_AI_MODEL_ALIAS, "deepseek-reasoner")

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()
        assertEquals(AiReasoningAvailability.Fixed, state.value.reasoningAvailability)

        viewModel.selectModel("deepseek-lite")
        advanceUntilIdle()
        assertEquals(AiReasoningAvailability.Unsupported, state.value.reasoningAvailability)
    }

    @Test
    fun `unknown mode and failed fetch both read as unknown`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        modelRepository.result = Result.success(
            AiModelCatalog(
                models = listOf(
                    AiModel(
                        alias = "mystery",
                        displayName = "Mystery",
                        reasoning = AiReasoning(mode = AiReasoningMode.Unknown),
                    ),
                ),
                defaultAlias = "mystery",
            ),
        )

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()
        assertEquals(AiReasoningAvailability.Unknown, state.value.reasoningAvailability)

        modelRepository.result = Result.failure(IllegalStateException("offline"))
        viewModel.refreshModels()
        advanceUntilIdle()
        assertEquals(AiReasoningAvailability.Unknown, state.value.reasoningAvailability)
    }

    @Test
    fun `selecting effort stores the wire value and empty follows model default`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.selectReasoningEffort(AiReasoningEffort.Low)
        advanceUntilIdle()
        assertEquals("low", settings.value(Constants.PREF_AI_REASONING_EFFORT))

        viewModel.selectReasoningEffort(null)
        advanceUntilIdle()
        assertEquals("", settings.value(Constants.PREF_AI_REASONING_EFFORT))
    }

    @Test
    fun `switching model keeps the stored effort untouched`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.selectReasoningEffort(AiReasoningEffort.Low)
        advanceUntilIdle()
        val writesAfterSelect = settings.writes(Constants.PREF_AI_REASONING_EFFORT)

        viewModel.selectModel("deepseek-lite")
        advanceUntilIdle()

        assertEquals("low", settings.value(Constants.PREF_AI_REASONING_EFFORT))
        assertEquals(writesAfterSelect, settings.writes(Constants.PREF_AI_REASONING_EFFORT))
    }

    @Test
    fun `stored effort outside current model levels is ignored but preserved`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        // 当前模型只给 low/medium，偏好却是 high
        settings.set(Constants.PREF_AI_REASONING_EFFORT, "high")

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertNull(state.value.effectiveReasoningEffort)
        assertEquals("high", settings.value(Constants.PREF_AI_REASONING_EFFORT))
        assertEquals(0, settings.writes(Constants.PREF_AI_REASONING_EFFORT))
    }

    @Test
    fun `invalid stored effort degrades to follow model default`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        settings.set(Constants.PREF_AI_REASONING_EFFORT, "ultra")

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertNull(state.value.selectedReasoningEffort)
        assertEquals(0, settings.writes(Constants.PREF_AI_REASONING_EFFORT))
    }

    @Test
    fun `default effort is exposed only when the model supports it`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        // sampleCatalog 的默认模型给的是 low/medium，默认档位 medium → 可以显示括号
        assertEquals(AiReasoningEffort.Medium, state.value.effectiveDefaultReasoningEffort)
    }

    @Test
    fun `unsupported default effort is hidden instead of shown in parentheses`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        modelRepository.result = Result.success(
            AiModelCatalog(
                models = listOf(
                    AiModel(
                        alias = "narrow",
                        displayName = "Narrow",
                        reasoning = AiReasoning(
                            mode = AiReasoningMode.Effort,
                            efforts = listOf(AiReasoningEffort.Low),
                            // 后台全局值可能是模型没有的档位：此时不该把它显示出来
                            defaultEffort = AiReasoningEffort.High,
                        ),
                    ),
                ),
                defaultAlias = "narrow",
            ),
        )

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertNull(state.value.effectiveDefaultReasoningEffort)
        assertEquals(AiReasoningAvailability.Adjustable, state.value.reasoningAvailability)
    }

    @Test
    fun `connectivity test asks model to reply OK, records latency and refreshes usage`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        chatClient.onComplete = {
            nowMillis += 145L
            AiChatResult.Success(
                AiChatCompletion(
                    id = "c1",
                    model = "deepseek-chat",
                    content = "  OK \n",
                ),
            )
        }

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()
        val initialUsageFetches = usageRepository.fetchCount

        viewModel.testConnectivity()
        advanceUntilIdle()

        val sent = requireNotNull(chatClient.requests.singleOrNull())
        assertEquals(AiChatRole.User, sent.messages.single().role)
        assertTrue(sent.messages.single().content.contains("OK"))
        assertEquals(0, sent.maxRetriesOverride)
        assertEquals(
            AiConnectivityTestUiState.Success(reply = "OK", latencyMillis = 145L),
            viewModel.connectivityTest.value,
        )
        assertEquals(initialUsageFetches + 1, usageRepository.fetchCount)
        assertEquals(2, logs.size)
        assertEquals(false, logs[0].first)
        assertTrue(logs[0].second.contains("开始连通性测试"))
        assertEquals(false, logs[1].first)
        assertTrue(logs[1].second.contains("连通性测试成功") && logs[1].second.contains("latency=145ms"))
    }

    @Test
    fun `connectivity test exposes failure message and ignores duplicate clicks while testing`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        chatClient.delayMillis = 500L
        chatClient.onComplete = {
            AiChatResult.Failure(AiChatError.Timeout("模型响应超时", requestId = "req-to"))
        }

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        repeat(3) { viewModel.testConnectivity() }
        runCurrent()
        assertEquals(AiConnectivityTestUiState.Testing, viewModel.connectivityTest.value)
        assertEquals(1, chatClient.requests.size)

        advanceUntilIdle()
        assertEquals(AiConnectivityTestUiState.Failed("模型响应超时"), viewModel.connectivityTest.value)
        assertEquals(true, logs.last().first)
        assertTrue(logs.last().second.contains("连通性测试失败") && logs.last().second.contains("req-to"))
    }

    @Test
    fun `changing model or effort cancels active connectivity test and resets to Idle`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        chatClient.delayMillis = 1_000L

        val viewModel = createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.testConnectivity()
        runCurrent()
        assertEquals(AiConnectivityTestUiState.Testing, viewModel.connectivityTest.value)

        viewModel.selectModel("deepseek-reasoner")
        advanceUntilIdle()
        assertEquals(AiConnectivityTestUiState.Idle, viewModel.connectivityTest.value)
        assertTrue(logs.any { !it.first && it.second.contains("连通性测试已取消") })
    }

    @Test
    fun `connectivity test is disabled when catalog has no models`() = runTest(dispatcher) {
        settings.set(Constants.PREF_PRIVACY_DATA_ENABLED, "true")
        settings.set(Constants.PREF_AI_PROVIDER_ID, Constants.AI_PROVIDER_CLOUD)
        modelRepository.result = Result.success(AiModelCatalog())

        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertEquals(false, state.value.canTestConnectivity)
        viewModel.testConnectivity()
        advanceUntilIdle()
        assertTrue(chatClient.requests.isEmpty())
    }

    @Test
    fun `maxRetries defaults to 5, normalizes invalid values and persists clamped selection`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        val state = collectState(viewModel)
        advanceUntilIdle()

        assertEquals(5, state.value.maxRetries)

        settings.set(Constants.PREF_AI_MAX_RETRIES, "not_a_number")
        advanceUntilIdle()
        assertEquals(5, state.value.maxRetries)

        viewModel.selectMaxRetries(0)
        advanceUntilIdle()
        assertEquals("0", settings.value(Constants.PREF_AI_MAX_RETRIES))
        assertEquals(0, state.value.maxRetries)

        viewModel.selectMaxRetries(8)
        advanceUntilIdle()
        assertEquals("8", settings.value(Constants.PREF_AI_MAX_RETRIES))
        assertEquals(8, state.value.maxRetries)

        viewModel.selectMaxRetries(99)
        advanceUntilIdle()
        assertEquals("10", settings.value(Constants.PREF_AI_MAX_RETRIES))
        assertEquals(10, state.value.maxRetries)

        viewModel.selectMaxRetries(-5)
        advanceUntilIdle()
        assertEquals("0", settings.value(Constants.PREF_AI_MAX_RETRIES))
        assertEquals(0, state.value.maxRetries)
    }

    @Test
    fun `formatConnectivityReply collapses whitespace and truncates long responses`() {
        assertEquals("OK", formatConnectivityReply(" \n OK \t "))
        assertEquals("a b c", formatConnectivityReply("a\n  b\tc"))
        assertEquals(
            "12345678901234567890123456789012…",
            formatConnectivityReply("123456789012345678901234567890123"),
        )
    }

    private fun TestScope.createViewModel() = AiSettingsViewModel(
        repository = settings,
        usageRepository = usageRepository,
        modelRepository = modelRepository,
        chatClient = chatClient,
        clockNanos = { TimeUnit.MILLISECONDS.toNanos(nowMillis) },
        log = { isError, message -> logs += isError to message },
    )

    /** uiState 用 WhileSubscribed 预热，测试里需要真的有人订阅才会开始收上游。 */
    private fun TestScope.collectState(viewModel: AiSettingsViewModel): MutableStateFlow<AiSettingsUiState> {
        val holder = MutableStateFlow(AiSettingsUiState())
        backgroundScope.launch(dispatcher) {
            viewModel.uiState.collect { holder.value = it }
        }
        return holder
    }
}

private fun sampleCatalog() = AiModelCatalog(
    models = listOf(
        AiModel(
            alias = "deepseek-chat",
            displayName = "DeepSeek Chat",
            reasoning = AiReasoning(
                mode = AiReasoningMode.Effort,
                efforts = listOf(AiReasoningEffort.Low, AiReasoningEffort.Medium),
                defaultEffort = AiReasoningEffort.Medium,
            ),
        ),
        AiModel(
            alias = "deepseek-reasoner",
            displayName = "DeepSeek Reasoner",
            reasoning = AiReasoning(mode = AiReasoningMode.Fixed),
        ),
        AiModel(
            alias = "deepseek-lite",
            displayName = "DeepSeek Lite",
            reasoning = AiReasoning(mode = AiReasoningMode.None),
        ),
    ),
    defaultAlias = "deepseek-chat",
)

private class FakeModelRepository : AiModelRepository {
    var result: Result<AiModelCatalog> = Result.success(sampleCatalog())
    var fetchCount = 0
    var delayMillis = 0L

    override suspend fun fetchModels(): Result<AiModelCatalog> {
        fetchCount++
        delay(delayMillis)
        return result
    }
}

private class FakeUsageRepository : AiUsageRepository {
    var fetchCount = 0
    var fails = false
    var delayMillis = 0L

    override suspend fun fetchUsage(): Result<AiUsage> {
        fetchCount++
        delay(delayMillis)
        if (fails) return Result.failure(IllegalStateException("offline"))
        return Result.success(
            AiUsage(
                dailyQuota = 200_000,
                quotaUnlimited = false,
                usedTokens = 0,
                remainingTokens = 200_000,
                requestCount = 0,
                resetAt = null,
            ),
        )
    }
}

private class FakeSettingsRepository : SettingsRepository {
    private val preferences = mutableMapOf<String, MutableStateFlow<String?>>()
    private val writeCounts = mutableMapOf<String, Int>()

    fun set(key: String, value: String?) {
        preferences.getOrPut(key) { MutableStateFlow(null) }.value = value
    }

    fun value(key: String): String? = preferences[key]?.value

    fun writes(key: String): Int = writeCounts[key] ?: 0

    override fun observePreference(key: String): Flow<String?> =
        preferences.getOrPut(key) { MutableStateFlow(null) }

    override suspend fun setPreference(key: String, value: String) {
        preferences.getOrPut(key) { MutableStateFlow(null) }.value = value
        writeCounts[key] = (writeCounts[key] ?: 0) + 1
    }

    override fun observeTimetables(): Flow<List<TimetableSummary>> = emptyFlow()

    override fun observeTimetablePreviews(): Flow<List<TimetablePreview>> = emptyFlow()

    override suspend fun setRowHeight(timetableId: Long, rowHeight: Int) = Unit

    override suspend fun selectTimetable(timetableId: Long) = Unit

    override suspend fun renameTimetable(timetableId: Long, name: String) = Unit

    override suspend fun deleteTimetable(timetableId: Long) = Unit

    override fun isLiveCapsuleCustomizationAvailable(): Boolean = false

    override fun isWakeUpSimulationAvailable(): Boolean = false

    override fun isWakeUpProxyInstalled(): Boolean = false

    override suspend fun importLiveCapsuleIcon(uriString: String): Result<Unit> = Result.success(Unit)

    override suspend fun clearLiveCapsuleIcon() = Unit

    override suspend fun enableRemindersForTimetable(timetableId: Long) = Unit

    override suspend fun disableReminders() = Unit

    override suspend fun sendTestNotification() = Unit

    override fun scheduleTestReminder() = Unit
}

private class FakeAiChatClient : AiChatClient {
    val requests = mutableListOf<AiChatRequest>()
    var delayMillis = 0L
    var onComplete: (AiChatRequest) -> AiChatResult = {
        AiChatResult.Success(AiChatCompletion(id = "id", model = "m", content = "OK"))
    }

    override suspend fun complete(request: AiChatRequest): AiChatResult {
        requests += request
        delay(delayMillis)
        return onComplete(request)
    }

    override fun stream(request: AiChatRequest): Flow<AiChatStreamEvent> = emptyFlow()
}
