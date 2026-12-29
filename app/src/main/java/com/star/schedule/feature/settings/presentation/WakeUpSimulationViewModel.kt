package com.star.schedule.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadState
import com.star.schedule.feature.settings.domain.WakeUpProxyInstallerRepository
import com.star.schedule.integration.wakeup.WakeUpProxyState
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
    val wakeUpSimulationEnabled: Boolean = false,
    val proxyState: WakeUpProxyState = WakeUpProxyState.NotInstalled,
    val startupHintDismissed: Boolean = false,
    val downloadState: WakeUpProxyDownloadState = WakeUpProxyDownloadState.Idle,
    val showInstallPermissionPrompt: Boolean = false,
    val notice: WakeUpSimulationNotice? = null,
) {
    val proxyInstalled: Boolean
        get() = proxyState == WakeUpProxyState.Installed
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

class WakeUpSimulationViewModel(
    private val settingsRepository: SettingsRepository,
    private val proxyRepository: WakeUpProxyInstallerRepository,
) : ViewModel() {

    private val proxyState = MutableStateFlow(settingsRepository.getWakeUpProxyState())
    private val promptState = MutableStateFlow(WakeUpPromptState())
    private val _effects = MutableSharedFlow<WakeUpSimulationEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<WakeUpSimulationEffect> = _effects.asSharedFlow()

    private var canRequestPackageInstalls = false
    private var autoInstallPending = false
    private var noticeToken = 0L

    val uiState: StateFlow<WakeUpSimulationUiState> = combine(
        settingsRepository.observePreference(Constants.PREF_WAKEUP_SIMULATION_ENABLED),
        settingsRepository.observePreference(Constants.PREF_WAKEUP_STARTUP_HINT_DISMISSED),
        proxyState,
        proxyRepository.downloadState,
        promptState,
    ) { enabledValue, hintDismissedValue, currentProxyState, downloadState, prompts ->
        WakeUpSimulationUiState(
            isLoading = false,
            wakeUpSimulationEnabled = enabledValue == "true",
            proxyState = currentProxyState,
            startupHintDismissed = hintDismissedValue == "true",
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

    fun refreshProxyState() {
        val updated = settingsRepository.getWakeUpProxyState()
        proxyState.value = updated
        if (updated == WakeUpProxyState.Installed) {
            autoInstallPending = false
            promptState.value = promptState.value.copy(showInstallPermissionPrompt = false)
            if (proxyRepository.downloadState.value is WakeUpProxyDownloadState.ReadyToInstall) {
                proxyRepository.clearDownloadedApk()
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

    fun setWakeUpSimulationEnabled(enabled: Boolean) {
        if (enabled && proxyState.value != WakeUpProxyState.Installed) return
        viewModelScope.launch {
            if (enabled) {
                settingsRepository.disableReminders()
            }
            settingsRepository.setPreference(
                Constants.PREF_WAKEUP_SIMULATION_ENABLED,
                enabled.toString(),
            )
        }
    }

    fun dismissStartupHint() {
        viewModelScope.launch {
            settingsRepository.setPreference(Constants.PREF_WAKEUP_STARTUP_HINT_DISMISSED, "true")
        }
    }

    fun downloadAndInstall() {
        if (proxyState.value == WakeUpProxyState.SignatureMismatch) return
        val current = proxyRepository.downloadState.value
        if (current is WakeUpProxyDownloadState.ReadyToInstall) {
            requestInstall(current.localPath)
            return
        }
        autoInstallPending = true
        proxyRepository.startDownload()
    }

    fun redownload() {
        if (proxyState.value == WakeUpProxyState.SignatureMismatch) return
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
