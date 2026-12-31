package com.star.schedule.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.TimetableSummary
import com.star.schedule.integration.wakeup.WakeUpProxyState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val isLoading: Boolean = true,
    val timetables: List<TimetableSummary> = emptyList(),
    val currentTimetableId: Long? = null,
    val reminderEnabled: Boolean = false,
    val hideFromRecents: Boolean = false,
    val wakeUpSimulationAvailable: Boolean = false,
    val wakeUpProxyState: WakeUpProxyState = WakeUpProxyState.NotInstalled,
    val wakeUpSimulationEnabled: Boolean = false,
    val dataCollectionEnabled: Boolean = true,
) {
    val wakeUpProxyInstalled: Boolean
        get() = wakeUpProxyState.canToggleSimulation
}

private data class SettingsPreferences(
    val hideFromRecents: Boolean,
    val simulationMasterEnabled: Boolean,
    val wakeUpItemEnabled: Boolean,
    val dataCollectionEnabled: Boolean,
)

class SettingsViewModel(
    private val repository: SettingsRepository,
) : ViewModel() {
    private val simulationPrefs = combine(
        repository.observePreference(Constants.PREF_TIMETABLE_SIMULATION_ENABLED),
        repository.observePreference(Constants.PREF_WAKEUP_SIMULATION_ITEM_ENABLED),
        repository.observePreference(Constants.PREF_WAKEUP_SIMULATION_ENABLED),
    ) { masterValue, itemValue, legacyValue ->
        val legacyEnabled = legacyValue == "true"
        val masterEnabled = masterValue?.let { it == "true" } ?: legacyEnabled
        val itemEnabled = itemValue?.let { it == "true" } ?: legacyEnabled
        masterEnabled to itemEnabled
    }

    private val preferences = combine(
        repository.observePreference(Constants.PREF_HIDE_FROM_RECENTS),
        simulationPrefs,
        repository.observePreference(Constants.PREF_PRIVACY_DATA_ENABLED),
    ) { hideFromRecents, (masterEnabled, itemEnabled), dataCollection ->
        SettingsPreferences(
            hideFromRecents = hideFromRecents == "true",
            simulationMasterEnabled = masterEnabled,
            wakeUpItemEnabled = itemEnabled,
            dataCollectionEnabled = Constants.isDataCollectionEnabled(dataCollection),
        )
    }

    private val wakeUpSimulationAvailable = repository.isWakeUpSimulationAvailable()
    private val wakeUpProxyState = MutableStateFlow<WakeUpProxyState>(
        if (wakeUpSimulationAvailable) WakeUpProxyState.Checking else WakeUpProxyState.NotInstalled,
    )
    private var proxyProbeJob: Job? = null
    private var latestWakeUpItemEnabled: Boolean = false

    init {
        if (wakeUpSimulationAvailable) {
            refreshWakeUpProxyState()
        }
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.observeTimetables(),
        repository.observePreference(Constants.PREF_CURRENT_TIMETABLE),
        repository.observePreference(Constants.PREF_REMINDER_ENABLED_TIMETABLE),
        preferences,
        wakeUpProxyState,
    ) { timetables, currentIdValue, reminderIdValue, prefs, proxyState ->
        latestWakeUpItemEnabled = prefs.wakeUpItemEnabled
        val currentId = currentIdValue?.toLongOrNull()
        SettingsUiState(
            isLoading = false,
            timetables = timetables,
            currentTimetableId = currentId,
            reminderEnabled = currentId != null && currentId == reminderIdValue?.toLongOrNull(),
            hideFromRecents = prefs.hideFromRecents,
            wakeUpSimulationAvailable = wakeUpSimulationAvailable,
            wakeUpProxyState = proxyState,
            wakeUpSimulationEnabled = prefs.simulationMasterEnabled,
            dataCollectionEnabled = prefs.dataCollectionEnabled,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SettingsUiState(
            wakeUpSimulationAvailable = wakeUpSimulationAvailable,
            wakeUpProxyState = wakeUpProxyState.value,
        ),
    )

    fun refreshWakeUpProxyState() {
        if (!wakeUpSimulationAvailable) return
        proxyProbeJob?.cancel()
        proxyProbeJob = viewModelScope.launch {
            wakeUpProxyState.value = repository.inspectWakeUpProxyState(
                verifyAssociatedLaunch = false,
            )
        }
    }

    fun setReminderEnabled(enabled: Boolean) {
        val timetableId = uiState.value.currentTimetableId ?: return
        viewModelScope.launch {
            if (enabled) {
                repository.enableRemindersForTimetable(timetableId)
            } else {
                repository.disableReminders()
            }
        }
    }

    fun setHideFromRecents(enabled: Boolean) {
        viewModelScope.launch {
            repository.setPreference(Constants.PREF_HIDE_FROM_RECENTS, enabled.toString())
        }
    }

    fun setWakeUpSimulation(enabled: Boolean) {
        val proxyCanToggle = wakeUpProxyState.value.canToggleSimulation
        viewModelScope.launch {
            repository.setPreference(
                Constants.PREF_TIMETABLE_SIMULATION_ENABLED,
                enabled.toString(),
            )
            val nextItemEnabled = if (enabled && proxyCanToggle) {
                true
            } else {
                latestWakeUpItemEnabled
            }
            if (enabled && proxyCanToggle && !latestWakeUpItemEnabled) {
                repository.setPreference(
                    Constants.PREF_WAKEUP_SIMULATION_ITEM_ENABLED,
                    "true",
                )
            }
            repository.setPreference(
                Constants.PREF_WAKEUP_SIMULATION_ENABLED,
                (enabled && proxyCanToggle && nextItemEnabled).toString(),
            )
        }
    }

    fun setDataCollectionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setPreference(Constants.PREF_PRIVACY_DATA_ENABLED, enabled.toString())
        }
    }
}

class SettingsViewModelFactory(
    private val repository: SettingsRepository,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return SettingsViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
