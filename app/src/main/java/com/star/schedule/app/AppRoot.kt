package com.star.schedule.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.schedule.presentation.ScheduleHomeStateScreen
import com.star.schedule.feature.schedule.presentation.ScheduleHomeUiState
import com.star.schedule.feature.schedule.presentation.ScheduleHomeViewModel
import com.star.schedule.feature.settings.presentation.StartupHintRoute
import com.star.schedule.feature.settings.presentation.StartupHintViewModel
import com.star.schedule.feature.update.presentation.StartupUpdateRoute
import com.star.schedule.feature.update.presentation.StartupUpdateViewModel
import com.star.schedule.feature.wallpaper.domain.SweepTarget
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.seedArgb
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepEffectBox
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepStore
import com.star.schedule.feature.wallpaper.presentation.warmFullScreenWallpaperBitmap
import com.star.schedule.feature.wallpaper.presentation.warmGeneratedWallpaperBitmap
import com.star.schedule.feature.wallpaper.presentation.warmWallpaperLuminanceProfile
import com.star.schedule.platform.display.rememberScreenCornerRadius
import androidx.compose.ui.unit.IntSize

@Composable
fun StarScheduleApp(
    scheduleHomeViewModel: ScheduleHomeViewModel,
    startupHintViewModel: StartupHintViewModel,
    startupUpdateViewModel: StartupUpdateViewModel,
    onTimetableSettingsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSoftwareUpdateClick: () -> Unit,
) {
    val homeState by scheduleHomeViewModel.uiState.collectAsStateWithLifecycle()
    val directStoreSweep by WallpaperSweepStore.pendingEvent.collectAsStateWithLifecycle()
    val startupHintState by startupHintViewModel.uiState.collectAsStateWithLifecycle()
    // 锁存：课表首次加载完成后一直放行启动弹窗；切课表重新加载或旋转屏幕时不收回。
    var homeContentReady by rememberSaveable { mutableStateOf(false) }
    var lastReadyHomeState by remember { mutableStateOf<ScheduleHomeUiState?>(null) }
    LaunchedEffect(homeState) {
        if (!homeState.isLoading) {
            homeContentReady = true
            lastReadyHomeState = homeState
        }
    }

    val appContext = LocalContext.current.applicationContext
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val screenCornerRadius = rememberScreenCornerRadius()

    // 同步读取 WallpaperSweepStore.pendingEvent，避免从预览页返回主页首帧因 WhileSubscribed 重订阅延迟而漏读事件。
    val pendingSweep = homeState.sweepEvent
        ?: directStoreSweep?.takeIf { event ->
            val knownTimetableId = homeState.timetableId ?: lastReadyHomeState?.timetableId
            event.target == SweepTarget.SCHEDULE_HOME &&
                (knownTimetableId == null || event.timetableId == knownTimetableId)
        }
    val canReuseCachedReadyHome = homeState.isLoading &&
        pendingSweep != null &&
        lastReadyHomeState?.timetableId == pendingSweep.timetableId
    val displayHomeState = if (canReuseCachedReadyHome) {
        lastReadyHomeState!!
    } else {
        homeState
    }
    val activeHomeSweep = if (!displayHomeState.isLoading) pendingSweep else null
    val outerWallpaperState = when {
        pendingSweep != null && displayHomeState.isLoading -> pendingSweep.previousWallpaper
        pendingSweep != null -> pendingSweep.newWallpaper
        else -> homeState.wallpaperState
    }
    val outerSeedColor = outerWallpaperState.seedArgb?.let(::Color)

    StarScheduleTheme(
        dynamicColor = outerWallpaperState is WallpaperState.None,
        seedColor = outerSeedColor,
    ) {
        Box(Modifier.fillMaxSize()) {
            WallpaperSweepEffectBox(
                currentWallpaper = outerWallpaperState,
                event = activeHomeSweep,
                onConsumeEvent = scheduleHomeViewModel::consumeSweepEvent,
                cornerRadius = screenCornerRadius,
                anticipationSeconds = HomeSweepAnticipationSec,
                loadAccentColors = scheduleHomeViewModel::loadWallpaperAccents,
                preloadWallpaper = { stateToWarm, boxSize ->
                    // 与 WallpaperBackground / rememberWallpaperForegroundColors 严格使用同一套窗口容器尺寸作为缓存键。
                    val targetW = if (windowContainerSize.width > 0) {
                        windowContainerSize.width
                    } else {
                        boxSize.width
                    }
                    val targetH = if (windowContainerSize.height > 0) {
                        windowContainerSize.height
                    } else {
                        boxSize.height
                    }
                    when (stateToWarm) {
                        WallpaperState.None -> Unit
                        is WallpaperState.Ready -> {
                            warmFullScreenWallpaperBitmap(
                                path = stateToWarm.localPath,
                                cacheKey = stateToWarm.contentHash,
                                targetWidth = targetW,
                                targetHeight = targetH,
                            )
                            warmWallpaperLuminanceProfile(
                                state = stateToWarm,
                                windowWidth = targetW,
                                windowHeight = targetH,
                            )
                        }
                        is WallpaperState.Generated -> {
                            warmGeneratedWallpaperBitmap(
                                context = appContext,
                                design = stateToWarm.design,
                                targetSize = IntSize(targetW, targetH),
                            )
                        }
                    }
                },
                blockTouchesWhileCrossing = true,
                modifier = Modifier.fillMaxSize(),
            ) { frameWallpaper ->
                val frameSeedColor = frameWallpaper.seedArgb?.let(::Color)
                StarScheduleTheme(
                    dynamicColor = frameWallpaper is WallpaperState.None,
                    seedColor = frameSeedColor,
                ) {
                    ScheduleHomeStateScreen(
                        state = displayHomeState,
                        wallpaperOverride = frameWallpaper,
                        onTimetableSettingsClick = onTimetableSettingsClick,
                        onSettingsClick = onSettingsClick,
                        onPreviousWeekClick = scheduleHomeViewModel::previousWeek,
                        onNextWeekClick = scheduleHomeViewModel::nextWeek,
                    )
                }
            }
            if (homeContentReady) {
                StartupHintRoute(viewModel = startupHintViewModel)
                StartupUpdateRoute(
                    viewModel = startupUpdateViewModel,
                    startupHintState = startupHintState,
                    onOpenUpdate = onSoftwareUpdateClick,
                )
            }
        }
    }
}

private const val HomeSweepAnticipationSec = 0.44f
