package com.star.schedule.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadState
import com.star.schedule.feature.settings.domain.WakeUpProxyInstallerRepository
import com.star.schedule.integration.wakeup.WakeUpProxyState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class WakeUpSimulationMessage {
    OpenBrowserFailed,
    OpenSettingsFailed,
    InstallLaunchFailed,
    UninstallLaunchFailed,
}

data class WakeUpSimulationNotice(
    val token: Long,
    val message: WakeUpSimulationMessage,
)

data class WakeUpSimulationUiState(
    val isLoading: Boolean = true,
    val simulationMasterEnabled: Boolean = false,
    val wakeUpItemEnabled: Boolean = false,
    val proxyState: WakeUpProxyState = WakeUpProxyState.Checking,
    val startupHintDismissed: Boolean = false,
    val downloadState: WakeUpProxyDownloadState = WakeUpProxyDownloadState.Idle,
    val showInstallPermissionPrompt: Boolean = false,
    val notice: WakeUpSimulationNotice? = null,
) {
    /** 向后兼容别名：顶部总开关是否允许操作（正常 / 有更新 / 无法关联启动均可正常开关）。 */
    val proxyInstalled: Boolean
        get() = proxyState.canToggleSimulation

    /** 有效模拟状态：总开关与 WakeUp 项均开启且辅助程序可用。 */
    val wakeUpSimulationEnabled: Boolean
        get() = simulationMasterEnabled && wakeUpItemEnabled
}

sealed interface WakeUpSimulationEffect {
    data class StartInstall(val localPath: String) : WakeUpSimulationEffect
    data object OpenInstallSettings : WakeUpSimulationEffect
    data class OpenReleasePage(val url: String) : WakeUpSimulationEffect
    data object UninstallConflictingApp : WakeUpSimulationEffect
}

private data class WakeUpPromptState(
    val showInstallPermissionPrompt: Boolean = false,
    val notice: WakeUpSimulationNotice? = null,
)

private data class SimulationSwitchPrefs(
    val masterEnabled: Boolean,
    val wakeUpItemEnabled: Boolean,
    val startupHintDismissed: Boolean,
)

class WakeUpSimulationViewModel(
    private val settingsRepository: SettingsRepository,
    private val proxyRepository: WakeUpProxyInstallerRepository,
) : ViewModel() {

    private val proxyState = MutableStateFlow<WakeUpProxyState>(WakeUpProxyState.Checking)
    private val promptState = MutableStateFlow(WakeUpPromptState())
    private val _effects = MutableSharedFlow<WakeUpSimulationEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<WakeUpSimulationEffect> = _effects.asSharedFlow()

    private var canRequestPackageInstalls = false
    private var autoInstallPending = false
    private var noticeToken = 0L
    private var proxyProbeJob: Job? = null

    private val switchPrefs = combine(
        settingsRepository.observePreference(Constants.PREF_TIMETABLE_SIMULATION_ENABLED),
        settingsRepository.observePreference(Constants.PREF_WAKEUP_SIMULATION_ITEM_ENABLED),
        settingsRepository.observePreference(Constants.PREF_WAKEUP_SIMULATION_ENABLED),
        settingsRepository.observePreference(Constants.PREF_WAKEUP_STARTUP_HINT_DISMISSED),
    ) { masterValue, itemValue, legacyValue, hintDismissedValue ->
        val legacyEnabled = legacyValue == "true"
        SimulationSwitchPrefs(
            masterEnabled = masterValue?.let { it == "true" } ?: legacyEnabled,
            wakeUpItemEnabled = itemValue?.let { it == "true" } ?: legacyEnabled,
            startupHintDismissed = hintDismissedValue == "true",
        )
    }

    val uiState: StateFlow<WakeUpSimulationUiState> = combine(
        switchPrefs,
        proxyState,
        proxyRepository.downloadState,
        promptState,
    ) { prefs, currentProxyState, downloadState, prompts ->
        WakeUpSimulationUiState(
            isLoading = false,
            simulationMasterEnabled = prefs.masterEnabled,
            wakeUpItemEnabled = prefs.wakeUpItemEnabled,
            proxyState = currentProxyState,
            startupHintDismissed = prefs.startupHintDismissed,
            downloadState = downloadState,
            showInstallPermissionPrompt = prompts.showInstallPermissionPrompt,
            notice = prompts.notice,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        WakeUpSimulationUiState(
            proxyState = proxyState.value,
            downloadState = proxyRepository.downloadState.value,
        ),
    )

    init {
        refreshProxyState()
        viewModelScope.launch {
            proxyRepository.downloadState.collect { state ->
                when (state) {
                    is WakeUpProxyDownloadState.ReadyToInstall -> {
                        if (autoInstallPending) {
                            requestInstall(state.localPath)
                        }
                    }

                    is WakeUpProxyDownloadState.Idle,
                    is WakeUpProxyDownloadState.Failed,
                    -> {
                        autoInstallPending = false
                    }

                    is WakeUpProxyDownloadState.FetchingRelease,
                    is WakeUpProxyDownloadState.Downloading,
                    is WakeUpProxyDownloadState.Verifying,
                    -> Unit
                }
            }
        }
    }

    fun refreshProxyState(showCheckingIndicator: Boolean = false) {
        proxyProbeJob?.cancel()
        if (showCheckingIndicator) {
            proxyState.value = WakeUpProxyState.Checking
        }
        proxyProbeJob = viewModelScope.launch {
            val updated = settingsRepository.inspectWakeUpProxyState(
                verifyAssociatedLaunch = true,
            )
            proxyState.value = updated
            if (updated is WakeUpProxyState.Normal) {
                autoInstallPending = false
                promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
                if (proxyRepository.downloadState.value is WakeUpProxyDownloadState.ReadyToInstall) {
                    proxyRepository.clearDownloadedApk()
                }
            }
        }
    }

    fun refreshInstallPermission(granted: Boolean) {
        canRequestPackageInstalls = granted
        if (!granted || !autoInstallPending) return
        promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
        val ready = proxyRepository.downloadState.value as? WakeUpProxyDownloadState.ReadyToInstall
            ?: return
        autoInstallPending = false
        _effects.tryEmit(WakeUpSimulationEffect.StartInstall(ready.localPath))
    }

    /** 切换顶部「启用模拟其他课表」总开关（始终允许开关以展开下方可用模拟程序列表）。 */
    fun setSimulationMasterEnabled(enabled: Boolean) {
        val currentItemEnabled = uiState.value.wakeUpItemEnabled
        val proxyCanToggle = proxyState.value.canToggleSimulation
        viewModelScope.launch {
            settingsRepository.setPreference(
                Constants.PREF_TIMETABLE_SIMULATION_ENABLED,
                enabled.toString(),
            )
            val effectiveItem = if (enabled && proxyCanToggle && !currentItemEnabled) {
                settingsRepository.setPreference(
                    Constants.PREF_WAKEUP_SIMULATION_ITEM_ENABLED,
                    "true",
                )
                true
            } else {
                currentItemEnabled
            }
            settingsRepository.setPreference(
                Constants.PREF_WAKEUP_SIMULATION_ENABLED,
                (enabled && proxyCanToggle && effectiveItem).toString(),
            )
        }
    }

    /** 切换列表中「WakeUp课程表」的开关（正常、有更新、无法关联启动均可正常切换）。 */
    fun setWakeUpItemEnabled(enabled: Boolean) {
        if (enabled && !proxyState.value.canToggleSimulation) return
        val currentMaster = uiState.value.simulationMasterEnabled
        viewModelScope.launch {
            settingsRepository.setPreference(
                Constants.PREF_WAKEUP_SIMULATION_ITEM_ENABLED,
                enabled.toString(),
            )
            val effectiveMaster = if (enabled && !currentMaster) {
                settingsRepository.setPreference(
                    Constants.PREF_TIMETABLE_SIMULATION_ENABLED,
                    "true",
                )
                true
            } else {
                currentMaster
            }
            settingsRepository.setPreference(
                Constants.PREF_WAKEUP_SIMULATION_ENABLED,
                (effectiveMaster && enabled).toString(),
            )
        }
    }

    /** 兼容旧调用入口：等价于切换总开关。 */
    fun setWakeUpSimulationEnabled(enabled: Boolean) = setSimulationMasterEnabled(enabled)

    fun dismissStartupHint() {
        viewModelScope.launch {
            settingsRepository.setPreference(Constants.PREF_WAKEUP_STARTUP_HINT_DISMISSED, "true")
        }
    }

    fun downloadAndInstall() {
        if (proxyState.value.isConflict) return
        val current = proxyRepository.downloadState.value
        if (current is WakeUpProxyDownloadState.ReadyToInstall) {
            requestInstall(current.localPath)
            return
        }
        autoInstallPending = true
        proxyRepository.startDownload()
    }

    fun redownload() {
        if (proxyState.value.isConflict) return
        proxyRepository.clearDownloadedApk()
        autoInstallPending = true
        proxyRepository.startDownload()
    }

    fun cancelDownload() {
        autoInstallPending = false
        promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
        proxyRepository.cancelDownload()
    }

    fun openReleasePage() {
        val url = when (val current = proxyRepository.downloadState.value) {
            is WakeUpProxyDownloadState.Downloading -> current.asset.releasePageUrl
            is WakeUpProxyDownloadState.Verifying -> current.asset.releasePageUrl
            is WakeUpProxyDownloadState.ReadyToInstall -> current.asset.releasePageUrl
            is WakeUpProxyDownloadState.Failed ->
                current.releasePageUrl ?: proxyRepository.fallbackReleasePageUrl
            WakeUpProxyDownloadState.Idle,
            WakeUpProxyDownloadState.FetchingRelease,
            -> proxyRepository.fallbackReleasePageUrl
        }
        _effects.tryEmit(WakeUpSimulationEffect.OpenReleasePage(url))
    }

    fun requestUninstallConflictingApp() {
        _effects.tryEmit(WakeUpSimulationEffect.UninstallConflictingApp)
    }

    fun confirmInstallPermission() {
        promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
        _effects.tryEmit(WakeUpSimulationEffect.OpenInstallSettings)
    }

    fun dismissInstallPermission() {
        autoInstallPending = false
        promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
    }

    fun notifyMessage(message: WakeUpSimulationMessage) {
        noticeToken += 1
        promptState.value = promptState.value.copy(
            notice = WakeUpSimulationNotice(token = noticeToken, message = message),
        )
    }

    fun onNoticeShown(token: Long) {
        if (promptState.value.notice?.token == token) {
            promptState.value = promptState.value.copy(notice = null)
        }
    }

    private fun requestInstall(localPath: String) {
        if (canRequestPackageInstalls) {
            autoInstallPending = false
            promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
            _effects.tryEmit(WakeUpSimulationEffect.StartInstall(localPath))
        } else {
            autoInstallPending = true
            promptState.value = promptState.value.copy(showInstallPermissionPrompt = true)
        }
    }
}

class WakeUpSimulationViewModelFactory(
    private val settingsRepository: SettingsRepository,
    private val proxyRepository: WakeUpProxyInstallerRepository,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(WakeUpSimulationViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return WakeUpSimulationViewModel(settingsRepository, proxyRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
