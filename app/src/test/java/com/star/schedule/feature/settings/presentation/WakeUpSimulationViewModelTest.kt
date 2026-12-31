package com.star.schedule.feature.settings.presentation

import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.TimetablePreview
import com.star.schedule.feature.settings.domain.TimetableSummary
import com.star.schedule.feature.settings.domain.WakeUpProxyAsset
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadState
import com.star.schedule.feature.settings.domain.WakeUpProxyInstallerRepository
import com.star.schedule.integration.wakeup.WakeUpProxyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WakeUpSimulationViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val settings = FakeWakeUpSettingsRepository()
    private val proxyRepo = FakeWakeUpProxyRepository()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun enableSimulation_allowsNormalUpdateAndBlockedStatesAndKeepsRemindersEnabled() = runTest(dispatcher) {
        val viewModel = WakeUpSimulationViewModel(settings, proxyRepo)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // 未安装时允许打开总开关以展开下方模拟程序列表进行下载，但不会误打开导出或子项开关。
        viewModel.setSimulationMasterEnabled(true)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.simulationMasterEnabled)
        assertFalse(viewModel.uiState.value.wakeUpItemEnabled)
        assertEquals("false", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))
        assertEquals(0, settings.disableRemindersCount)

        // 未安装时仍禁止打开 WakeUp 子项开关。
        viewModel.setWakeUpItemEnabled(true)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.wakeUpItemEnabled)
        assertEquals("false", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))

        // 无法关联启动时，右侧开关与总开关依然可以正常开关，且不关闭课前提醒。
        settings.proxyState = WakeUpProxyState.AssociatedLaunchBlocked(proxyVersion = 2)
        viewModel.refreshProxyState()
        advanceUntilIdle()
        viewModel.setWakeUpItemEnabled(true)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.proxyInstalled)
        assertTrue(viewModel.uiState.value.simulationMasterEnabled)
        assertTrue(viewModel.uiState.value.wakeUpItemEnabled)
        assertEquals("true", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))
        assertEquals(0, settings.disableRemindersCount)

        // 关闭总开关暂停导出，但保留子项勾选状态。
        viewModel.setSimulationMasterEnabled(false)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.simulationMasterEnabled)
        assertTrue(viewModel.uiState.value.wakeUpItemEnabled)
        assertEquals("false", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))
        collectJob.cancel()
    }

    @Test
    fun dismissStartupHint_persistsPreference() = runTest(dispatcher) {
        val viewModel = WakeUpSimulationViewModel(settings, proxyRepo)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.startupHintDismissed)
        viewModel.dismissStartupHint()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.startupHintDismissed)
        assertEquals("true", settings.prefValue(Constants.PREF_WAKEUP_STARTUP_HINT_DISMISSED))
        collectJob.cancel()
    }

    @Test
    fun downloadAndInstall_requestsPermissionThenResumesInstallOnGrant() = runTest(dispatcher) {
        val viewModel = WakeUpSimulationViewModel(settings, proxyRepo)
        val effects = mutableListOf<WakeUpSimulationEffect>()
        val stateJob = launch { viewModel.uiState.collect {} }
        val effectJob = launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.refreshInstallPermission(granted = false)
        viewModel.downloadAndInstall()
        assertEquals(1, proxyRepo.startCount)

        proxyRepo.emitReady("/storage/updates/wakeup-proxy/wakeup-proxy-v1.2.0.apk")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.showInstallPermissionPrompt)
        assertTrue(effects.isEmpty())

        viewModel.confirmInstallPermission()
        advanceUntilIdle()
        assertEquals(listOf(WakeUpSimulationEffect.OpenInstallSettings), effects)

        viewModel.refreshInstallPermission(granted = true)
        advanceUntilIdle()
        assertEquals(
            listOf(
                WakeUpSimulationEffect.OpenInstallSettings,
                WakeUpSimulationEffect.StartInstall("/storage/updates/wakeup-proxy/wakeup-proxy-v1.2.0.apk"),
            ),
            effects,
        )

        // 用户安装完成回到页面后，清理临时 APK。
        settings.proxyState = WakeUpProxyState.Normal(proxyVersion = 2)
        viewModel.refreshProxyState()
        advanceUntilIdle()
        assertEquals(1, proxyRepo.clearCount)

        stateJob.cancel()
        effectJob.cancel()
    }

    @Test
    fun settingsViewModel_refreshesProxyStateOnResume() = runTest(dispatcher) {
        settings.proxyState = WakeUpProxyState.NotInstalled
        val settingsViewModel = SettingsViewModel(settings)
        val stateJob = launch { settingsViewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(WakeUpProxyState.NotInstalled, settingsViewModel.uiState.value.wakeUpProxyState)
        assertFalse(settingsViewModel.uiState.value.wakeUpProxyInstalled)

        settings.proxyState = WakeUpProxyState.Normal(proxyVersion = 2)
        settingsViewModel.refreshWakeUpProxyState()
        advanceUntilIdle()

        assertEquals(
            WakeUpProxyState.Normal(proxyVersion = 2),
            settingsViewModel.uiState.value.wakeUpProxyState,
        )
        assertTrue(settingsViewModel.uiState.value.wakeUpProxyInstalled)
        stateJob.cancel()
    }

    @Test
    fun settingsViewModel_allowsEnablingReminderAndSimulationTogether() = runTest(dispatcher) {
        settings.proxyState = WakeUpProxyState.Normal(proxyVersion = 2)
        settings.setTimetables(listOf(TimetableSummary(id = 1L, name = "默认课表", reminderTime = 15)))
        settings.setPreference(Constants.PREF_CURRENT_TIMETABLE, "1")
        val settingsViewModel = SettingsViewModel(settings)
        val stateJob = launch { settingsViewModel.uiState.collect {} }
        advanceUntilIdle()

        settingsViewModel.setWakeUpSimulation(true)
        advanceUntilIdle()
        assertTrue(settingsViewModel.uiState.value.wakeUpSimulationEnabled)
        assertEquals("true", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))
        assertEquals(0, settings.disableRemindersCount)

        settingsViewModel.setReminderEnabled(true)
        advanceUntilIdle()
        assertTrue(settingsViewModel.uiState.value.reminderEnabled)
        assertTrue(settingsViewModel.uiState.value.wakeUpSimulationEnabled)

        settingsViewModel.setWakeUpSimulation(true)
        advanceUntilIdle()
        assertTrue(settingsViewModel.uiState.value.reminderEnabled)
        assertTrue(settingsViewModel.uiState.value.wakeUpSimulationEnabled)
        assertEquals(0, settings.disableRemindersCount)
        stateJob.cancel()
    }

    @Test
    fun reminderSettingsViewModel_keepsSimulationEnabledWhenEnablingReminders() = runTest(dispatcher) {
        settings.setTimetables(listOf(TimetableSummary(id = 1L, name = "默认课表", reminderTime = 15)))
        settings.setPreference(Constants.PREF_CURRENT_TIMETABLE, "1")
        settings.setPreference(Constants.PREF_WAKEUP_SIMULATION_ENABLED, "true")
        val reminderViewModel = ReminderSettingsViewModel(settings, ioDispatcher = dispatcher)
        val stateJob = launch { reminderViewModel.uiState.collect {} }
        advanceUntilIdle()

        reminderViewModel.setReminderEnabled(true)
        advanceUntilIdle()

        assertTrue(reminderViewModel.uiState.value.reminderEnabled)
        assertEquals("true", settings.prefValue(Constants.PREF_WAKEUP_SIMULATION_ENABLED))
        stateJob.cancel()
    }

    private class FakeWakeUpSettingsRepository : SettingsRepository {
        private val prefs = mutableMapOf<String, MutableStateFlow<String?>>()
        private val timetables = MutableStateFlow<List<TimetableSummary>>(emptyList())
        var proxyState: WakeUpProxyState = WakeUpProxyState.NotInstalled
        var disableRemindersCount: Int = 0

        fun setTimetables(items: List<TimetableSummary>) {
            timetables.value = items
        }

        fun prefValue(key: String): String? = prefs[key]?.value

        private fun flowFor(key: String): MutableStateFlow<String?> =
            prefs.getOrPut(key) { MutableStateFlow(null) }

        override fun observeTimetables(): Flow<List<TimetableSummary>> = timetables

        override fun observeTimetablePreviews(): Flow<List<TimetablePreview>> = emptyFlow()

        override suspend fun setRowHeight(timetableId: Long, rowHeight: Int) = Unit

        override fun observePreference(key: String): Flow<String?> = flowFor(key)

        override suspend fun setPreference(key: String, value: String) {
            flowFor(key).value = value
        }

        override suspend fun selectTimetable(timetableId: Long) = Unit

        override suspend fun renameTimetable(timetableId: Long, name: String) = Unit

        override suspend fun deleteTimetable(timetableId: Long) = Unit

        override fun isLiveCapsuleCustomizationAvailable(): Boolean = false

        override fun isWakeUpSimulationAvailable(): Boolean = true

        override suspend fun inspectWakeUpProxyState(
            verifyAssociatedLaunch: Boolean,
        ): WakeUpProxyState = proxyState

        override suspend fun importLiveCapsuleIcon(uriString: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearLiveCapsuleIcon() = Unit

        override suspend fun enableRemindersForTimetable(timetableId: Long) {
            flowFor(Constants.PREF_REMINDER_ENABLED_TIMETABLE).value = timetableId.toString()
        }

        override suspend fun disableReminders() {
            disableRemindersCount += 1
            flowFor(Constants.PREF_REMINDER_ENABLED_TIMETABLE).value = ""
        }

        override suspend fun sendTestNotification() = Unit

        override fun scheduleTestReminder() = Unit
    }

    private class FakeWakeUpProxyRepository : WakeUpProxyInstallerRepository {
        private val _state = MutableStateFlow<WakeUpProxyDownloadState>(WakeUpProxyDownloadState.Idle)
        override val downloadState: StateFlow<WakeUpProxyDownloadState> = _state
        override val fallbackReleasePageUrl: String =
            "https://github.com/lightStarrr/starSchedule/releases/latest"

        var startCount = 0
        var cancelCount = 0
        var clearCount = 0

        override fun startDownload() {
            startCount += 1
            _state.value = WakeUpProxyDownloadState.FetchingRelease
        }

        override fun cancelDownload() {
            cancelCount += 1
            _state.value = WakeUpProxyDownloadState.Idle
        }

        override fun clearDownloadedApk() {
            clearCount += 1
            _state.value = WakeUpProxyDownloadState.Idle
        }

        fun emitReady(path: String) {
            _state.value = WakeUpProxyDownloadState.ReadyToInstall(
                asset = WakeUpProxyAsset(
                    tag = "v1.2.0",
                    fileName = "wakeup-proxy-v1.2.0.apk",
                    sizeBytes = 50_000L,
                    downloadUrl = "https://github.com/lightStarrr/starSchedule/releases/download/v1.2.0/wakeup-proxy-v1.2.0.apk",
                    releasePageUrl = "https://github.com/lightStarrr/starSchedule/releases/tag/v1.2.0",
                ),
                localPath = path,
            )
        }
    }
}
