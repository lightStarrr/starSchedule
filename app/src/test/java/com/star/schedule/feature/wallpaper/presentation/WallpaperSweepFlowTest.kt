package com.star.schedule.feature.wallpaper.presentation

import com.star.schedule.core.common.Constants
import com.star.schedule.core.database.LessonTimeApplySnapshot
import com.star.schedule.core.database.entity.DayNoteEntity
import com.star.schedule.core.database.entity.LessonTimeEntity
import com.star.schedule.core.database.entity.LessonTimeTemplateEntity
import com.star.schedule.core.database.entity.LessonTimeTemplateItemEntity
import com.star.schedule.core.database.entity.TimetableEntity
import com.star.schedule.core.model.ScheduledCourse
import com.star.schedule.feature.schedule.domain.ScheduleRepository
import com.star.schedule.feature.schedule.presentation.ScheduleHomeViewModel
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.TimetablePreview
import com.star.schedule.feature.settings.domain.TimetableSummary
import com.star.schedule.feature.timetable.presentation.TimetableSettingsUiState
import com.star.schedule.feature.timetable.presentation.TimetableSettingsViewModel
import com.star.schedule.feature.wallpaper.domain.CachedWallpaper
import com.star.schedule.feature.wallpaper.domain.RecentWallpaper
import com.star.schedule.feature.wallpaper.domain.StagedWallpaper
import com.star.schedule.feature.wallpaper.domain.SweepDirection
import com.star.schedule.feature.wallpaper.domain.SweepTarget
import com.star.schedule.feature.wallpaper.domain.WallpaperBlurSpec
import com.star.schedule.feature.wallpaper.domain.WallpaperDesign
import com.star.schedule.feature.wallpaper.domain.WallpaperRepository
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WallpaperSweepFlowTest {

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        WallpaperSweepStore.pendingEvent.value?.let { WallpaperSweepStore.consume(it.id) }
    }

    @After
    fun tearDown() {
        WallpaperSweepStore.pendingEvent.value?.let { WallpaperSweepStore.consume(it.id) }
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting recent wallpaper in timetable settings triggers bottom sweep on preview card`() = runTest {
        val wallpaperRepo = FakeSweepWallpaperRepository()
        val settingsRepo = FakeSweepSettingsRepository(
            currentTimetableId = 1L,
            previews = listOf(
                TimetablePreview(
                    id = 1L,
                    name = "秋季课表",
                    hasWeekendCourses = false,
                    rowHeight = 60,
                    startDate = "2026-09-07",
                    blocks = emptyList(),
                ),
            ),
        )
        val viewModel = TimetableSettingsViewModel(settingsRepo, wallpaperRepo)
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()

        val newDesign = WallpaperDesign(solidArgb = 0xFF2563EB.toInt())
        viewModel.selectRecent(1L, RecentWallpaper.Generated(newDesign))
        advanceUntilIdle()

        val sweep = viewModel.uiState.value.sweepEvent
        assertNotNull(sweep)
        assertEquals(1L, sweep!!.timetableId)
        assertEquals(SweepTarget.TIMETABLE_SETTINGS_PREVIEW, sweep.target)
        assertEquals(SweepDirection.BOTTOM, sweep.direction)
        assertEquals(WallpaperState.None, sweep.previousWallpaper)
        assertEquals(WallpaperState.Generated(newDesign), sweep.newWallpaper)

        viewModel.consumeSweepEvent(sweep.id)
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.sweepEvent)
        collectJob.cancel()
    }

    @Test
    fun `applying wallpaper from preview routes to home when target is current timetable`() = runTest {
        val wallpaperRepo = FakeSweepWallpaperRepository()
        val scheduleRepo = FakeSweepScheduleRepository(currentTimetableId = 10L)
        val design = WallpaperDesign(solidArgb = 0xFF10B981.toInt())
        val viewModel = WallpaperPreviewViewModel(
            timetableId = 10L,
            imageUriString = null,
            scheduleRepository = scheduleRepo,
            wallpaperRepository = wallpaperRepo,
            initialDesign = design,
        )
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()

        viewModel.apply(blur = null)
        advanceUntilIdle()

        val state = viewModel.uiState.value as WallpaperPreviewUiState.Ready
        assertTrue(state.applied)
        assertEquals(SweepTarget.SCHEDULE_HOME, state.appliedDestination)

        val published = WallpaperSweepStore.pendingEvent.value
        assertNotNull(published)
        assertEquals(10L, published!!.timetableId)
        assertEquals(SweepTarget.SCHEDULE_HOME, published.target)
        assertEquals(SweepDirection.TOP, published.direction)
        assertEquals(WallpaperState.Generated(design), published.newWallpaper)
        collectJob.cancel()
    }

    @Test
    fun `applying wallpaper from preview routes to timetable settings when target is non-current timetable`() = runTest {
        val wallpaperRepo = FakeSweepWallpaperRepository()
        val scheduleRepo = FakeSweepScheduleRepository(currentTimetableId = 10L)
        val design = WallpaperDesign(solidArgb = 0xFFF59E0B.toInt())
        val viewModel = WallpaperPreviewViewModel(
            timetableId = 20L,
            imageUriString = null,
            scheduleRepository = scheduleRepo,
            wallpaperRepository = wallpaperRepo,
            initialDesign = design,
        )
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()

        viewModel.apply(blur = null)
        advanceUntilIdle()

        val state = viewModel.uiState.value as WallpaperPreviewUiState.Ready
        assertTrue(state.applied)
        assertEquals(SweepTarget.TIMETABLE_SETTINGS_PREVIEW, state.appliedDestination)

        val published = WallpaperSweepStore.pendingEvent.value
        assertNotNull(published)
        assertEquals(20L, published!!.timetableId)
        assertEquals(SweepTarget.TIMETABLE_SETTINGS_PREVIEW, published.target)
        assertEquals(SweepDirection.TOP, published.direction)
        collectJob.cancel()
    }

    @Test
    fun `selecting recent wallpaper never emits intermediate state with new pending wallpaper before sweep event`() = runTest {
        val wallpaperRepo = FakeSweepWallpaperRepository(delayApplyMillis = 200L)
        val settingsRepo = FakeSweepSettingsRepository(
            currentTimetableId = 1L,
            previews = listOf(
                TimetablePreview(
                    id = 1L,
                    name = "秋季课表",
                    hasWeekendCourses = false,
                    rowHeight = 60,
                    startDate = "2026-09-07",
                    blocks = emptyList(),
                ),
            ),
        )
        val viewModel = TimetableSettingsViewModel(settingsRepo, wallpaperRepo)
        val emissions = mutableListOf<TimetableSettingsUiState>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { emissions.add(it) }
        }
        advanceUntilIdle()
        emissions.clear()

        val firstRecent = RecentWallpaper.Generated(WallpaperDesign(solidArgb = 0xFF2563EB.toInt()))
        viewModel.selectRecent(1L, firstRecent)
        advanceUntilIdle()

        // 任何已经携带乐观选中项 firstRecent 的发射帧，必须同时携带对应的 sweepEvent，绝不能先跳新壁纸再补发事件。
        val firstPendingStates = emissions.filter { it.pendingWallpapers[1L] == firstRecent }
        assertTrue(firstPendingStates.isNotEmpty())
        assertTrue(firstPendingStates.all { it.sweepEvent != null && it.sweepEvent?.newWallpaper == WallpaperState.Generated(firstRecent.design) })

        val firstSweepId = viewModel.uiState.value.sweepEvent!!.id
        viewModel.consumeSweepEvent(firstSweepId)
        advanceUntilIdle()
        emissions.clear()

        val secondRecent = RecentWallpaper.Generated(WallpaperDesign(solidArgb = 0xFFDB2777.toInt()))
        viewModel.selectRecent(1L, secondRecent)
        advanceUntilIdle()

        val secondPendingStates = emissions.filter { it.pendingWallpapers[1L] == secondRecent }
        assertTrue(secondPendingStates.isNotEmpty())
        assertTrue(
            secondPendingStates.all {
                it.sweepEvent != null &&
                    it.sweepEvent?.previousWallpaper == WallpaperState.Generated(firstRecent.design) &&
                    it.sweepEvent?.newWallpaper == WallpaperState.Generated(secondRecent.design)
            },
        )
        collectJob.cancel()
    }

    @Test
    fun `home view model seeds pending sweep target photo instead of blank none while io observe is still loading`() = runTest {
        val photoWallpaper = WallpaperState.Ready(
            localPath = "/data/user/0/com.star.schedule/files/wallpapers/photo.jpg",
            contentHash = "abc123hash",
            seedArgb = 0xFF0EA5E9.toInt(),
            scrimEnabled = true,
        )
        WallpaperSweepStore.publish(
            timetableId = 1L,
            target = SweepTarget.SCHEDULE_HOME,
            previousWallpaper = WallpaperState.None,
            newWallpaper = photoWallpaper,
            direction = SweepDirection.TOP,
        )

        // 模拟照片壁纸流仍在 IO 线程做哈希校验尚未吐出首帧的场景（emptyFlow 不发射）。
        val wallpaperRepo = FakeSweepWallpaperRepository(silentObserve = true)
        val scheduleRepo = FakeSweepScheduleRepository(currentTimetableId = 1L)
        val homeViewModel = ScheduleHomeViewModel(scheduleRepo, wallpaperRepo)
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            homeViewModel.uiState.collect {}
        }
        advanceUntilIdle()

        val state = homeViewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(photoWallpaper, state.wallpaperState)
        assertNotNull(state.sweepEvent)
        collectJob.cancel()
    }

    @Test
    fun `sweep capture gate blocks ready state while async wallpaper bitmaps are pending`() {
        val gate = SweepCaptureGate(initiallyRecorded = false)
        assertTrue(gate.isContentReady)
        assertFalse(gate.recordedReadyFrame)

        gate.acquirePending()
        assertFalse(gate.isContentReady)

        gate.recordedReadyFrame = true
        gate.acquirePending()
        assertFalse(gate.isContentReady)
        assertFalse(gate.recordedReadyFrame)

        gate.releasePending()
        assertFalse(gate.isContentReady)
        gate.releasePending()
        assertTrue(gate.isContentReady)
    }
}

private class FakeSweepWallpaperRepository(
    private val delayApplyMillis: Long = 0L,
    private val silentObserve: Boolean = false,
) : WallpaperRepository {
    private val states = HashMap<Long, MutableStateFlow<WallpaperState>>()
    private val recents = MutableStateFlow<List<RecentWallpaper>>(listOf(RecentWallpaper.Default))

    private fun stateFlow(timetableId: Long): MutableStateFlow<WallpaperState> =
        states.getOrPut(timetableId) { MutableStateFlow(WallpaperState.None) }

    override fun observe(timetableId: Long): Flow<WallpaperState> =
        if (silentObserve) emptyFlow() else stateFlow(timetableId)
    override fun observeRecents(): Flow<List<RecentWallpaper>> = recents
    override fun observeCachedWallpapers(): Flow<List<CachedWallpaper>> = flowOf(emptyList())
    override suspend fun deleteCachedWallpaper(wallpaper: RecentWallpaper): Result<Unit> = Result.success(Unit)
    override suspend fun importFromUri(timetableId: Long, uriString: String): Result<Unit> = Result.success(Unit)
    override suspend fun stagePreview(uriString: String): Result<StagedWallpaper> =
        Result.failure(UnsupportedOperationException())

    override fun discardStaged(path: String) = Unit

    override suspend fun applyStaged(
        timetableId: Long,
        stagedPath: String,
        blur: WallpaperBlurSpec?,
        scrimEnabled: Boolean,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun applyRecent(timetableId: Long, recent: RecentWallpaper): Result<Unit> {
        if (delayApplyMillis > 0L) {
            kotlinx.coroutines.delay(delayApplyMillis)
        }
        stateFlow(timetableId).value = when (recent) {
            RecentWallpaper.Default -> WallpaperState.None
            is RecentWallpaper.Generated -> WallpaperState.Generated(recent.design)
            is RecentWallpaper.Image -> WallpaperState.Ready(
                localPath = recent.path,
                contentHash = recent.contentHash,
                seedArgb = recent.seedArgb,
                scrimEnabled = recent.scrimEnabled,
            )
        }
        return Result.success(Unit)
    }

    override suspend fun applyDesign(timetableId: Long, design: WallpaperDesign): Result<Unit> {
        stateFlow(timetableId).value = WallpaperState.Generated(design)
        return Result.success(Unit)
    }

    override suspend fun clear(timetableId: Long) {
        stateFlow(timetableId).value = WallpaperState.None
    }
}

private class FakeSweepSettingsRepository(
    currentTimetableId: Long,
    previews: List<TimetablePreview>,
) : SettingsRepository {
    private val previewsFlow = MutableStateFlow(previews)
    private val currentFlow = MutableStateFlow<String?>(currentTimetableId.toString())

    override fun observeTimetables(): Flow<List<TimetableSummary>> = emptyFlow()
    override fun observeTimetablePreviews(): Flow<List<TimetablePreview>> = previewsFlow
    override suspend fun setRowHeight(timetableId: Long, rowHeight: Int) = Unit
    override fun observePreference(key: String): Flow<String?> =
        if (key == Constants.PREF_CURRENT_TIMETABLE) currentFlow else flowOf(null)

    override suspend fun setPreference(key: String, value: String) {
        if (key == Constants.PREF_CURRENT_TIMETABLE) currentFlow.value = value
    }

    override suspend fun selectTimetable(timetableId: Long) {
        currentFlow.value = timetableId.toString()
    }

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

private class FakeSweepScheduleRepository(
    currentTimetableId: Long?,
) : ScheduleRepository {
    private val currentFlow = MutableStateFlow(currentTimetableId)

    override fun observeCurrentTimetableId(): Flow<Long?> = currentFlow
    override fun observeTimetable(timetableId: Long): Flow<TimetableEntity?> =
        flowOf(TimetableEntity(id = timetableId, name = "课表$timetableId", startDate = "2026-09-07"))

    override fun observeCourses(timetableId: Long): Flow<List<ScheduledCourse>> = flowOf(emptyList())
    override fun observeLessonTimes(timetableId: Long): Flow<List<LessonTimeEntity>> = flowOf(emptyList())
    override suspend fun insertLessonTime(lessonTime: LessonTimeEntity): Long = 0L
    override suspend fun updateLessonTime(lessonTime: LessonTimeEntity) = Unit
    override suspend fun deleteLessonTime(lessonTime: LessonTimeEntity) = Unit
    override suspend fun getLessonTimeTemplateIdByName(name: String): Long? = null
    override suspend fun saveLessonTimeTemplateFromTimetable(
        timetableId: Long,
        name: String,
        overwrite: Boolean,
    ): Long = 0L

    override fun observeLessonTimeTemplates(): Flow<List<LessonTimeTemplateEntity>> = emptyFlow()
    override fun observeLessonTimeTemplateItems(): Flow<List<LessonTimeTemplateItemEntity>> = emptyFlow()
    override suspend fun getLessonTimeTemplateByIdOnce(templateId: Long): LessonTimeTemplateEntity? = null
    override suspend fun getLessonTimeTemplateItemsOnce(templateId: Long): List<LessonTimeTemplateItemEntity> =
        emptyList()

    override suspend fun saveLessonTimeTemplateFromItems(
        templateName: String,
        lessonTimes: List<LessonTimeTemplateItemEntity>,
        overwrite: Boolean,
    ): Long = 0L

    override suspend fun replaceLessonTimeTemplate(
        template: LessonTimeTemplateEntity,
        items: List<LessonTimeTemplateItemEntity>,
    ) = Unit

    override suspend fun deleteLessonTimeTemplate(template: LessonTimeTemplateEntity) = Unit
    override suspend fun applyLessonTimeTemplateToTimetable(
        timetableId: Long,
        templateId: Long,
    ): LessonTimeApplySnapshot? = null

    override suspend fun restoreAppliedLessonTimeTemplate(snapshot: LessonTimeApplySnapshot) = Unit
    override suspend fun restoreLessonTimeTemplate(
        template: LessonTimeTemplateEntity,
        items: List<LessonTimeTemplateItemEntity>,
    ) = Unit

    override fun observeDayNotes(timetableId: Long): Flow<List<DayNoteEntity>> = emptyFlow()
    override suspend fun upsertDayNote(note: DayNoteEntity): Long = 0L
    override suspend fun deleteDayNote(timetableId: Long, date: String) = Unit
}
