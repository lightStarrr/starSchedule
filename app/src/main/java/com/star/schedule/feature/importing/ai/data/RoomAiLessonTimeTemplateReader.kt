package com.star.schedule.feature.importing.ai.data

import com.star.schedule.core.database.dao.LessonTimeTemplateDao
import com.star.schedule.core.database.entity.LessonTimeTemplateEntity
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateDetail
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateSummary
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 从本地 Room 数据库读取用户已保存的作息时间模板列表与指定模板明细，供 AI 识别阶段按需查询。
 */
class RoomAiLessonTimeTemplateReader(
    private val templateDao: LessonTimeTemplateDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AiLessonTimeTemplateReader {

    override suspend fun listTemplates(): List<AiLessonTimeTemplateSummary> = withContext(ioDispatcher) {
        val templates = templateDao.getLessonTimeTemplatesFlow().first()
        val itemsByTemplateId = templateDao.getLessonTimeTemplateItemsFlow().first()
            .groupBy { it.templateId }

        templates.map { template ->
            val sortedItems = itemsByTemplateId[template.id].orEmpty().sortedBy { it.period }
            AiLessonTimeTemplateSummary(
                id = template.id,
                name = template.name,
                periodCount = sortedItems.size,
                firstStartTime = sortedItems.firstOrNull()?.startTime,
                lastEndTime = sortedItems.lastOrNull()?.endTime,
            )
        }
    }

    override suspend fun getTemplate(
        templateId: Long?,
        templateName: String?,
    ): AiLessonTimeTemplateDetail? = withContext(ioDispatcher) {
        val entity = resolveTemplateEntity(templateId = templateId, templateName = templateName)
            ?: return@withContext null
        val items = templateDao.getLessonTimeTemplateItemsOnce(entity.id)
            .sortedBy { it.period }
            .map { item ->
                ImportedLessonTime(
                    period = item.period,
                    startTime = item.startTime,
                    endTime = item.endTime,
                )
            }
        AiLessonTimeTemplateDetail(
            id = entity.id,
            name = entity.name,
            lessonTimes = items,
        )
    }

    private suspend fun resolveTemplateEntity(
        templateId: Long?,
        templateName: String?,
    ): LessonTimeTemplateEntity? {
        if (templateId != null && templateId > 0L) {
            templateDao.getLessonTimeTemplateByIdOnce(templateId)?.let { return it }
        }
        val cleanName = templateName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        templateDao.getLessonTimeTemplateByNameOnce(cleanName)?.let { return it }
        return templateDao.getLessonTimeTemplatesFlow().first()
            .firstOrNull { it.name.trim().equals(cleanName, ignoreCase = true) }
    }
}
