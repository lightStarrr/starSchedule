package com.star.schedule.feature.timetable.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class NewTimetableUiState(
    val aiImportEnabled: Boolean = false,
)

class NewTimetableViewModel(
    aiPreferenceSource: AiPreferenceSource,
) : ViewModel() {

    val uiState: StateFlow<NewTimetableUiState> = aiPreferenceSource
        .observeAiEnabled()
        .map { enabled -> NewTimetableUiState(aiImportEnabled = enabled) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = NewTimetableUiState(aiImportEnabled = false),
        )
}

class NewTimetableViewModelFactory(
    private val aiPreferenceSource: AiPreferenceSource,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(NewTimetableViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return NewTimetableViewModel(aiPreferenceSource) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
