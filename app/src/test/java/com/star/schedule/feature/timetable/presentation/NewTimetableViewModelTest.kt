package com.star.schedule.feature.timetable.presentation

import com.star.schedule.feature.ai.domain.AiPreferenceSnapshot
import com.star.schedule.feature.ai.domain.AiPreferenceSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NewTimetableViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `aiImportEnabled reflects AiPreferenceSource enabled state`() = runTest(dispatcher) {
        val source = FakeAiPreferenceSource(initialEnabled = false)
        val viewModel = NewTimetableViewModel(source)
        val states = mutableListOf<NewTimetableUiState>()
        val collectJob = backgroundScope.launch(dispatcher) {
            viewModel.uiState.collect { states += it }
        }

        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.aiImportEnabled)

        source.setEnabled(true)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.aiImportEnabled)

        source.setEnabled(false)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.aiImportEnabled)
        assertTrue(states.isNotEmpty())
        collectJob.cancel()
    }

    private class FakeAiPreferenceSource(initialEnabled: Boolean) : AiPreferenceSource {
        private val enabledFlow = MutableStateFlow(initialEnabled)

        fun setEnabled(enabled: Boolean) {
            enabledFlow.value = enabled
        }

        override fun observePreferences(): Flow<AiPreferenceSnapshot> =
            enabledFlow.map { AiPreferenceSnapshot() }

        override suspend fun currentPreferences(): AiPreferenceSnapshot = AiPreferenceSnapshot()

        override fun observeAiEnabled(): Flow<Boolean> = enabledFlow
    }
}
