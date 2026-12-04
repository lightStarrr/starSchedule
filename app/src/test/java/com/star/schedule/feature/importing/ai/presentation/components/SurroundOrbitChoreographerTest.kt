package com.star.schedule.feature.importing.ai.presentation.components

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurroundOrbitChoreographerTest {

    private val density = 2.75f
    private val stage = SurroundStageSpec(
        containerWidthPx = 1080f,
        containerHeightPx = 2400f,
        edgePaddingPx = 14f * density,
        topSafeInsetPx = 54f * density,
        bottomSafeLimitPx = 1980f,
        avatarCenterX = 540f,
        avatarCenterY = 1120f,
        clearanceRadiusPx = 108f * density,
        baseRxPx = 132f * density,
        baseRyPx = 160f * density,
        frontOffsetYPx = 108f * density,
    )

    private fun buildSpecs(count: Int): List<SurroundCardSpec> = (1..count).map { idx ->
        SurroundCardSpec(
            id = idx.toLong(),
            cardWidthPx = 52f * density,
            cardHeightPx = 58f * density,
            baseTiltDeg = if (idx % 2 == 0) 11f else -12f,
            seedOffsetX = if (idx % 2 == 0) 90f * density else -90f * density,
            seedOffsetY = -40f * density * idx,
        )
    }

    @Test
    fun `top card curves around side of avatar to front without crossing avatar center and settles smoothly`() {
        val choreographer = SurroundOrbitChoreographer()
        val specs = buildSpecs(3)
        // 先直达 360° 初始环绕，选出位于正上方附近的卡片
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = null,
            avoidBottomArea = false,
            instant = true,
        )
        val topCardId = specs.minBy { idSpec ->
            choreographer.getPose(idSpec.id)!!.offsetY
        }.id
        val startPose = choreographer.getPose(topCardId)!!
        assertTrue("Expected card above avatar, got y=${startPose.offsetY}", startPose.offsetY < -80f * density)

        // 聚焦正上方卡片：应从角色侧面绕下身前，全程不得穿过角色中心
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = topCardId,
            avoidBottomArea = false,
            instant = false,
        )
        assertFalse(choreographer.isSettled())

        val minPassClearance = stage.clearanceRadiusPx * 0.78f - 1.5f
        var maxSideExcursionX = 0f
        var settledAtStep = -1
        for (frame in 1..240) {
            choreographer.step(1f / 60f, stage)
            val pose = choreographer.getPose(topCardId)!!
            val distFromAvatar = hypot(pose.offsetX, pose.offsetY)
            assertTrue(
                "Frame $frame crossed into avatar clearance: dist=$distFromAvatar < $minPassClearance",
                distFromAvatar >= minPassClearance,
            )
            maxSideExcursionX = maxOf(maxSideExcursionX, abs(pose.offsetX))
            if (settledAtStep < 0 && choreographer.isSettled()) {
                settledAtStep = frame
            }
        }

        // 侧面绕行横向偏移显著，且动画节奏舒缓（不低于 ~0.45s 瞬移，且能在合理帧数内收敛休眠）
        assertTrue(
            "Expected wide side detour around avatar, maxSideExcursionX=${maxSideExcursionX / density}dp",
            maxSideExcursionX >= 85f * density,
        )
        assertTrue("Expected calm animation pace and clean VSync sleep, settledAtStep=$settledAtStep", settledAtStep in 35..220)

        val finalPose = choreographer.getPose(topCardId)!!
        assertEquals(0f, finalPose.offsetX, 2.5f)
        assertEquals(stage.frontOffsetYPx, finalPose.offsetY, 2.5f)
    }

    @Test
    fun `entering focus preserves spatial left-to-right order without left-right crossing`() {
        val choreographer = SurroundOrbitChoreographer()
        val specs = buildSpecs(4)
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = null,
            avoidBottomArea = false,
            instant = true,
        )
        val idlePoses = choreographer.snapshotPoses()
        val topLeftId = specs.minBy { s -> idlePoses.getValue(s.id).let { it.offsetX + it.offsetY } }.id

        // 其余 3 张卡按进入前的真实屏幕横向方位应当保持左 -> 中 -> 右顺序，不发生对调乱飞
        val remainingSortedByInitialSide = specs
            .map { it.id }
            .filter { it != topLeftId }
            .sortedBy { id ->
                val p = idlePoses.getValue(id)
                // 左下半区排最左，右上半区居中，右下半区排最右
                SurroundOrbitChoreographer.normalizeNearDeg(
                    (kotlin.math.atan2(p.offsetY, p.offsetX) * (180.0 / Math.PI)).toFloat(),
                    -90f,
                )
            }

        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = topLeftId,
            avoidBottomArea = false,
            instant = true,
        )
        assertEquals(remainingSortedByInitialSide, choreographer.currentArcOrderIds)

        val focusedArcPoses = choreographer.currentArcOrderIds.map { choreographer.getPose(it)!! }
        assertTrue(focusedArcPoses[0].offsetX < focusedArcPoses[1].offsetX)
        assertTrue(focusedArcPoses[1].offsetX < focusedArcPoses[2].offsetX)
    }

    @Test
    fun `switching focused file steps outgoing card to side wing, keeps opposite side calm, and parts neighbors with soft magnetic bubble`() {
        val choreographer = SurroundOrbitChoreographer()
        val specs = buildSpecs(5)
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = 1L,
            avoidBottomArea = false,
            instant = true,
        )
        val initialOrder = choreographer.currentArcOrderIds
        assertEquals(4, initialOrder.size)
        val farLeftId = initialOrder[0]
        val upperLeftId = initialOrder[1]
        val upperRightId = initialOrder[2]
        val farRightId = initialOrder[3]

        // 1. 切换查看最右侧翼卡片 farRightId：其余 3 张槽位下标完全不变，远端左翼几乎不动，同侧双卡靠磁力与内外轨平滑错身
        val farLeftStart = choreographer.getPose(farLeftId)!!
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = farRightId,
            avoidBottomArea = false,
            instant = false,
        )
        assertEquals(listOf(farLeftId, upperLeftId, upperRightId, 1L), choreographer.currentArcOrderIds)

        var maxFarLeftDrift = 0f
        var minSameSidePairDist = Float.MAX_VALUE
        repeat(180) {
            choreographer.step(1f / 60f, stage)
            val farLeftNow = choreographer.getPose(farLeftId)!!
            maxFarLeftDrift = maxOf(
                maxFarLeftDrift,
                hypot(farLeftNow.offsetX - farLeftStart.offsetX, farLeftNow.offsetY - farLeftStart.offsetY),
            )
            val inPose = choreographer.getPose(farRightId)!!
            val outPose = choreographer.getPose(1L)!!
            minSameSidePairDist = minOf(
                minSameSidePairDist,
                hypot(inPose.offsetX - outPose.offsetX, inPose.offsetY - outPose.offsetY),
            )
        }
        assertTrue(
            "Opposite wing card should stay calm, drifted ${maxFarLeftDrift / density}dp",
            maxFarLeftDrift < 12f * density,
        )
        assertTrue(
            "Incoming and outgoing cards should part around each other instead of colliding center-on-center, minDist=${minSameSidePairDist / density}dp",
            minSameSidePairDist >= 26f * density,
        )

        // 2. 再切换查看左上方卡片 upperLeftId：经过左翼卡片 farLeftId 时，farLeftId 产生磁力避让偏移与轻柔倾角，右半区两张卡片槽位保持不动
        choreographer.snapAllToTargets(stage)
        val rightWingBefore = choreographer.getPose(1L)!!
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = upperLeftId,
            avoidBottomArea = false,
            instant = false,
        )
        // 旧焦点 farRightId 就近退入最左翼 index 0，farLeftId 顺移至 index 1，右半区 upperRightId 与 1L 槽位保持不变
        assertEquals(listOf(farRightId, farLeftId, upperRightId, 1L), choreographer.currentArcOrderIds)

        var maxDodgeTiltObserved = 0f
        var maxRightWingDrift = 0f
        repeat(200) {
            choreographer.step(1f / 60f, stage)
            val leftNeighborPose = choreographer.getPose(farLeftId)!!
            val outgoingPose = choreographer.getPose(farRightId)!!
            maxDodgeTiltObserved = maxOf(
                maxDodgeTiltObserved,
                abs(leftNeighborPose.dodgeTiltDeg),
                abs(outgoingPose.dodgeTiltDeg),
            )
            val rightWingNow = choreographer.getPose(1L)!!
            maxRightWingDrift = maxOf(
                maxRightWingDrift,
                hypot(rightWingNow.offsetX - rightWingBefore.offsetX, rightWingNow.offsetY - rightWingBefore.offsetY),
            )
        }
        assertTrue("Expected soft magnetic tilt response when cards pass, got $maxDodgeTiltObserved", maxDodgeTiltObserved > 0.4f)
        assertTrue("Unrelated right wing should remain calm, drifted ${maxRightWingDrift / density}dp", maxRightWingDrift < 16f * density)
        assertTrue(choreographer.isSettled())
    }

    @Test
    fun `avatar gaze vector follows focused card from initial orbit around side to front instead of freezing at start`() {
        val choreographer = SurroundOrbitChoreographer()
        val specs = buildSpecs(3)
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = null,
            avoidBottomArea = false,
            instant = true,
        )
        val topCardId = specs.minBy { choreographer.getPose(it.id)!!.offsetY }.id
        choreographer.syncTargets(
            specs = specs,
            stage = stage,
            focusedId = topCardId,
            avoidBottomArea = false,
            instant = false,
        )

        val refDist = 96f * density
        val initialPose = choreographer.getPose(topCardId)!!
        val initialGaze = computeAvatarGazeEyeOffset(
            deltaX = initialPose.offsetX,
            deltaY = initialPose.offsetY,
            referenceDistancePx = refDist,
            maxShiftX = 22f,
            maxShiftY = 14f,
        )
        assertTrue("Initially looking upward at top card, got $initialGaze", initialGaze.y < -8f)

        var maxLateralEyeShift = 0f
        repeat(180) {
            choreographer.step(1f / 60f, stage)
            val p = choreographer.getPose(topCardId)!!
            val gaze = computeAvatarGazeEyeOffset(
                deltaX = p.offsetX,
                deltaY = p.offsetY,
                referenceDistancePx = refDist,
                maxShiftX = 22f,
                maxShiftY = 14f,
            )
            maxLateralEyeShift = maxOf(maxLateralEyeShift, abs(gaze.x))
        }

        val finalPose = choreographer.getPose(topCardId)!!
        val finalGaze = computeAvatarGazeEyeOffset(
            deltaX = finalPose.offsetX,
            deltaY = finalPose.offsetY,
            referenceDistancePx = refDist,
            maxShiftX = 22f,
            maxShiftY = 14f,
        )
        assertTrue("Eyes should sweep sideways while card detours around cheek, maxX=$maxLateralEyeShift", maxLateralEyeShift > 15f)
        assertEquals(0f, finalGaze.x, 0.5f)
        assertEquals(14f, finalGaze.y, 0.5f)
    }
}
