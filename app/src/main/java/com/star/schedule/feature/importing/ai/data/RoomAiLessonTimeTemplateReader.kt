package com.star.schedule.feature.importing.ai.data

import com.star.schedule.core.database.dao.LessonTimeTemplateDao
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateSummary
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 从本地 Room 数据库读取用户已保存的作息时间模板，供 AI 识别阶段按需查询。
 */
class RoomAiLessonTimeTemplateReader(
    private val templateDao: LessonTimeTemplateDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AiLessonTimeTemplateReader {

    override suspend fun listTemplates(): List<AiLessonTimeTemplateSummary> = withContext(ioDispatcher) {
        val templates = templateDao.getLessonTimeTemplatesFlow().first()
        templates.map { template ->
            val items = templateDao.getLessonTimeTemplateItemsOnce(template.id)
                .sortedBy { it.period }
                .map { item ->
                    ImportedLessonTime(
                        period = item.period,
                        startTime = item.startTime,
                        endTime = item.endTime,
                    )
                }
            AiLessonTimeTemplateSummary(
                name = template.name,
                lessonTimes = items,
            )
        }
    }
}
