package com.star.schedule.feature.settings.presentation

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.star.schedule.R
import com.star.schedule.core.designsystem.color.successColors
import com.star.schedule.core.designsystem.component.AppButton
import com.star.schedule.core.designsystem.component.AppFilledTonalButton
import com.star.schedule.core.designsystem.component.AppTag
import com.star.schedule.core.designsystem.component.AppTextButton
import com.star.schedule.core.designsystem.component.CountdownSnackbar
import com.star.schedule.core.designsystem.component.MESSAGE_SNACKBAR_TIMEOUT_MILLIS
import com.star.schedule.core.designsystem.component.MainSwitchBar
import com.star.schedule.core.designsystem.component.OpticalIcon
import com.star.schedule.core.designsystem.component.OpticalIconSlot
import com.star.schedule.core.designsystem.component.OpticalLabel
import com.star.schedule.core.designsystem.component.PageContentTopSpacing
import com.star.schedule.core.designsystem.component.PageTopBar
import com.star.schedule.core.designsystem.icon.WakeUpLogoIcon
import com.star.schedule.core.designsystem.navigationBarBottomInset
import com.star.schedule.core.designsystem.optical.OpticalIconScale
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadFailure
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadState
import com.star.schedule.integration.wakeup.WakeUpProxyState

@Composable
fun WakeUpSimulationRoute(
    viewModel: WakeUpSimulationViewModel,
    onBack: () -> Unit,
    onStartInstall: (String) -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onUninstallConflictingApp: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is WakeUpSimulationEffect.StartInstall -> onStartInstall(effect.localPath)
                    WakeUpSimulationEffect.OpenInstallSettings -> onOpenInstallSettings()
                    is WakeUpSimulationEffect.OpenReleasePage -> onOpenReleasePage(effect.url)
                    WakeUpSimulationEffect.UninstallConflictingApp -> onUninstallConflictingApp()
                }
            }
        }
    }
    WakeUpSimulationScreen(
        state = state,
        onBack = onBack,
        onWakeUpSimulationEnabledChange = viewModel::setWakeUpSimulationEnabled,
        onDismissStartupHint = viewModel::dismissStartupHint,
        onDownloadAndInstall = viewModel::downloadAndInstall,
        onRedownload = viewModel::redownload,
        onCancelDownload = viewModel::cancelDownload,
        onOpenReleasePage = viewModel::openReleasePage,
        onUninstallConflictingApp = viewModel::requestUninstallConflictingApp,
        onConfirmInstallPermission = viewModel::confirmInstallPermission,
        onDismissInstallPermission = viewModel::dismissInstallPermission,
        onNoticeShown = viewModel::onNoticeShown,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WakeUpSimulationScreen(
    state: WakeUpSimulationUiState,
    onBack: () -> Unit,
    onWakeUpSimulationEnabledChange: (Boolean) -> Unit,
    onDismissStartupHint: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onRedownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onUninstallConflictingApp: () -> Unit,
    onConfirmInstallPermission: () -> Unit,
    onDismissInstallPermission: () -> Unit,
    onNoticeShown: (Long) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navigationBarInset = navigationBarBottomInset()
    val animationsEnabled = rememberAnimationsEnabled()
    val snackbarHostState = remember { SnackbarHostState() }
    val notice = state.notice
    val noticeText = notice?.let { stringResource(it.message.messageRes()) }
    LaunchedEffect(notice?.token) {
        if (notice != null && noticeText != null) {
            snackbarHostState.showSnackbar(
                message = noticeText,
                duration = SnackbarDuration.Indefinite,
            )
            onNoticeShown(notice.token)
        }
    }

    if (state.showInstallPermissionPrompt) {
        AlertDialog(
            onDismissRequest = onDismissInstallPermission,
            title = { Text(stringResource(R.string.update_install_permission_title)) },
            text = { Text(stringResource(R.string.wakeup_install_permission_message)) },
            confirmButton = {
                AppButton(
                    text = stringResource(R.string.update_install_permission_confirm),
                    onClick = onConfirmInstallPermission,
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismissInstallPermission,
                )
            },
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            PageTopBar(
                title = stringResource(R.string.wakeup_simulation_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = navigationBarInset),
            ) { data ->
                CountdownSnackbar(
                    data = data,
                    timeoutMillis = MESSAGE_SNACKBAR_TIMEOUT_MILLIS,
                )
            }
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
                    item(key = "wakeup_main_switch") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            MainSwitchBar(
                                title = stringResource(R.string.wakeup_simulation_switch_label),
                                checked = state.wakeUpSimulationEnabled && state.proxyInstalled,
                                enabled = state.proxyInstalled,
                                onCheckedChange = onWakeUpSimulationEnabledChange,
                            )
                            Text(
                                text = stringResource(
                                    when (state.proxyState) {
                                        WakeUpProxyState.Installed ->
                                            R.string.wakeup_simulation_detail_support_ready
                                        WakeUpProxyState.NotInstalled ->
                                            R.string.wakeup_simulation_detail_support_missing
                                        WakeUpProxyState.SignatureMismatch ->
                                            R.string.wakeup_simulation_detail_support_conflict
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    start = 20.dp,
                                    top = 10.dp,
                                    end = 20.dp,
                                ),
                            )
                        }
                    }

                    item(key = "wakeup_startup_hint") {
                        AnimatedVisibility(
                            visible = !state.startupHintDismissed,
                            enter = if (animationsEnabled) {
                                expandVertically(expandFrom = Alignment.Top) + fadeIn()
                            } else {
                                EnterTransition.None
                            },
                            exit = if (animationsEnabled) {
                                shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
                            } else {
                                ExitTransition.None
                            },
                        ) {
                            WakeUpStartupPermissionHintCard(
                                onDismiss = onDismissStartupHint,
                                modifier = Modifier.padding(
                                    start = 16.dp,
                                    top = 12.dp,
                                    end = 16.dp,
                                ),
                            )
                        }
                    }

                    item(key = "wakeup_helper_section_title") {
                        SettingsSectionTitle(R.string.wakeup_section_helper)
                    }

                    item(key = "wakeup_helper_card") {
                        WakeUpProxyHelperCard(
                            proxyState = state.proxyState,
                            downloadState = state.downloadState,
                            onDownloadAndInstall = onDownloadAndInstall,
                            onRedownload = onRedownload,
                            onCancelDownload = onCancelDownload,
                            onOpenReleasePage = onOpenReleasePage,
                            onUninstallConflictingApp = onUninstallConflictingApp,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 可关闭的 ColorOS 后台启动权限提示卡。
 *
 * 提醒用户在系统设置中为「星课表」与「WakeUp课程表」同时开启自启动和关联启动，
 * 避免系统休眠后 ColorOS 课程表无法拉起导出 Provider。
 */
@Composable
private fun WakeUpStartupPermissionHintCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpticalLabel(
                    text = stringResource(R.string.wakeup_startup_hint_title),
                    leadingIcon = Icons.Rounded.TipsAndUpdates,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    iconScale = OpticalIconScale.Medium,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                // 抵消 48dp IconButton 右侧透明触控留白，使关闭图标视觉边缘与下方正文右边界齐平。
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.offset(x = 12.dp),
                ) {
                    OpticalIcon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Text(
                text = stringResource(R.string.wakeup_startup_hint_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WakeUpProxyHelperCard(
    proxyState: WakeUpProxyState,
    downloadState: WakeUpProxyDownloadState,
    onDownloadAndInstall: () -> Unit,
    onRedownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onUninstallConflictingApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val success = successColors()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceBright,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpticalIconSlot { WakeUpLogoIcon() }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.wakeup_helper_app_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.wakeup_helper_app_role),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                when (proxyState) {
                    WakeUpProxyState.Installed -> AppTag(
                        text = stringResource(R.string.wakeup_helper_status_installed),
                        leadingIcon = Icons.Rounded.CheckCircle,
                        containerColor = success.container,
                        contentColor = success.content,
                        iconScale = OpticalIconScale.Small,
                    )

                    WakeUpProxyState.NotInstalled -> AppTag(
                        text = stringResource(R.string.wakeup_helper_status_not_installed),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    WakeUpProxyState.SignatureMismatch -> AppTag(
                        text = stringResource(R.string.wakeup_helper_status_conflict),
                        leadingIcon = Icons.Rounded.ErrorOutline,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        iconScale = OpticalIconScale.Small,
                    )
                }
            }

            Text(
                text = stringResource(
                    when (proxyState) {
                        WakeUpProxyState.NotInstalled -> R.string.wakeup_helper_guide_not_installed
                        WakeUpProxyState.SignatureMismatch -> R.string.wakeup_helper_guide_conflict
                        WakeUpProxyState.Installed -> R.string.wakeup_helper_guide_installed
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = stringResource(R.string.wakeup_helper_coexist_warning),
                style = MaterialTheme.typography.bodySmall,
                color = if (proxyState == WakeUpProxyState.SignatureMismatch) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            if (proxyState != WakeUpProxyState.SignatureMismatch) {
                when (downloadState) {
                    WakeUpProxyDownloadState.FetchingRelease -> {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                        Text(
                            text = stringResource(R.string.wakeup_helper_fetching_release),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is WakeUpProxyDownloadState.Downloading -> {
                        val fraction = if (downloadState.totalBytes > 0L) {
                            (downloadState.downloadedBytes.toFloat() / downloadState.totalBytes)
                                .coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                            )
                        }
                        Text(
                            text = stringResource(
                                R.string.wakeup_helper_downloading_progress,
                                Formatter.formatShortFileSize(context, downloadState.downloadedBytes),
                                Formatter.formatShortFileSize(context, downloadState.totalBytes),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is WakeUpProxyDownloadState.Verifying -> {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                        Text(
                            text = stringResource(R.string.wakeup_helper_verifying),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is WakeUpProxyDownloadState.ReadyToInstall -> {
                        Text(
                            text = stringResource(
                                R.string.wakeup_helper_ready_to_install,
                                downloadState.asset.fileName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    is WakeUpProxyDownloadState.Failed -> {
                        Text(
                            text = stringResource(downloadState.reason.messageRes()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    WakeUpProxyDownloadState.Idle -> Unit
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (proxyState) {
                    WakeUpProxyState.SignatureMismatch -> {
                        AppButton(
                            text = stringResource(R.string.wakeup_helper_action_uninstall_original),
                            leadingIcon = Icons.Rounded.DeleteOutline,
                            onClick = onUninstallConflictingApp,
                        )
                        AppTextButton(
                            text = stringResource(R.string.wakeup_helper_action_open_release),
                            leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                            onClick = onOpenReleasePage,
                        )
                    }

                    WakeUpProxyState.NotInstalled -> {
                        when (downloadState) {
                            WakeUpProxyDownloadState.FetchingRelease,
                            is WakeUpProxyDownloadState.Downloading,
                            is WakeUpProxyDownloadState.Verifying,
                            -> {
                                AppFilledTonalButton(
                                    text = stringResource(R.string.wakeup_helper_action_cancel_download),
                                    leadingIcon = Icons.Rounded.Close,
                                    onClick = onCancelDownload,
                                )
                            }

                            is WakeUpProxyDownloadState.ReadyToInstall -> {
                                AppButton(
                                    text = stringResource(R.string.wakeup_helper_action_install_now),
                                    leadingIcon = Icons.Rounded.SystemUpdateAlt,
                                    onClick = onDownloadAndInstall,
                                )
                                AppTextButton(
                                    text = stringResource(R.string.wakeup_helper_action_redownload),
                                    leadingIcon = Icons.Rounded.Refresh,
                                    onClick = onRedownload,
                                )
                            }

                            WakeUpProxyDownloadState.Idle,
                            is WakeUpProxyDownloadState.Failed,
                            -> {
                                AppButton(
                                    text = stringResource(R.string.wakeup_helper_action_download_install),
                                    leadingIcon = Icons.Rounded.Download,
                                    onClick = onDownloadAndInstall,
                                )
                                AppTextButton(
                                    text = stringResource(R.string.wakeup_helper_action_open_release),
                                    leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    onClick = onOpenReleasePage,
                                )
                            }
                        }
                    }

                    WakeUpProxyState.Installed -> {
                        when (downloadState) {
                            WakeUpProxyDownloadState.FetchingRelease,
                            is WakeUpProxyDownloadState.Downloading,
                            is WakeUpProxyDownloadState.Verifying,
                            -> {
                                AppFilledTonalButton(
                                    text = stringResource(R.string.wakeup_helper_action_cancel_download),
                                    leadingIcon = Icons.Rounded.Close,
                                    onClick = onCancelDownload,
                                )
                            }

                            is WakeUpProxyDownloadState.ReadyToInstall -> {
                                AppFilledTonalButton(
                                    text = stringResource(R.string.wakeup_helper_action_install_now),
                                    leadingIcon = Icons.Rounded.SystemUpdateAlt,
                                    onClick = onDownloadAndInstall,
                                )
                            }

                            WakeUpProxyDownloadState.Idle,
                            is WakeUpProxyDownloadState.Failed,
                            -> {
                                AppFilledTonalButton(
                                    text = stringResource(R.string.wakeup_helper_action_redownload),
                                    leadingIcon = Icons.Rounded.Download,
                                    onClick = onRedownload,
                                )
                                AppTextButton(
                                    text = stringResource(R.string.wakeup_helper_action_open_release),
                                    leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    onClick = onOpenReleasePage,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun WakeUpProxyDownloadFailure.messageRes(): Int = when (this) {
    WakeUpProxyDownloadFailure.Network -> R.string.wakeup_helper_error_network
    WakeUpProxyDownloadFailure.RateLimited -> R.string.wakeup_helper_error_rate_limited
    WakeUpProxyDownloadFailure.AssetUnavailable -> R.string.wakeup_helper_error_asset_unavailable
    WakeUpProxyDownloadFailure.StorageUnavailable -> R.string.wakeup_helper_error_storage_unavailable
    WakeUpProxyDownloadFailure.InvalidPackage -> R.string.wakeup_helper_error_invalid_package
    WakeUpProxyDownloadFailure.SignatureMismatchWithApp ->
        R.string.wakeup_helper_error_signature_mismatch
}

private fun WakeUpSimulationMessage.messageRes(): Int = when (this) {
    WakeUpSimulationMessage.OpenBrowserFailed -> R.string.wakeup_notice_open_browser_failed
    WakeUpSimulationMessage.OpenSettingsFailed -> R.string.wakeup_notice_open_settings_failed
    WakeUpSimulationMessage.InstallLaunchFailed -> R.string.wakeup_notice_install_launch_failed
    WakeUpSimulationMessage.UninstallLaunchFailed -> R.string.wakeup_notice_uninstall_launch_failed
}
