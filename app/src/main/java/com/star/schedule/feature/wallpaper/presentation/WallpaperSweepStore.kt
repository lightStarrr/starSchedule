package com.star.schedule.feature.wallpaper.presentation

import com.star.schedule.feature.wallpaper.domain.SweepDirection
import com.star.schedule.feature.wallpaper.domain.SweepTarget
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepEvent
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 进程内跨页面换壁纸过渡协调器：
 * 壁纸预览页点击「应用」成功后在此登记一次待播放的 [WallpaperSweepEvent]，
 * 返回课表主页或课表设置页后由目标容器消费一次并自动清除，旋转屏幕不会重复触发。
 */
object WallpaperSweepStore {
    private val nextId = AtomicLong(1L)
    private val _pendingEvent = MutableStateFlow<WallpaperSweepEvent?>(null)
    val pendingEvent: StateFlow<WallpaperSweepEvent?> = _pendingEvent.asStateFlow()

    fun nextEventId(): Long = nextId.getAndIncrement()

    fun publish(
        timetableId: Long,
        target: SweepTarget,
        previousWallpaper: WallpaperState,
        newWallpaper: WallpaperState,
        direction: SweepDirection,
        accentColorsArgb: List<Int> = emptyList(),
    ): WallpaperSweepEvent {
        val event = WallpaperSweepEvent(
            id = nextEventId(),
            timetableId = timetableId,
            target = target,
            previousWallpaper = previousWallpaper,
            newWallpaper = newWallpaper,
            direction = direction,
            accentColorsArgb = accentColorsArgb,
        )
        _pendingEvent.value = event
        return event
    }

    fun consume(eventId: Long) {
        _pendingEvent.update { current ->
            if (current?.id == eventId) null else current
        }
    }
}
