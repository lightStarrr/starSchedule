package com.star.schedule.feature.timetable.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.core.common.Constants
import com.star.schedule.feature.settings.domain.SettingsRepository
import com.star.schedule.feature.settings.domain.TimetablePreview
import com.star.schedule.feature.wallpaper.domain.RecentWallpaper
import com.star.schedule.feature.wallpaper.domain.SweepDirection
import com.star.schedule.feature.wallpaper.domain.SweepTarget
import com.star.schedule.feature.wallpaper.domain.WallpaperRepository
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepEvent
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

data class TimetableSettingsUiState(
    val isLoading: Boolean = true,
    val previews: List<TimetablePreview> = emptyList(),
    val currentId: Long? = null,
    /** 每张预览课表各自的壁纸状态，键是课表 id。 */
    val wallpapers: Map<Long, WallpaperState> = emptyMap(),
    /** 全局共享的最近壁纸（最新在前），键缺失时只有「默认」。 */
    val recents: List<RecentWallpaper> = emptyList(),
    /** 点了还没写完的选用，键是课表 id；UI 按它乐观显示选中项。 */
    val pendingWallpapers: Map<Long, RecentWallpaper> = emptyMap(),
    /** 待在顶部课表预览卡播放的换壁纸 Sweep 光波事件。 */
    val sweepEvent: WallpaperSweepEvent? = null,
)

private data class LocalWallpaperTransitionState(
    val pendingWallpapers: Map<Long, RecentWallpaper> = emptyMap(),
    val localSweepEvent: WallpaperSweepEvent? = null,
)

class TimetableSettingsViewModel(
    private val repository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
) : ViewModel() {
    @Volatile
    private var lastEmittedWallpapers: Map<Long, WallpaperState> = emptyMap()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val wallpapers: Flow<Map<Long, WallpaperState>> =
        repository.observeTimetablePreviews().flatMapLatest { previews ->
            if (previews.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    previews.map { preview ->
                        wallpaperRepository.observe(preview.id).map { preview.id to it }
                    },
                ) { states -> states.toMap() }
            }
        }.onEach { latest ->
            lastEmittedWallpapers = latest
        }

    /** 选用最近壁纸失败的一次性事件（UI 弹提示）。 */
    private val _selectRecentFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val selectRecentFailed: SharedFlow<Unit> = _selectRecentFailed.asSharedFlow()

    // 将乐观选中壁纸与本地 Sweep 事件绑定在单一原子状态中，避免分步写入与多层嵌套 combine 产生「新壁纸先到、Sweep 事件后到」的中间帧抢跳。
    private val localTransition = MutableStateFlow(LocalWallpaperTransitionState())

    // 连点几个槽位时按点击顺序串行写入，最后一次点击生效。
    private val wallpaperApplyMutex = Mutex()

    val uiState: StateFlow<TimetableSettingsUiState> = combine(
        combine(
            repository.observeTimetablePreviews(),
            repository.observePreference(Constants.PREF_CURRENT_TIMETABLE),
            // 冷启动先给空表不阻塞首屏；后台超时重订阅时沿用最近一次已知壁纸表避免相邻卡片闪空。
            wallpapers.onStart { emit(lastEmittedWallpapers) },
        ) { previews, currentValue, wallpapers ->
            Triple(previews, currentValue, wallpapers)
        },
        wallpaperRepository.observeRecents().onStart { emit(emptyList()) },
        localTransition,
        WallpaperSweepStore.pendingEvent,
    ) { (previews, currentValue, wallpapers), recents, transition, externalSweep ->
        val currentId = currentValue?.toLongOrNull()
            ?.takeIf { id -> previews.any { it.id == id } }
            ?: previews.firstOrNull()?.id
        val resolvedSweep = externalSweep
            ?.takeIf { it.target == SweepTarget.TIMETABLE_SETTINGS_PREVIEW }
            ?: transition.localSweepEvent
        TimetableSettingsUiState(
            isLoading = false,
            previews = previews,
            currentId = currentId,
            wallpapers = wallpapers,
            recents = recents,
            pendingWallpapers = transition.pendingWallpapers,
            sweepEvent = resolvedSweep,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        TimetableSettingsUiState(),
    )

    /**
     * 点最近壁纸格直接选用：「默认」= 清掉该课表壁纸，图片 = 导入该文件。
     * 先在同一原子状态里同时写入 pending 选中项与 Sweep 事件，写入完成且仍是最后一次点击后再摘掉 pending。
     */
    fun selectRecent(timetableId: Long, recent: RecentWallpaper) {
        val currentPersisted = lastEmittedWallpapers[timetableId]
            ?: uiState.value.wallpapers[timetableId]
        val currentPending = localTransition.value.pendingWallpapers[timetableId]
        val previousWallpaper = resolvePreviewWallpaperState(
            persisted = currentPersisted,
            pending = currentPending,
        )
        val targetWallpaper = resolvePreviewWallpaperState(
            persisted = currentPersisted,
            pending = recent,
        )
        viewModelScope.launch {
            val survivingPrevious = if (previousWallpaper is WallpaperState.Ready &&
                currentPending == null
            ) {
                wallpaperRepository.snapshotForTransition(timetableId)
            } else {
                previousWallpaper
            }
            val sweepEvent = if (survivingPrevious != targetWallpaper) {
                WallpaperSweepEvent(
                    id = WallpaperSweepStore.nextEventId(),
                    timetableId = timetableId,
                    target = SweepTarget.TIMETABLE_SETTINGS_PREVIEW,
                    previousWallpaper = survivingPrevious,
                    newWallpaper = targetWallpaper,
                    direction = SweepDirection.BOTTOM,
                )
            } else {
                null
            }
            localTransition.update { current ->
                current.copy(
                    pendingWallpapers = current.pendingWallpapers + (timetableId to recent),
                    localSweepEvent = sweepEvent ?: current.localSweepEvent,
                )
            }
            wallpaperApplyMutex.withLock {
                try {
                    wallpaperRepository.applyRecent(timetableId, recent)
                        .onFailure {
                            removePendingIfCurrent(timetableId, recent)
                            _selectRecentFailed.emit(Unit)
                            return@withLock
                        }
                    // 等壁纸流吐出新状态再摘 pending，让乐观选中与实际选中无缝交接。
                    withTimeoutOrNull(2_000) {
                        wallpaperRepository.observe(timetableId)
                            .first { it.matches(recent) }
                    }
                    removePendingIfCurrent(timetableId, recent)
                } catch (e: CancellationException) {
                    throw e
                }
            }
        }
    }

    private fun removePendingIfCurrent(timetableId: Long, recent: RecentWallpaper) {
        localTransition.update { current ->
            if (current.pendingWallpapers[timetableId] == recent) {
                current.copy(pendingWallpapers = current.pendingWallpapers - timetableId)
            } else {
                current
            }
        }
    }

    fun apply(timetableId: Long) {
        if (timetableId == uiState.value.currentId) return
        viewModelScope.launch { repository.selectTimetable(timetableId) }
    }

    fun rename(timetableId: Long, name: String) {
        viewModelScope.launch { repository.renameTimetable(timetableId, name) }
    }

    fun delete(timetableId: Long) {
        viewModelScope.launch { repository.deleteTimetable(timetableId) }
    }

    fun consumeSweepEvent(eventId: Long) {
        localTransition.update { current ->
            if (current.localSweepEvent?.id == eventId) {
                current.copy(localSweepEvent = null)
            } else {
                current
            }
        }
        WallpaperSweepStore.consume(eventId)
    }

    suspend fun loadWallpaperAccents(wallpaper: WallpaperState): List<Int> =
        wallpaperRepository.extractAccentColors(wallpaper)
}

/** 结合持久化的壁纸与尚未写完的乐观切换，让顶部预览卡点击最近壁纸时立即跟随变色。 */
internal fun resolvePreviewWallpaperState(
    persisted: WallpaperState?,
    pending: RecentWallpaper?,
): WallpaperState = when (pending) {
    null -> persisted ?: WallpaperState.None
    RecentWallpaper.Default -> WallpaperState.None
    is RecentWallpaper.Generated -> WallpaperState.Generated(pending.design)
    is RecentWallpaper.Image -> WallpaperState.Ready(
        localPath = pending.path,
        contentHash = pending.contentHash,
        seedArgb = pending.seedArgb
            ?: (persisted as? WallpaperState.Ready)
                ?.takeIf { it.contentHash == pending.contentHash }
                ?.seedArgb,
        scrimEnabled = pending.scrimEnabled,
    )
}

private fun WallpaperState.matches(recent: RecentWallpaper): Boolean = when (recent) {
    RecentWallpaper.Default -> this is WallpaperState.None
    is RecentWallpaper.Generated ->
        (this as? WallpaperState.Generated)?.design == recent.design
    is RecentWallpaper.Image ->
        (this as? WallpaperState.Ready)?.let {
            it.contentHash == recent.contentHash && it.scrimEnabled == recent.scrimEnabled
        } == true
}

class TimetableSettingsViewModelFactory(
    private val repository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TimetableSettingsViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TimetableSettingsViewModel(repository, wallpaperRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
