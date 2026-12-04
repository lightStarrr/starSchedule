package com.star.schedule.feature.importing.ai.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbitingQuestionControlsTest {

    @Test
    fun `composes single, multi, custom and combined answers`() {
        assertEquals(
            "按 1-16 周（常见学期）",
            composeAskUserAnswer(listOf("按 1-16 周（常见学期）"), ""),
        )
        assertEquals(
            "周一、周三",
            composeAskUserAnswer(listOf("周一", "周三"), "   "),
        )
        assertEquals(
            "按 1-18 周；补充：第5周调休不上",
            composeAskUserAnswer(listOf("按 1-18 周"), "  第5周调休不上  "),
        )
        assertEquals(
            "只导高数课",
            composeAskUserAnswer(emptyList(), " 只导高数课 "),
        )
    }

    @Test
    fun `returns null when both selected options and custom input are empty`() {
        assertNull(composeAskUserAnswer(emptyList(), ""))
        assertNull(composeAskUserAnswer(listOf("  "), "   "))
    }

    @Test
    fun `collapsed pill glides left continuously without gap snap when option selected`() {
        val maxW = 1000f
        val pillW = 300f
        val pillH = 100f
        val sendW = 220f
        val sendH = 100f
        val expandedH = 124f
        val gap = 28f

        val atZero = computeQuestionActionBarLayout(
            maxWidthPx = maxW,
            collapsedPillWidthPx = pillW,
            collapsedPillHeightPx = pillH,
            sendPillWidthPx = sendW,
            sendPillHeightPx = sendH,
            expandedBarHeightPx = expandedH,
            gapPx = gap,
            sendReveal = 0f,
            expandProgress = 0f,
        )
        assertEquals(350f, atZero.morphLeftPx, 0.01f)
        assertEquals(pillW, atZero.morphWidthPx, 0.01f)
        assertEquals(0f, atZero.sendAlpha, 0.001f)

        // 首帧极小进度下位移必须与进度成正比，绝不能出现整段 gap 瞬跳
        val atTiny = computeQuestionActionBarLayout(
            maxWidthPx = maxW,
            collapsedPillWidthPx = pillW,
            collapsedPillHeightPx = pillH,
            sendPillWidthPx = sendW,
            sendPillHeightPx = sendH,
            expandedBarHeightPx = expandedH,
            gapPx = gap,
            sendReveal = 0.02f,
            expandProgress = 0f,
        )
        val firstStepShift = atZero.morphLeftPx - atTiny.morphLeftPx
        assertTrue("Expected smooth tiny shift on first frame, got $firstStepShift", firstStepShift in 0.1f..4f)

        var prevLeft = atZero.morphLeftPx
        for (step in 1..10) {
            val s = step / 10f
            val cur = computeQuestionActionBarLayout(
                maxWidthPx = maxW,
                collapsedPillWidthPx = pillW,
                collapsedPillHeightPx = pillH,
                sendPillWidthPx = sendW,
                sendPillHeightPx = sendH,
                expandedBarHeightPx = expandedH,
                gapPx = gap,
                sendReveal = s,
                expandProgress = 0f,
            )
            assertTrue("Expected monotonic leftward glide at s=$s", cur.morphLeftPx < prevLeft)
            prevLeft = cur.morphLeftPx
        }

        val atFull = computeQuestionActionBarLayout(
            maxWidthPx = maxW,
            collapsedPillWidthPx = pillW,
            collapsedPillHeightPx = pillH,
            sendPillWidthPx = sendW,
            sendPillHeightPx = sendH,
            expandedBarHeightPx = expandedH,
            gapPx = gap,
            sendReveal = 1f,
            expandProgress = 0f,
        )
        val expectedLeft = (maxW - (pillW + gap + sendW)) * 0.5f
        assertEquals(expectedLeft, atFull.morphLeftPx, 0.01f)
        assertEquals(expectedLeft + pillW + gap, atFull.sendLeftPx, 0.01f)
        assertEquals(1f, atFull.sendAlpha, 0.001f)
    }

    @Test
    fun `expands smoothly to full width from both centered and left-shifted pill states`() {
        val maxW = 1080f
        val pillW = 310f
        val pillH = 102f
        val sendW = 230f
        val sendH = 102f
        val expandedH = 132f
        val gap = 30f

        for (sendReveal in listOf(0f, 1f)) {
            val start = computeQuestionActionBarLayout(
                maxWidthPx = maxW,
                collapsedPillWidthPx = pillW,
                collapsedPillHeightPx = pillH,
                sendPillWidthPx = sendW,
                sendPillHeightPx = sendH,
                expandedBarHeightPx = expandedH,
                gapPx = gap,
                sendReveal = sendReveal,
                expandProgress = 0f,
            )
            var prevLeft = start.morphLeftPx
            var prevRight = start.morphLeftPx + start.morphWidthPx
            var prevHeight = start.morphHeightPx

            for (step in 1..10) {
                val e = step / 10f
                val cur = computeQuestionActionBarLayout(
                    maxWidthPx = maxW,
                    collapsedPillWidthPx = pillW,
                    collapsedPillHeightPx = pillH,
                    sendPillWidthPx = sendW,
                    sendPillHeightPx = sendH,
                    expandedBarHeightPx = expandedH,
                    gapPx = gap,
                    sendReveal = sendReveal,
                    expandProgress = e,
                )
                val curRight = cur.morphLeftPx + cur.morphWidthPx
                assertTrue(cur.morphLeftPx <= prevLeft + 0.01f)
                assertTrue(curRight >= prevRight - 0.01f)
                assertTrue(cur.morphHeightPx >= prevHeight - 0.01f)
                prevLeft = cur.morphLeftPx
                prevRight = curRight
                prevHeight = cur.morphHeightPx
            }

            val end = computeQuestionActionBarLayout(
                maxWidthPx = maxW,
                collapsedPillWidthPx = pillW,
                collapsedPillHeightPx = pillH,
                sendPillWidthPx = sendW,
                sendPillHeightPx = sendH,
                expandedBarHeightPx = expandedH,
                gapPx = gap,
                sendReveal = sendReveal,
                expandProgress = 1f,
            )
            assertEquals(0f, end.morphLeftPx, 0.01f)
            assertEquals(maxW, end.morphWidthPx, 0.01f)
            assertEquals(expandedH, end.morphHeightPx, 0.01f)
            assertEquals(0f, end.collapsedAlpha, 0.001f)
            assertEquals(1f, end.expandedAlpha, 0.001f)
            assertEquals(0f, end.sendAlpha, 0.001f)
        }
    }

    @Test
    fun `clamps safely under spring overshoot and narrow width constraints`() {
        val overshot = computeQuestionActionBarLayout(
            maxWidthPx = 420f,
            collapsedPillWidthPx = 300f,
            collapsedPillHeightPx = 96f,
            sendPillWidthPx = 220f,
            sendPillHeightPx = 96f,
            expandedBarHeightPx = 124f,
            gapPx = 28f,
            sendReveal = 1.05f,
            expandProgress = 1.04f,
        )
        assertTrue(overshot.morphLeftPx >= 0f)
        assertTrue(overshot.morphLeftPx + overshot.morphWidthPx <= 420.01f)
        assertTrue(overshot.sendLeftPx >= 0f)
    }
}
