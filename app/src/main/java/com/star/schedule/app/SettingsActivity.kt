package com.star.schedule.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.star.schedule.core.database.DatabaseProvider
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.settings.data.RoomSettingsRepository
import com.star.schedule.feature.settings.presentation.SettingsRoute
import com.star.schedule.feature.settings.presentation.SettingsViewModel
import com.star.schedule.feature.settings.presentation.SettingsViewModelFactory
import com.star.schedule.platform.notification.UnifiedNotificationManager
import com.star.schedule.platform.notification.NotificationPermissionGate
import com.star.schedule.platform.systembar.installEdgeToEdge

class SettingsActivity : ComponentActivity() {
    private val permissionGate = NotificationPermissionGate(this)
    private lateinit var settingsViewModel: SettingsViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        DatabaseProvider.init(this)
        installEdgeToEdge()

        val settingsRepository = RoomSettingsRepository(
            context = this,
            database = DatabaseProvider.db,
            notificationManager = UnifiedNotificationManager(this),
        )
        settingsViewModel = ViewModelProvider(
            this,
            SettingsViewModelFactory(settingsRepository),
        )[SettingsViewModel::class.java]
        permissionGate.registerAction(NotificationPermissionGate.ACTION_ENABLE_REMINDER) {
            settingsViewModel.setReminderEnabled(true)
        }

        setContent {
            StarScheduleTheme(dynamicColor = true) {
                SettingsRoute(
                    viewModel = settingsViewModel,
                    onBack = ::finish,
                    onOpenWakeUpSimulation = {
                        startActivity(Intent(this, WakeUpSimulationActivity::class.java))
                    },
                    onOpenReminderSettings = {
                        startActivity(Intent(this, ReminderActivity::class.java))
                    },
                    onOpenAiSettings = {
                        startActivity(Intent(this, AiSettingsActivity::class.java))
                    },
                    onOpenAbout = {
                        startActivity(Intent(this, AboutActivity::class.java))
                    },
                    onOpenUpdatePage = {
                        startActivity(Intent(this, SoftwareUpdateActivity::class.java))
                    },
                    onOpenDataSources = {
                        startActivity(Intent(this, DataSourcesActivity::class.java))
                    },
                    onRequestNotificationPermission = permissionGate::request,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::settingsViewModel.isInitialized) {
            settingsViewModel.refreshWakeUpProxyState()
        }
    }
}
