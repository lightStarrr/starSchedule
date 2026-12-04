package com.star.schedule.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.star.schedule.R
import com.star.schedule.core.database.DatabaseProvider
import com.star.schedule.core.designsystem.theme.StarScheduleTheme
import com.star.schedule.feature.importing.ai.data.RoomAiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.presentation.AiRecognizeImportRoute
import com.star.schedule.feature.importing.ai.presentation.AiRecognizeImportViewModel
import com.star.schedule.feature.importing.ai.presentation.AiRecognizeImportViewModelFactory
import com.star.schedule.feature.importing.sharecode.data.RoomImportedTimetableWriter
import com.star.schedule.feature.settings.data.RoomSettingsRepository
import com.star.schedule.feature.timetable.data.RoomTimetableRepository
import com.star.schedule.platform.notification.UnifiedNotificationManager
import com.star.schedule.platform.systembar.installEdgeToEdge

class AiRecognizeImportActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DatabaseProvider.init(this)
        // 本页状态栏下方始终是固定主题背景色，无需开启每 100ms 一次的 PixelCopy 采样。
        installEdgeToEdge(adaptiveStatusBar = false)

        val appContext = applicationContext
        val db = DatabaseProvider.db
        val notificationManager = UnifiedNotificationManager(appContext)
        val timetableRepository = RoomTimetableRepository(db, notificationManager)
        val timetableWriter = RoomImportedTimetableWriter(
            repository = timetableRepository,
            defaultTimetableName = appContext.getString(R.string.ai_recognize_default_timetable_name),
        )
        val settingsRepository = RoomSettingsRepository(appContext, db, notificationManager)

        val aiDependencies = (application as ScheduleApplication).aiDependencies
        val templateReader = RoomAiLessonTimeTemplateReader(DatabaseProvider.lessonTimeTemplateDao())
        val viewModel = ViewModelProvider(
            this,
            AiRecognizeImportViewModelFactory(
                context = appContext,
                chatClient = aiDependencies.chatClient,
                templateReader = templateReader,
                timetableWriter = timetableWriter,
                selectTimetable = settingsRepository::selectTimetable,
            ),
        )[AiRecognizeImportViewModel::class.java]

        setContent {
            StarScheduleTheme(dynamicColor = true) {
                AiRecognizeImportRoute(
                    viewModel = viewModel,
                    onBack = ::finish,
                    onImported = {
                        setResult(RESULT_OK)
                        finish()
                    },
                )
            }
        }
    }
}
