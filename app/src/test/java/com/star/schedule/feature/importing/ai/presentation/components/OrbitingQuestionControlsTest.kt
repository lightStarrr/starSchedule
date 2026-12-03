package com.star.schedule.feature.importing.ai.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
