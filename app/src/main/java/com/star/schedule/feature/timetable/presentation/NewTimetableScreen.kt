package com.star.schedule.feature.timetable.presentation

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.OpticalIconSlot
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.core.designsystem.icon.GlobeSparkleIcon
import com.star.schedule.core.designsystem.icon.WakeUpLogoIcon
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.feature.settings.presentation.SettingsGroup
import com.star.schedule.feature.settings.presentation.SettingsListItem
import com.star.schedule.feature.settings.presentation.SettingsSectionTitle

@Composable
fun NewTimetableRoute(
    viewModel: NewTimetableViewModel,
    onBack: () -> Unit,
    onManualCreate: () -> Unit,
    onRecognizeScreenshotOrText: () -> Unit,
    onImportFromWebsite: () -> Unit,
    onWakeUpImport: () -> Unit,
    onSleepDownImport: () -> Unit,
    onFileImport: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    NewTimetableScreen(
        state = state,
        onBack = onBack,
        onManualCreate = onManualCreate,
        onRecognizeScreenshotOrText = onRecognizeScreenshotOrText,
        onImportFromWebsite = onImportFromWebsite,
        onWakeUpImport = onWakeUpImport,
        onSleepDownImport = onSleepDownImport,
        onFileImport = onFileImport,
    )
}

/**
 * 新建课表的入口：先定这张课表怎么来，再进入各自的流程。
 *
 * 手动创建是主干，AI 识别与其他导入是两条「把已有课表搬过来」的路。
 * 三种方式的产物都是同一条 `TimetableEntity`，这里只做一次分流；
 * 名称、开学日期等最终确认交给各流程自己收集，避免在这一层重复出现表单。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewTimetableScreen(
    state: NewTimetableUiState,
    onBack: () -> Unit,
    onManualCreate: () -> Unit,
    onRecognizeScreenshotOrText: () -> Unit,
    onImportFromWebsite: () -> Unit,
    onWakeUpImport: () -> Unit,
    onSleepDownImport: () -> Unit,
    onFileImport: () -> Unit,
) {
    // 与课表设置、提醒设置保持一致：二级页面用会折叠的大标题，不用紧凑单行标题。
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navigationBarInset = navigationBarBottomInset()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.new_timetable_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(
                    // 顶栏与内容之间的留白 + 列表自己的上边距，和别的页面第一行位置一致。
                    top = PageContentTopSpacing + 8.dp,
                    bottom = 24.dp + navigationBarInset,
                ),
        ) {
            SettingsGroup {
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_manual_title),
                    supporting = stringResource(R.string.new_timetable_manual_support),
                    onClick = onManualCreate,
                    shapeIndex = 0,
                    shapeCount = 1,
                    leading = { OpticalIconSlot(Icons.Rounded.EditNote, iconSize = 24.dp) },
                )
            }

            SettingsSectionTitle(R.string.new_timetable_section_ai)
            SettingsGroup {
                val aiDisabledSupport = stringResource(R.string.new_timetable_ai_disabled_support)
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_ai_recognize_title),
                    supporting = if (state.aiImportEnabled) {
                        stringResource(R.string.new_timetable_ai_recognize_support)
                    } else {
                        aiDisabledSupport
                    },
                    enabled = state.aiImportEnabled,
                    onClick = if (state.aiImportEnabled) onRecognizeScreenshotOrText else null,
                    shapeIndex = 0,
                    shapeCount = 2,
                    leading = { OpticalIconSlot(Icons.Rounded.AutoAwesome) },
                )
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_ai_web_title),
                    supporting = if (state.aiImportEnabled) {
                        stringResource(R.string.new_timetable_ai_web_support)
                    } else {
                        aiDisabledSupport
                    },
                    enabled = state.aiImportEnabled,
                    onClick = if (state.aiImportEnabled) onImportFromWebsite else null,
                    shapeIndex = 1,
                    shapeCount = 2,
                    // 列表项的底色是 surfaceBright，星星的挖空圆必须用同一个颜色。
                    leading = {
                        OpticalIconSlot {
                            GlobeSparkleIcon(background = MaterialTheme.colorScheme.surfaceBright)
                        }
                    },
                )
            }

            SettingsSectionTitle(R.string.new_timetable_section_import)
            SettingsGroup {
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_wakeup_title),
                    supporting = stringResource(R.string.new_timetable_wakeup_support),
                    onClick = onWakeUpImport,
                    shapeIndex = 0,
                    shapeCount = 3,
                    leading = { OpticalIconSlot { WakeUpLogoIcon() } },
                )
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_sleepdown_title),
                    supporting = stringResource(R.string.new_timetable_sleepdown_support),
                    onClick = onSleepDownImport,
                    shapeIndex = 1,
                    shapeCount = 3,
                    leading = {
                        OpticalIconSlot {
                            Image(
                                painterResource(R.drawable.ic_sleepdown_logo),
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                )
                SettingsListItem(
                    title = stringResource(R.string.new_timetable_file_title),
                    supporting = stringResource(R.string.new_timetable_file_support),
                    onClick = onFileImport,
                    shapeIndex = 2,
                    shapeCount = 3,
                    leading = { OpticalIconSlot(Icons.Rounded.Description) },
                )
            }
        }
    }
}
