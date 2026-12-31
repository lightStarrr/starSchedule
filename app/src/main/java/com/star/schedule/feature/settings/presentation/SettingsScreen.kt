package com.star.schedule.feature.settings.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.star.schedule.BuildConfig
import com.star.schedule.R
import com.star.schedule.core.designsystem.component.OpticalIconSlot
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.core.designsystem.component.SettingChevron
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.integration.wakeup.WakeUpProxyState

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenWakeUpSimulation: () -> Unit,
    onOpenReminderSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenUpdatePage: () -> Unit,
    onOpenDataSources: () -> Unit,
    onRequestNotificationPermission: ((() -> Unit) -> Unit),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        state = state,
        onBack = onBack,
        onOpenWakeUpSimulation = onOpenWakeUpSimulation,
        onOpenReminderSettings = onOpenReminderSettings,
        onOpenAiSettings = onOpenAiSettings,
        onOpenAbout = onOpenAbout,
        onOpenUpdatePage = onOpenUpdatePage,
        onOpenDataSources = onOpenDataSources,
        onReminderEnabledChange = viewModel::setReminderEnabled,
        onHideFromRecentsChange = viewModel::setHideFromRecents,
        onWakeUpSimulationChange = viewModel::setWakeUpSimulation,
        onDataCollectionChange = viewModel::setDataCollectionEnabled,
        onEnableReminder = {
            onRequestNotificationPermission { viewModel.setReminderEnabled(true) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onOpenWakeUpSimulation: () -> Unit,
    onOpenReminderSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenUpdatePage: () -> Unit,
    onOpenDataSources: () -> Unit,
    onReminderEnabledChange: (Boolean) -> Unit,
    onHideFromRecentsChange: (Boolean) -> Unit,
    onWakeUpSimulationChange: (Boolean) -> Unit,
    onDataCollectionChange: (Boolean) -> Unit,
    onEnableReminder: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val currentTimetable = state.timetables.firstOrNull { it.id == state.currentTimetableId }

    val navigationBarInset = navigationBarBottomInset()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        // 不吃系统栏内边距：内容要能滑到手势条下面，手势条后面才不会留一条纯背景的带子。
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(modifier = Modifier.fillMaxSize()) {
            if (state.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp)
                        .align(Alignment.TopCenter)
                        .consumeWindowInsets(innerPadding),
                    contentPadding = PaddingValues(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        end = innerPadding.calculateEndPadding(layoutDirection),
                        top = innerPadding.calculateTopPadding() + PageContentTopSpacing,
                        bottom = innerPadding.calculateBottomPadding() + 24.dp + navigationBarInset,
                    ),
                ) {
                    val sections = settingsSections(state.wakeUpSimulationAvailable)
                    sections.forEachIndexed { sectionIndex, section ->
                        val topPadding = if (sectionIndex == 0) 0.dp else 24.dp
                        when (section) {
                            SettingsSection.Notifications -> {
                                item(key = "section_notifications_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_notifications,
                                        // 第一组标题直接接在顶栏留白下面，不再叠上边距。
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_notifications_group") {
                                    SettingsGroup {
                                        SettingsSwitchItem(
                                            title = stringResource(R.string.reminder_toggle_title),
                                            supporting = currentTimetable?.let {
                                                stringResource(
                                                    R.string.reminder_toggle_support,
                                                    it.name,
                                                    it.reminderTime,
                                                )
                                            } ?: stringResource(R.string.settings_reminder_requires_timetable),
                                            checked = state.reminderEnabled,
                                            enabled = currentTimetable != null,
                                            // 左侧进入独立的提醒设置页，右侧开关就地切换。
                                            onClick = onOpenReminderSettings,
                                            onCheckedChange = { enabled ->
                                                if (enabled) onEnableReminder()
                                                else onReminderEnabledChange(false)
                                            },
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.Notifications)
                                            },
                                        )
                                    }
                                }
                            }

                            SettingsSection.Simulation -> {
                                item(key = "section_simulation_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_simulation,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_simulation_group") {
                                    SettingsGroup {
                                        SettingsSwitchItem(
                                            title = stringResource(R.string.wakeup_simulation_title),
                                            supporting = stringResource(
                                                when (state.wakeUpProxyState) {
                                                    WakeUpProxyState.Checking ->
                                                        R.string.wakeup_simulation_proxy_checking_entry
                                                    is WakeUpProxyState.Normal ->
                                                        R.string.wakeup_simulation_support
                                                    is WakeUpProxyState.UpdateAvailable ->
                                                        R.string.wakeup_simulation_proxy_update_entry
                                                    is WakeUpProxyState.AssociatedLaunchBlocked ->
                                                        R.string.wakeup_simulation_proxy_launch_blocked_entry
                                                    WakeUpProxyState.NotInstalled ->
                                                        R.string.wakeup_simulation_proxy_missing_entry
                                                    is WakeUpProxyState.PermissionMismatch ->
                                                        R.string.wakeup_simulation_proxy_permission_entry
                                                    WakeUpProxyState.Conflict ->
                                                        R.string.wakeup_simulation_proxy_conflict_entry
                                                },
                                            ),
                                            checked = state.wakeUpSimulationEnabled,
                                            // 左侧进入独立的模拟其他课表页；未装辅助程序时从外侧拨开开关也同步打开总开关并进入引导页。
                                            onClick = onOpenWakeUpSimulation,
                                            onCheckedChange = { enabled ->
                                                onWakeUpSimulationChange(enabled)
                                                if (enabled && !state.wakeUpProxyInstalled) {
                                                    onOpenWakeUpSimulation()
                                                }
                                            },
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.Layers)
                                            },
                                        )
                                    }
                                }
                            }

                            SettingsSection.Behavior -> {
                                item(key = "section_behavior_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_behavior,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_behavior_group") {
                                    SettingsGroup {
                                        SettingsSwitchItem(
                                            title = stringResource(R.string.hide_from_recents_title),
                                            supporting = stringResource(R.string.hide_from_recents_support),
                                            checked = state.hideFromRecents,
                                            onCheckedChange = onHideFromRecentsChange,
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.VisibilityOff)
                                            },
                                        )
                                    }
                                }
                            }

                            SettingsSection.Ai -> {
                                item(key = "section_ai_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_ai,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_ai_group") {
                                    SettingsGroup {
                                        SettingsActionItem(
                                            title = stringResource(R.string.settings_ai_entry_title),
                                            supporting = stringResource(R.string.settings_ai_entry_support),
                                            onClick = onOpenAiSettings,
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.AutoAwesome)
                                            },
                                            trailing = { SettingChevron() },
                                        )
                                    }
                                }
                            }

                            SettingsSection.Privacy -> {
                                item(key = "section_privacy_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_privacy,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_privacy_group") {
                                    SettingsGroup {
                                        SettingsSwitchItem(
                                            title = stringResource(R.string.privacy_analytics_title),
                                            supporting = stringResource(R.string.privacy_analytics_support),
                                            checked = state.dataCollectionEnabled,
                                            onCheckedChange = onDataCollectionChange,
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.Shield)
                                            },
                                        )
                                    }
                                }
                            }

                            SettingsSection.Data -> {
                                item(key = "section_data_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_data,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_data_group") {
                                    SettingsGroup {
                                        SettingsActionItem(
                                            title = stringResource(R.string.datasource_entry_title),
                                            supporting = stringResource(R.string.datasource_entry_support),
                                            onClick = onOpenDataSources,
                                            shapeIndex = 0,
                                            shapeCount = 1,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.CloudSync)
                                            },
                                            trailing = { SettingChevron() },
                                        )
                                    }
                                }
                            }

                            SettingsSection.About -> {
                                item(key = "section_about_title") {
                                    SettingsSectionTitle(
                                        resId = R.string.settings_section_about,
                                        topPadding = topPadding,
                                    )
                                }
                                item(key = "section_about_group") {
                                    SettingsGroup {
                                        // 具体的检查与下载都在独立的软件更新页里，设置页只留入口。
                                        SettingsActionItem(
                                            title = stringResource(R.string.update_entry_title),
                                            onClick = onOpenUpdatePage,
                                            shapeIndex = 0,
                                            shapeCount = 2,
                                            leading = {
                                                OpticalIconSlot(Icons.Rounded.Autorenew)
                                            },
                                            trailing = { SettingChevron() },
                                        )
                                        // 设置页只留版本号，完整构建标识与联系方式都挪到关于页。
                                        SettingsActionItem(
                                            title = stringResource(R.string.about_app_title),
                                            supporting = stringResource(
                                                R.string.version_label,
                                                BuildConfig.VERSION_NAME,
                                            ),
                                            onClick = onOpenAbout,
                                            shapeIndex = 1,
                                            shapeCount = 2,
                                            leading = { OpticalIconSlot(Icons.Rounded.Info) },
                                            trailing = { SettingChevron() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
