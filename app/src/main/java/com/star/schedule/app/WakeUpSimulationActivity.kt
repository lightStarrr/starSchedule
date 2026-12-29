package com.star.schedule.app

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import com.star.schedule.core.database.DatabaseProvider
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.settings.data.RoomSettingsRepository
import com.star.schedule.feature.settings.presentation.WakeUpSimulationMessage
import com.star.schedule.feature.settings.presentation.WakeUpSimulationRoute
import com.star.schedule.feature.settings.presentation.WakeUpSimulationViewModel
import com.star.schedule.feature.settings.presentation.WakeUpSimulationViewModelFactory
import com.star.schedule.integration.wakeup.WakeUpSupport
import com.star.schedule.platform.notification.UnifiedNotificationManager
import com.star.schedule.platform.systembar.installEdgeToEdge

/**
 * WakeUp 模拟的独立设置页：顶部用仿 AOSP 的主开关条控制开关，
 * 页面内提供 ColorOS 后台启动提示与「WakeUp课程表」模拟辅助程序的下载安装引导。
 */
class WakeUpSimulationActivity : ComponentActivity() {

    private lateinit var viewModel: WakeUpSimulationViewModel
    private lateinit var updateDependencies: UpdateDependencies

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        DatabaseProvider.init(this)
        installEdgeToEdge()

        updateDependencies = (application as ScheduleApplication).updateDependencies
        val settingsRepository = RoomSettingsRepository(
            context = this,
            database = DatabaseProvider.db,
            notificationManager = UnifiedNotificationManager(this),
        )
        viewModel = ViewModelProvider(
            this,
            WakeUpSimulationViewModelFactory(
                settingsRepository = settingsRepository,
                proxyRepository = updateDependencies.wakeUpProxyRepository,
            ),
        )[WakeUpSimulationViewModel::class.java]

        setContent {
            StarScheduleTheme(dynamicColor = true) {
                WakeUpSimulationRoute(
                    viewModel = viewModel,
                    onBack = ::finish,
                    onStartInstall = { localPath ->
                        try {
                            startActivity(updateDependencies.installer.installIntent(localPath))
                        } catch (_: Exception) {
                            viewModel.notifyMessage(WakeUpSimulationMessage.InstallLaunchFailed)
                        }
                    },
                    onOpenInstallSettings = {
                        try {
                            startActivity(updateDependencies.installer.unknownSourcesIntent())
                        } catch (_: Exception) {
                            viewModel.notifyMessage(WakeUpSimulationMessage.OpenSettingsFailed)
                        }
                    },
                    onOpenReleasePage = { url ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                        } catch (_: Exception) {
                            viewModel.notifyMessage(WakeUpSimulationMessage.OpenBrowserFailed)
                        }
                    },
                    onUninstallConflictingApp = {
                        launchUninstallConflictingWakeUp()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized) {
            viewModel.refreshProxyState()
            viewModel.refreshInstallPermission(
                updateDependencies.installer.canRequestPackageInstalls(),
            )
        }
    }

    private fun launchUninstallConflictingWakeUp() {
        val packageUri = "package:${WakeUpSupport.PROXY_PACKAGE}".toUri()
        try {
            startActivity(Intent(Intent.ACTION_DELETE, packageUri))
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
                )
            } catch (_: Exception) {
                viewModel.notifyMessage(WakeUpSimulationMessage.UninstallLaunchFailed)
            }
        }
    }
}
