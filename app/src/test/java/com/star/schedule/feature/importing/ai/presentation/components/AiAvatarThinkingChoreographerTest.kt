package com.star.schedule.feature.importing.ai.presentation.components

import kotlin.math.abs
import kotlin.math.sign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAvatarThinkingChoreographerTest {

    @Test
    fun `resolves thinking delay for idle, pure thinking and file focus states`() {
        assertNull(resolveAvatarThinkingDelayMs(isRunningWithoutQuestion = false, focusedAttachmentItemId = null))
        assertNull(resolveAvatarThinkingDelayMs(isRunningWithoutQuestion = false, focusedAttachmentItemId = 3L))
        assertEquals(
            PURE_THINKING_BUFFER_MS,
            resolveAvatarThinkingDelayMs(isRunningWithoutQuestion = true, focusedAttachmentItemId = null),
        )
        assertEquals(
            FILE_FOCUS_THINKING_DELAY_MS,
            resolveAvatarThinkingDelayMs(isRunningWithoutQuestion = true, focusedAttachmentItemId = 3L),
        )
    }

    @Test
    fun `progresses through upward squint, left-right cross check, 90-degree clover turn and mirrored next act`() {
        val choreographer = AiAvatarThinkingChoreographer()
        val dt = 0.02f

        fun advanceTo(targetSeconds: Float, currentSeconds: Float): Float {
            var t = currentSeconds
            while (t < targetSeconds - 1e-4f) {
                choreographer.step(dtSeconds = dt, thinking = true)
                t += dt
            }
            return t
        }

        // 第一幕（约 1.2s）：斜上方歪头凝视 + 单侧微眯大小眼
        var now = advanceTo(1.20f, 0f)
        val act1Pose = choreographer.currentPose
        assertTrue("Expected upward gaze in Act 1, got ${act1Pose.eyeOffsetY}", act1Pose.eyeOffsetY < -6f)
        assertTrue(
            "Expected asymmetric curious eyes in Act 1, got L=${act1Pose.leftEyeHeight}, R=${act1Pose.rightEyeHeight}",
            abs(act1Pose.leftEyeHeight - act1Pose.rightEyeHeight) > 10f,
        )
        val firstActTiltSign = sign(act1Pose.tiltDegrees)
        assertTrue("Expected head tilt in Act 1", abs(act1Pose.tiltDegrees) > 4f)

        // 第二幕上半拍（约 3.2s）：左向扫视比对
        now = advanceTo(3.20f, now)
        val scanLeftPose = choreographer.currentPose
        assertTrue("Expected leftward scan, got ${scanLeftPose.eyeOffsetX}", scanLeftPose.eyeOffsetX < -10f)

        // 第二幕下半拍（约 4.3s）：右向扫视核验
        now = advanceTo(4.30f, now)
        val scanRightPose = choreographer.currentPose
        assertTrue("Expected rightward scan, got ${scanRightPose.eyeOffsetX}", scanRightPose.eyeOffsetX > 10f)

        // 第三幕（约 5.15s）：触发顺时针 90° 四叶转瓣并微点头下沉
        now = advanceTo(5.15f, now)
        val nodPose = choreographer.currentPose
        assertEquals(1, choreographer.completedQuarterTurns)
        assertTrue("Expected downward nod, got ${nodPose.translateY}", nodPose.translateY > 2.5f)

        // 进入下一幕第一拍（约 8.4s）：歪头方向自动镜像，避免长耗时推理显得机械重复
        advanceTo(8.40f, now)
        val secondActPose = choreographer.currentPose
        assertEquals(-firstActTiltSign, sign(secondActPose.tiltDegrees), 0.001f)
        assertEquals(90f, secondActPose.bodySpinDegrees, 1.5f)
    }

    @Test
    fun `settles onto nearest 90-degree petal notch without unwinding back to zero when interrupted`() {
        val choreographer = AiAvatarThinkingChoreographer()
        repeat(260) {
            choreographer.step(dtSeconds = 0.02f, thinking = true) // ~5.2s，已触发第 1 次 90° 转瓣
        }
        assertEquals(1, choreographer.completedQuarterTurns)

        // 模拟看新文件或弹出 ask_user 打断思考态
        var frames = 0
        while (!choreographer.isSettledIdle && frames < 120) {
            val pose = choreographer.step(dtSeconds = 0.02f, thinking = false)
            assertTrue("Clover must never unwind toward 0 deg, got ${pose.bodySpinDegrees}", pose.bodySpinDegrees > 40f)
            frames++
        }

        assertTrue("Expected choreographer to settle idle within 120 frames", choreographer.isSettledIdle)
        val settled = choreographer.currentPose
        assertEquals(0f, settled.blendWeight, 0.01f)
        assertEquals(0f, settled.tiltDegrees, 0.05f)
        assertEquals(61f, settled.leftEyeHeight, 0.1f)
        assertEquals(61f, settled.rightEyeHeight, 0.1f)
        assertEquals(90f, settled.bodySpinDegrees, 0.2f)
    }
}
