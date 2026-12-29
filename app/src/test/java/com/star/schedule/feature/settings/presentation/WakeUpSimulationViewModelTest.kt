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
    fun enableSimulation_requiresInstalledProxyAndDisablesReminders() = runTest(dispatcher) {
        val viewModel = WakeUpSimulationViewModel(settings, proxyRepo)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // 未安装时禁止打开模拟开关。
        viewModel.setWakeUpSimulationEnabled(true)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.wakeUpSimulationEnabled)
        assertEquals(0, settings.disableRemindersCount)

        // 安装完成后刷新状态并开启开关，应同时关闭课前提醒。
        settings.proxyState = WakeUpProxyState.Installed
        viewModel.refreshProxyState()
        viewModel.setWakeUpSimulationEnabled(true)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.proxyInstalled)
        assertTrue(viewModel.uiState.value.wakeUpSimulationEnabled)
        assertEquals(1, settings.disableRemindersCount)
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
        settings.proxyState = WakeUpProxyState.Installed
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

        settings.proxyState = WakeUpProxyState.Installed
        settingsViewModel.refreshWakeUpProxyState()
        advanceUntilIdle()

        assertEquals(WakeUpProxyState.Installed, settingsViewModel.uiState.value.wakeUpProxyState)
        assertTrue(settingsViewModel.uiState.value.wakeUpProxyInstalled)
        stateJob.cancel()
    }

    private class FakeWakeUpSettingsRepository : SettingsRepository {
        private val prefs = mutableMapOf<String, MutableStateFlow<String?>>()
        var proxyState: WakeUpProxyState = WakeUpProxyState.NotInstalled
        var disableRemindersCount: Int = 0

        fun prefValue(key: String): String? = prefs[key]?.value

        private fun flowFor(key: String): MutableStateFlow<String?> =
            prefs.getOrPut(key) { MutableStateFlow(null) }

        override fun observeTimetables(): Flow<List<TimetableSummary>> =
            MutableStateFlow(emptyList())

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

        override fun isWakeUpProxyInstalled(): Boolean = proxyState == WakeUpProxyState.Installed

        override fun getWakeUpProxyState(): WakeUpProxyState = proxyState

        override suspend fun importLiveCapsuleIcon(uriString: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearLiveCapsuleIcon() = Unit

        override suspend fun enableRemindersForTimetable(timetableId: Long) = Unit

        override suspend fun disableReminders() {
            disableRemindersCount += 1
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
