package com.star.schedule.feature.importing.ai.presentation

import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentSourceKind
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiOrbitCaptionSchedulerTest {

    private fun readDoc(id: String) = AiImportToolActivity.ReadingDocument(
        attachmentName = "doc_$id",
        documentKind = AiDocumentKind.Csv,
        attachmentId = id,
    )

    @Test
    fun `5 rapid read_document activities emit immediately for first and drain sequentially at 720ms`() = runTest {
        val emitted = mutableListOf<Pair<Long, AiOrbitCaption?>>()
        val scheduler = AiOrbitCaptionScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            onEmit = { caption -> emitted += testScheduler.currentTime to caption },
        )

        scheduler.enqueueTool(readDoc("att_1"))
        advanceTimeBy(3)
        scheduler.enqueueTool(readDoc("att_2"))
        advanceTimeBy(3)
        scheduler.enqueueTool(readDoc("att_4"))
        advanceTimeBy(3)
        scheduler.enqueueTool(readDoc("att_5"))
        advanceTimeBy(3)
        scheduler.enqueueTool(readDoc("att_6"))
        runCurrent()

        assertEquals(1, emitted.size)
        assertEquals(0L, emitted[0].first)
        assertEquals(AiOrbitCaption.Tool(readDoc("att_1")), emitted[0].second)

        advanceTimeBy(AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS * 4)
        runCurrent()

        assertEquals(5, emitted.size)
        assertEquals(
            listOf("att_1", "att_2", "att_4", "att_5", "att_6"),
            emitted.map { ((it.second as AiOrbitCaption.Tool).activity as AiImportToolActivity.ReadingDocument).attachmentId },
        )
        val stepDiffs = emitted.zipWithNext { a, b -> b.first - a.first }
        assertEquals(List(4) { AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS }, stepDiffs)
    }

    @Test
    fun `assistant speech holds for 950ms before queued tools begin draining`() = runTest {
        val emitted = mutableListOf<Pair<Long, AiOrbitCaption?>>()
        val scheduler = AiOrbitCaptionScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            onEmit = { caption -> emitted += testScheduler.currentTime to caption },
        )

        scheduler.showAssistantSpeech("先看一下课表。")
        advanceTimeBy(100)
        scheduler.enqueueTool(readDoc("att_1"))
        scheduler.enqueueTool(readDoc("att_2"))
        runCurrent()

        assertEquals(1, emitted.size)
        assertEquals(AiOrbitCaption.AssistantSpeech("先看一下课表。"), emitted[0].second)

        advanceTimeBy(AiOrbitCaptionScheduler.SPEECH_MIN_DISPLAY_MS - 100 - 1)
        runCurrent()
        assertEquals(1, emitted.size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, emitted.size)
        assertEquals(AiOrbitCaptionScheduler.SPEECH_MIN_DISPLAY_MS, emitted[1].first)
        assertEquals(AiOrbitCaption.Tool(readDoc("att_1")), emitted[1].second)

        advanceTimeBy(AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS)
        runCurrent()
        assertEquals(3, emitted.size)
        assertEquals(AiOrbitCaption.Tool(readDoc("att_2")), emitted[2].second)
    }

    @Test
    fun `question preemption speech reply and finish clear stale queued tools`() = runTest {
        val emitted = mutableListOf<AiOrbitCaption?>()
        val scheduler = AiOrbitCaptionScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            onEmit = { emitted += it },
        )

        scheduler.enqueueTool(readDoc("att_1"))
        scheduler.enqueueTool(readDoc("att_2"))
        scheduler.preemptForQuestion()
        advanceTimeBy(AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS * 3)
        runCurrent()
        assertEquals(listOf<AiOrbitCaption?>(AiOrbitCaption.Tool(readDoc("att_1"))), emitted)

        // 用户回复后在停留窗口内入队的旧工具会在 AssistantSpeech 到来时被清空
        scheduler.showUserReply("用模板一")
        scheduler.enqueueTool(readDoc("att_4"))
        scheduler.showAssistantSpeech("好的。")
        advanceTimeBy(AiOrbitCaptionScheduler.SPEECH_MIN_DISPLAY_MS * 2)
        runCurrent()
        assertEquals(
            listOf<AiOrbitCaption?>(
                AiOrbitCaption.Tool(readDoc("att_1")),
                AiOrbitCaption.UserReply("用模板一"),
                AiOrbitCaption.AssistantSpeech("好的。"),
            ),
            emitted,
        )

        scheduler.showAssistantSpeech("准备提交。")
        scheduler.enqueueTool(readDoc("att_5"))
        scheduler.enqueueTool(readDoc("att_6"))
        val finished = scheduler.finishWithSpeech("已识别完成。")
        assertEquals(AiOrbitCaption.AssistantSpeech("已识别完成。"), finished)
        advanceTimeBy(AiOrbitCaptionScheduler.SPEECH_MIN_DISPLAY_MS * 3)
        runCurrent()
        assertEquals(4, emitted.size)

        scheduler.reset()
        assertNull(scheduler.current)
    }

    @Test
    fun `deduplicates consecutive identical activities and caps queue at 6 retaining latest`() = runTest {
        val emitted = mutableListOf<String?>()
        val scheduler = AiOrbitCaptionScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            onEmit = { caption ->
                val tool = (caption as? AiOrbitCaption.Tool)?.activity as? AiImportToolActivity.ReadingDocument
                emitted += tool?.attachmentId
            },
        )

        scheduler.enqueueTool(readDoc("att_1"))
        // 连续重复 att_1 应被忽略
        scheduler.enqueueTool(readDoc("att_1"))
        // 入队 7 个不同附件，最多保留最新 6 个（att_3..att_8）
        (2..8).forEach { idx ->
            scheduler.enqueueTool(readDoc("att_$idx"))
            scheduler.enqueueTool(readDoc("att_$idx"))
        }

        advanceTimeBy(AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS * 10)
        runCurrent()

        assertEquals(
            listOf("att_1", "att_3", "att_4", "att_5", "att_6", "att_7", "att_8"),
            emitted,
        )
    }

    @Test
    fun `parses round limit continue and stop answers accurately`() {
        val continueOption = "继续（+24 轮）"
        val stopOption = "停止识别"
        assertTrue(isRoundLimitContinueAnswer(continueOption, continueOption, stopOption))
        assertTrue(isRoundLimitContinueAnswer("继续", continueOption, stopOption))
        assertTrue(isRoundLimitContinueAnswer("好的，再试试", continueOption, stopOption))
        assertTrue(isRoundLimitContinueAnswer("Continue", continueOption, stopOption))
        assertTrue(isRoundLimitContinueAnswer("another 24", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer(stopOption, continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("不好", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("不行", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("不可以", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("别继续了", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("不用了", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("no thanks", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("cancel", continueOption, stopOption))
        assertFalse(isRoundLimitContinueAnswer("   ", continueOption, stopOption))
    }

    @Test
    fun `consecutive visual crop calls on the same photo emit each distinct cropBox sequentially`() = runTest {
        val emittedCrops = mutableListOf<AiNormalizedCropBox?>()
        val scheduler = AiOrbitCaptionScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            onEmit = { caption ->
                val visual = (caption as? AiOrbitCaption.Tool)?.activity as? AiImportToolActivity.InspectingVisual
                emittedCrops += visual?.cropBox
            },
        )
        val crop1 = AiNormalizedCropBox(0f, 0.24f, 1f, 0.28f)
        val crop2 = AiNormalizedCropBox(0.18f, 0.28f, 0.6f, 0.18f)

        scheduler.enqueueTool(
            AiImportToolActivity.InspectingVisual(
                attachmentName = "116.png",
                sourceKind = AiAttachmentSourceKind.Photo,
                documentKind = null,
                attachmentId = "att_1",
                cropBox = crop1,
            ),
        )
        scheduler.enqueueTool(
            AiImportToolActivity.InspectingVisual(
                attachmentName = "116.png",
                sourceKind = AiAttachmentSourceKind.Photo,
                documentKind = null,
                attachmentId = "att_1",
                cropBox = crop2,
            ),
        )

        advanceTimeBy(AiOrbitCaptionScheduler.TOOL_MIN_DISPLAY_MS * 2)
        runCurrent()
        assertEquals(listOf<AiNormalizedCropBox?>(crop1, crop2), emittedCrops)
    }
}
