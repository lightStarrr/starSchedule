package com.star.schedule.core.designsystem.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextRollPlanTest {

    private fun plan(old: String, new: String): TextRollPlan =
        planTextRoll(old.rollGlyphs(), new.rollGlyphs())

    private fun keptOldSet(old: String, new: String) =
        plan(old, new).kept.map { it.first }.toSet()

    @Test
    fun `whole change keeps nothing`() {
        assertTrue(plan("检查更新", "正在检查更新…").kept.isEmpty())
    }

    @Test
    fun `empty to text keeps nothing and vice versa`() {
        assertTrue(plan("", "高等数学课表").kept.isEmpty())
        assertTrue(plan("高等数学课表", "").kept.isEmpty())
        assertTrue(plan("", "").kept.isEmpty())
    }

    @Test
    fun `partial roll keeps shared suffix`() {
        assertEquals(
            listOf(2 to 2, 3 to 3),
            plan("下载更新", "检查更新").kept,
        )
    }

    @Test
    fun `progress label change rolls a single glyph`() {
        val kept = keptOldSet("已下载 12.3 MB / 45.6 MB", "已下载 12.4 MB / 45.6 MB")
        val old = "已下载 12.3 MB / 45.6 MB".rollGlyphs()
        assertEquals(old.size - 1, kept.size)
        assertFalse(kept.contains(old.indexOf("3")))
    }

    @Test
    fun `separator stays while digits roll`() {
        val old = "已下载 1.2 MB / 48 MB".rollGlyphs()
        val plan = plan("已下载 1.2 MB / 48 MB", "已下载 2.5 MB / 48 MB")
        val dotIdx = old.indexOf(".")
        assertTrue(plan.kept.contains(dotIdx to dotIdx))
        val keptOld = plan.kept.map { it.first }.toSet()
        assertFalse(keptOld.contains(old.indexOf("1")))
        assertFalse(keptOld.contains(old.indexOf("2")))
    }

    @Test
    fun `separator survives digit width growth`() {
        val old = "9.9 MB".rollGlyphs()
        val new = "10.0 MB".rollGlyphs()
        val plan = plan("9.9 MB", "10.0 MB")
        assertTrue(plan.kept.contains(old.indexOf(".") to new.indexOf(".")))
        val keptOld = plan.kept.map { it.first }.toSet()
        assertTrue(keptOld.contains(old.indexOf(" ")))
        assertTrue(keptOld.contains(old.indexOf("M")))
        assertTrue(keptOld.contains(old.indexOf("B")))
    }

    @Test
    fun `both dots survive version roll`() {
        val old = "1.9.9".rollGlyphs()
        val new = "2.0.0".rollGlyphs()
        val plan = plan("1.9.9", "2.0.0")
        assertEquals(
            listOf(1 to 1, 3 to 3),
            plan.kept,
        )
    }

    @Test
    fun `only middle digit rolls in version bump`() {
        val plan = plan("1.2.0", "1.3.0")
        val keptOld = plan.kept.map { it.first }.toSet()
        assertEquals(4, plan.kept.size)
        assertFalse(keptOld.contains(2))
    }

    @Test
    fun `identical text keeps every glyph`() {
        assertEquals(
            (0 until 4).map { it to it },
            plan("检查更新", "检查更新").kept,
        )
    }

    @Test
    fun `surrogate pair counts as one glyph`() {
        assertEquals(3, "a😀b".rollGlyphs().size)
        assertEquals(listOf(0 to 0), plan("😀a", "😀b").kept)
    }

    @Test
    fun `stagger delays stay within bounds`() {
        assertEquals(emptyList<Long>(), rollStaggerDelays(0))
        assertEquals(listOf(0L), rollStaggerDelays(1))
        val five = rollStaggerDelays(5)
        assertEquals(120L, five.last())
        assertTrue(five.zipWithNext { a, b -> b - a }.all { it <= 30L })
        val twenty = rollStaggerDelays(20)
        assertTrue(twenty.last() <= 200L)
        assertTrue(twenty.zipWithNext { a, b -> b - a }.all { it in 1..30L })
    }

    @Test
    fun `preserveSeparators false avoids cross-sentence space pairing while keeping shared affixes`() {
        val unrelated = planTextRoll(
            "第一行有课程。".rollGlyphs(),
            "完全不同的第二段文本 123！".rollGlyphs(),
            preserveSeparators = false,
        )
        assertTrue(unrelated.kept.isEmpty())

        val sharedAffix = planTextRoll(
            "查看 cou…ata.csv 的内容".rollGlyphs(),
            "查看 cou…cel.xlsx 的内容".rollGlyphs(),
            preserveSeparators = false,
        )
        assertTrue(sharedAffix.kept.contains(0 to 0))
        assertTrue(sharedAffix.kept.contains(1 to 1))
        assertTrue(sharedAffix.kept.contains(2 to 2))
    }

    @Test
    fun `vertical anchor offset and shift delta prevent jumps between 1-line and 3-line layouts`() {
        val oneLineH = 24f
        val threeLineH = 72f

        // 底部锚点（anchorFactor = 1f）：从 1 行 (24px) 展开到 3 行 (72px)
        // 旧布局第 0 行顶部 y=0，绝对坐标 = containerTop + containerH - 24；
        // 容器初始高度 = 24px 时，GhostGlyph 偏移为 0；容器最终高度 = 72px 时，GhostGlyph 偏移为 +48，屏幕绝对位置不变。
        assertEquals(0f, rollVerticalAnchorOffset(oneLineH, oneLineH, 1f), 0.001f)
        assertEquals(48f, rollVerticalAnchorOffset(threeLineH, oneLineH, 1f), 0.001f)

        // 若新文本保留了第 1 行的字（newY=0, newH=72）而旧文本在第 1 行（oldY=0, oldH=24），
        // 在容器仍处于 oldH=24 的起始瞬间，必须满足 anchorOffset(24, 72) + shiftDelta == oldY + anchorOffset(24, 24)
        val deltaExpand = rollVerticalShiftDelta(
            oldY = 0f,
            oldHeightPx = oneLineH,
            newY = 0f,
            newHeightPx = threeLineH,
            anchorFactor = 1f,
        )
        val startVisualY = 0f + rollVerticalAnchorOffset(oneLineH, threeLineH, 1f) + deltaExpand
        assertEquals(0f, startVisualY, 0.001f)

        // 从 3 行 (72px) 收缩回 1 行 (24px) 且居中锚点 (0.5f)：
        val deltaShrink = rollVerticalShiftDelta(
            oldY = 48f,
            oldHeightPx = threeLineH,
            newY = 0f,
            newHeightPx = oneLineH,
            anchorFactor = 0.5f,
        )
        val shrinkStartVisualY = 0f + rollVerticalAnchorOffset(threeLineH, oneLineH, 0.5f) + deltaShrink
        assertEquals(48f, shrinkStartVisualY, 0.001f)

        // 顶部锚点（0f）：anchorOffset 恒为 0
        assertEquals(0f, rollVerticalAnchorOffset(threeLineH, oneLineH, 0f), 0.001f)
    }
}
