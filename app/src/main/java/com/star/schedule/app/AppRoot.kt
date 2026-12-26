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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.schedule.presentation.ScheduleHomeStateScreen
import com.star.schedule.feature.schedule.presentation.ScheduleHomeUiState
import com.star.schedule.feature.schedule.presentation.ScheduleHomeViewModel
import com.star.schedule.feature.settings.presentation.StartupHintRoute
import com.star.schedule.feature.settings.presentation.StartupHintViewModel
import com.star.schedule.feature.update.presentation.StartupUpdateRoute
import com.star.schedule.feature.update.presentation.StartupUpdateViewModel
import com.star.schedule.feature.wallpaper.domain.WallpaperState
import com.star.schedule.feature.wallpaper.domain.seedArgb
import com.star.schedule.feature.wallpaper.presentation.WallpaperSweepEffectBox
import com.star.schedule.feature.wallpaper.presentation.warmFullScreenWallpaperBitmap
import com.star.schedule.feature.wallpaper.presentation.warmGeneratedWallpaperBitmap
import com.star.schedule.feature.wallpaper.presentation.warmWallpaperLuminanceProfile
import com.star.schedule.platform.display.rememberScreenCornerRadius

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
    val screenCornerRadius = rememberScreenCornerRadius()

    // 从壁纸预览页返回主页时，若上游流因后台超时正在做几毫秒的重订阅加载，
    // 先沿用最近一次就绪的课表网格与旧壁纸保持静止，待最新状态就绪后再正式起跑 Sweep 光波。
    val pendingSweep = homeState.sweepEvent
    val displayHomeState = if (
        homeState.isLoading &&
        pendingSweep != null &&
        lastReadyHomeState?.timetableId == pendingSweep.timetableId
    ) {
        lastReadyHomeState!!
    } else {
        homeState
    }
    val activeHomeSweep = if (!homeState.isLoading) pendingSweep else null
    val outerWallpaperState = if (homeState.isLoading && pendingSweep != null) {
        pendingSweep.previousWallpaper
    } else {
        homeState.wallpaperState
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
                preloadWallpaper = { stateToWarm, size ->
                    when (stateToWarm) {
                        WallpaperState.None -> Unit
                        is WallpaperState.Ready -> {
                            warmFullScreenWallpaperBitmap(
                                path = stateToWarm.localPath,
                                cacheKey = stateToWarm.contentHash,
                                targetWidth = size.width,
                                targetHeight = size.height,
                            )
                            warmWallpaperLuminanceProfile(
                                state = stateToWarm,
                                windowWidth = size.width,
                                windowHeight = size.height,
                            )
                        }
                        is WallpaperState.Generated -> {
                            warmGeneratedWallpaperBitmap(
                                context = appContext,
                                design = stateToWarm.design,
                                targetSize = size,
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
