package com.star.schedule.core.designsystem.component

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentedSwipeShapesTest {

    @Test
    fun `resolveSegmentedCornerTargetDp preserves native radius when swipe morph is zero`() {
        assertEquals(
            4.dp.value,
            resolveSegmentedCornerTargetDp(nativeRadius = 4.dp, outerRadius = 28.dp, swipeMorph = 0f).value,
            0.001f,
        )
        assertEquals(
            28.dp.value,
            resolveSegmentedCornerTargetDp(nativeRadius = 28.dp, outerRadius = 28.dp, swipeMorph = 0f).value,
            0.001f,
        )
    }

    @Test
    fun `resolveSegmentedCornerTargetDp interpolates smoothly during swipe and stays at outer radius after delete`() {
        assertEquals(
            16.dp.value,
            resolveSegmentedCornerTargetDp(nativeRadius = 4.dp, outerRadius = 28.dp, swipeMorph = 0.5f).value,
            0.001f,
        )
        // 删除前阈值处 morph = 1 -> 28dp；删除后 nativeRadius 变为 28dp、morph 回落过程始终恒为 28dp，无二次回弹
        assertEquals(
            28.dp.value,
            resolveSegmentedCornerTargetDp(nativeRadius = 4.dp, outerRadius = 28.dp, swipeMorph = 1f).value,
            0.001f,
        )
        assertEquals(
            28.dp.value,
            resolveSegmentedCornerTargetDp(nativeRadius = 28.dp, outerRadius = 28.dp, swipeMorph = 0.6f).value,
            0.001f,
        )
    }
}
