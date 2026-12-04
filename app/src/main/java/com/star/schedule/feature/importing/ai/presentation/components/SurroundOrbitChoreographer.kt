package com.star.schedule.feature.importing.ai.presentation.components

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

internal data class SurroundCardSpec(
    val id: Long,
    val cardWidthPx: Float,
    val cardHeightPx: Float,
    val baseTiltDeg: Float,
    val jitterXPx: Float = 0f,
    val jitterYPx: Float = 0f,
    val seedOffsetX: Float = 0f,
    val seedOffsetY: Float = 0f,
)

internal data class SurroundStageSpec(
    val containerWidthPx: Float,
    val containerHeightPx: Float,
    val edgePaddingPx: Float,
    val topSafeInsetPx: Float,
    val bottomSafeLimitPx: Float,
    val avatarCenterX: Float,
    val avatarCenterY: Float,
    val clearanceRadiusPx: Float,
    val baseRxPx: Float,
    val baseRyPx: Float,
    val frontOffsetYPx: Float,
)

internal data class SurroundCardPose(
    val offsetX: Float,
    val offsetY: Float,
    val dodgeScaleDelta: Float = 0f,
    val dodgeTiltDeg: Float = 0f,
    val dynamicZBoost: Float = 0f,
)

/**
 * 环绕态极坐标绕行编舞与软磁力气泡场物理引擎（纯 Kotlin，无 Android / Compose 依赖）：
 *
 * 1. **侧边绕行进出焦点**：进入或离开身前焦点位（`+90° / -270°`）一律沿角色左/右侧椭圆弧绕行，绝不直线穿过角色面部；
 * 2. **保序邻近补位（方案 A）**：首次进入聚焦时按各卡片当前屏幕真实方位角顺序就近收拢成左→上→右弧，不交叉换边；
 *    切换查看下一个文件时，旧文件仅从侧边就近退入侧翼槽位，若新文件在上方，仅同侧邻卡顺补 1 格，另一侧卡片保持不动；
 * 3. **软磁力气泡场避让**：每张悬浮卡片具备柔性圆形斥力泡与右手螺旋切向滑移分量，移动中的文件靠近其他文件时，
 *    旁侧文件像浮标一样轻柔滑开并微倾让路，同时严格守住中心角色安全圈与屏幕内边距。
 */
internal class SurroundOrbitChoreographer {

    private enum class PassSide { Left, Right }

    private class BodyState(
        val id: Long,
        var cardWidthPx: Float,
        var cardHeightPx: Float,
        var baseTiltDeg: Float,
        var angleDeg: Float,
        var targetAngleDeg: Float,
        var velAngle: Float = 0f,
        var rx: Float,
        var targetRx: Float,
        var velRx: Float = 0f,
        var ry: Float,
        var targetRy: Float,
        var velRy: Float = 0f,
        var targetJitterX: Float = 0f,
        var targetJitterY: Float = 0f,
        var curJitterX: Float = 0f,
        var curJitterY: Float = 0f,
        var lanePeakPx: Float = 0f,
        var laneProgress: Float = 1f,
        var startAngleSpanDeg: Float = MIN_ANGLE_SPAN_DEG,
        var repelX: Float = 0f,
        var repelY: Float = 0f,
        var velRepelX: Float = 0f,
        var velRepelY: Float = 0f,
        var lastRepelAccMag: Float = 0f,
        var baseX: Float = 0f,
        var baseY: Float = 0f,
        var poseOffsetX: Float = 0f,
        var poseOffsetY: Float = 0f,
        var dodgeScaleDelta: Float = 0f,
        var dodgeTiltDeg: Float = 0f,
        var zBoost: Float = 0f,
    ) {
        val bubbleRadiusPx: Float
            get() = hypot(cardWidthPx, cardHeightPx) * BUBBLE_RADIUS_FACTOR
    }

    private val bodies = LinkedHashMap<Long, BodyState>()
    private val arcOrder = ArrayList<Long>()
    private var activeFocusedId: Long? = null
    private var lastOutgoingId: Long? = null
    private var lastAvoidBottomArea: Boolean = false
    private var lastStage: SurroundStageSpec? = null

    val currentArcOrderIds: List<Long>
        get() = arcOrder.toList()

    fun clear() {
        bodies.clear()
        arcOrder.clear()
        activeFocusedId = null
        lastOutgoingId = null
        lastAvoidBottomArea = false
        lastStage = null
    }

    fun getPose(id: Long): SurroundCardPose? {
        val b = bodies[id] ?: return null
        return SurroundCardPose(
            offsetX = b.poseOffsetX,
            offsetY = b.poseOffsetY,
            dodgeScaleDelta = b.dodgeScaleDelta,
            dodgeTiltDeg = b.dodgeTiltDeg,
            dynamicZBoost = b.zBoost,
        )
    }

    fun snapshotPoses(): Map<Long, SurroundCardPose> {
        val out = LinkedHashMap<Long, SurroundCardPose>(bodies.size)
        for ((id, b) in bodies) {
            out[id] = SurroundCardPose(
                offsetX = b.poseOffsetX,
                offsetY = b.poseOffsetY,
                dodgeScaleDelta = b.dodgeScaleDelta,
                dodgeTiltDeg = b.dodgeTiltDeg,
                dynamicZBoost = b.zBoost,
            )
        }
        return out
    }

    fun isSettled(): Boolean {
        if (bodies.isEmpty()) return true
        for (b in bodies.values) {
            if (abs(b.targetAngleDeg - b.angleDeg) > SETTLE_ANGLE_EPS_DEG) return false
            if (abs(b.velAngle) > SETTLE_VEL_ANGLE_EPS) return false
            if (abs(b.targetRx - b.rx) > SETTLE_POS_EPS_PX) return false
            if (abs(b.targetRy - b.ry) > SETTLE_POS_EPS_PX) return false
            if (abs(b.velRx) > SETTLE_VEL_POS_EPS || abs(b.velRy) > SETTLE_VEL_POS_EPS) return false
            if (hypot(b.velRepelX, b.velRepelY) > SETTLE_VEL_POS_EPS) return false
            if (b.lastRepelAccMag > SETTLE_ACC_POS_EPS) return false
        }
        return true
    }

    fun syncTargets(
        specs: List<SurroundCardSpec>,
        stage: SurroundStageSpec,
        focusedId: Long?,
        avoidBottomArea: Boolean,
        instant: Boolean = false,
    ) {
        lastStage = stage
        if (specs.isEmpty()) {
            clear()
            return
        }

        val activeIds = HashSet<Long>(specs.size)
        specs.forEach { spec -> activeIds += spec.id }
        val stale = bodies.keys.filter { it !in activeIds }
        stale.forEach { removedId ->
            bodies.remove(removedId)
            arcOrder.remove(removedId)
        }

        // 为首次进入环绕引擎的卡片按其当前真实坐标（如 Input 态位置）无缝建档，保证第 0 帧零跳变
        for (spec in specs) {
            val existing = bodies[spec.id]
            if (existing != null) {
                existing.cardWidthPx = spec.cardWidthPx
                existing.cardHeightPx = spec.cardHeightPx
                existing.baseTiltDeg = spec.baseTiltDeg
            } else {
                val seedDist = hypot(spec.seedOffsetX, spec.seedOffsetY)
                val seedAngleDeg = if (seedDist > 1f) {
                    (atan2(spec.seedOffsetY, spec.seedOffsetX) * RAD_TO_DEG)
                } else {
                    90f
                }
                val initR = seedDist.coerceAtLeast(stage.clearanceRadiusPx * 0.5f)
                bodies[spec.id] = BodyState(
                    id = spec.id,
                    cardWidthPx = spec.cardWidthPx,
                    cardHeightPx = spec.cardHeightPx,
                    baseTiltDeg = spec.baseTiltDeg,
                    angleDeg = seedAngleDeg,
                    targetAngleDeg = seedAngleDeg,
                    rx = initR,
                    targetRx = stage.baseRxPx,
                    ry = initR,
                    targetRy = stage.baseRyPx,
                    baseX = spec.seedOffsetX,
                    baseY = spec.seedOffsetY,
                    poseOffsetX = spec.seedOffsetX,
                    poseOffsetY = spec.seedOffsetY,
                )
            }
        }

        val specById = specs.associateBy { it.id }
        val validFocus = if (!avoidBottomArea && focusedId != null && bodies.containsKey(focusedId)) {
            focusedId
        } else {
            null
        }
        val prevFocus = activeFocusedId
        val modeChanged = (validFocus != prevFocus) || (avoidBottomArea != lastAvoidBottomArea)
        activeFocusedId = validFocus
        lastAvoidBottomArea = avoidBottomArea
        if (prevFocus != null && prevFocus != validFocus) {
            lastOutgoingId = prevFocus
        }

        val total = specs.size
        val densityScale = (stage.baseRxPx / 132f).coerceAtLeast(1f)

        when {
            // 1. 常规 360° 悬浮环绕（无聚焦、无底部问答遮挡）
            validFocus == null && !avoidBottomArea -> {
                val targetAngles = surroundRingAnglesDeg(total)
                    .map { normalizeNearDeg(it, -90f) }
                    .sorted()
                val orderedBodies = bodies.values.sortedBy { b ->
                    if (b.id == prevFocus) 90f else normalizeNearDeg(b.angleDeg, -90f)
                }
                val jitterScale = if (total <= 6) 0.45f else 0.2f

                orderedBodies.forEachIndexed { idx, body ->
                    val spec = specById.getValue(body.id)
                    val destCanon = targetAngles[idx]
                    val radialFactor = if (total >= 6) {
                        if (idx % 2 == 0) 0.94f else 1.10f
                    } else {
                        1f
                    }
                    val radii = resolveSafeEllipseRadii(
                        stage = stage,
                        cardWidthPx = spec.cardWidthPx,
                        cardHeightPx = spec.cardHeightPx,
                        sinAngle = sin(destCanon * DEG_TO_RAD),
                        radialFactor = radialFactor,
                        isArcMode = false,
                    )

                    if (modeChanged || instant) {
                        if (body.id == prevFocus && !instant) {
                            val distViaLeft = abs(destCanon - (-270f))
                            val distViaRight = abs(destCanon - 90f)
                            val startRef = if (distViaLeft <= distViaRight) -270f else 90f
                            body.angleDeg = normalizeNearDeg(body.angleDeg, startRef)
                            beginTransition(body, destCanon, lanePeakPx = -10f * densityScale)
                        } else {
                            body.angleDeg = normalizeNearDeg(body.angleDeg, -90f)
                            beginTransition(body, destCanon, lanePeakPx = 0f)
                        }
                    } else {
                        body.targetAngleDeg = normalizeNearDeg(destCanon, body.targetAngleDeg)
                    }

                    body.targetRx = radii.first
                    body.targetRy = radii.second
                    body.targetJitterX = spec.jitterXPx * jitterScale
                    body.targetJitterY = spec.jitterYPx * jitterScale
                    body.zBoost = idx * 0.1f
                }
                arcOrder.clear()
            }

            // 2. 底部问答弹出（avoidBottomArea = true）：全员收拢至上方与左右弧线避让底部
            validFocus == null && avoidBottomArea -> {
                if (arcOrder.size != total || !arcOrder.all { bodies.containsKey(it) }) {
                    arcOrder.clear()
                    bodies.values
                        .sortedBy { b ->
                            if (b.id == prevFocus) 90f else normalizeNearDeg(b.angleDeg, -90f)
                        }
                        .mapTo(arcOrder) { it.id }
                }
                val slots = arcSlotAnglesDeg(arcOrder.size)
                val jitterScale = if (total <= 5) 0.35f else 0.16f

                arcOrder.forEachIndexed { slotIdx, id ->
                    val body = bodies.getValue(id)
                    val spec = specById.getValue(id)
                    val destAngle = slots[slotIdx]
                    val radialFactor = if (total >= 6) {
                        if (slotIdx % 2 == 0) 0.92f else 1.08f
                    } else {
                        1f
                    }
                    val radii = resolveSafeEllipseRadii(
                        stage = stage,
                        cardWidthPx = spec.cardWidthPx,
                        cardHeightPx = spec.cardHeightPx,
                        sinAngle = sin(destAngle * DEG_TO_RAD),
                        radialFactor = radialFactor,
                        isArcMode = true,
                    )
                    if (modeChanged || instant) {
                        if (id == prevFocus && !instant) {
                            val distViaLeft = abs(destAngle - (-270f))
                            val distViaRight = abs(destAngle - 90f)
                            val startRef = if (distViaLeft <= distViaRight) -270f else 90f
                            body.angleDeg = normalizeNearDeg(body.angleDeg, startRef)
                            beginTransition(body, destAngle, lanePeakPx = -10f * densityScale)
                        } else {
                            body.angleDeg = normalizeNearDeg(body.angleDeg, -90f)
                            beginTransition(body, destAngle, lanePeakPx = 0f)
                        }
                    } else {
                        body.targetAngleDeg = normalizeNearDeg(destAngle, body.targetAngleDeg)
                    }
                    body.targetRx = radii.first
                    body.targetRy = radii.second
                    body.targetJitterX = spec.jitterXPx * jitterScale
                    body.targetJitterY = spec.jitterYPx * jitterScale
                    body.zBoost = slotIdx * 0.1f
                }
            }

            // 3. 身前聚焦查看（方案 A：侧边绕过角色 + 保序邻近顺补 + 软磁力气泡避让）
            else -> {
                val incoming = bodies.getValue(validFocus!!)
                val incomingSpec = specById.getValue(validFocus)
                val incomingCanon = normalizeNearDeg(incoming.angleDeg, -90f)
                val nonFocusedCount = total - 1
                val frontRy = resolveSafeFrontOffsetY(stage, incomingSpec.cardHeightPx)
                val frontPassRx = resolveSafeEllipseRadii(
                    stage = stage,
                    cardWidthPx = incomingSpec.cardWidthPx,
                    cardHeightPx = incomingSpec.cardHeightPx,
                    sinAngle = 0f,
                    radialFactor = 1f,
                    isArcMode = true,
                ).first

                val canRunWingHandoff = prevFocus != null &&
                    prevFocus != validFocus &&
                    bodies.containsKey(prevFocus) &&
                    arcOrder.size == nonFocusedCount &&
                    arcOrder.contains(validFocus) &&
                    arcOrder.all { it != prevFocus && bodies.containsKey(it) }

                if (!canRunWingHandoff) {
                    // 3a) 从环绕态首次进入聚焦（或同一聚焦卡片仅更新安全边界）
                    val needsRebuildOrder = modeChanged ||
                        instant ||
                        arcOrder.size != nonFocusedCount ||
                        !arcOrder.all { it != validFocus && bodies.containsKey(it) }
                    if (needsRebuildOrder) {
                        val enterSide = if (incomingCanon < -92f) PassSide.Left else PassSide.Right
                        incoming.angleDeg = incomingCanon
                        beginTransition(
                            body = incoming,
                            targetAngleDeg = if (enterSide == PassSide.Left) -270f else 90f,
                            lanePeakPx = 12f * densityScale,
                        )
                        arcOrder.clear()
                        bodies.values
                            .filter { it.id != validFocus }
                            .sortedBy { normalizeNearDeg(it.angleDeg, -90f) }
                            .mapTo(arcOrder) { it.id }
                    }

                    incoming.targetRx = frontPassRx
                    incoming.targetRy = frontRy
                    incoming.targetJitterX = 0f
                    incoming.targetJitterY = 0f
                    incoming.zBoost = FOCUSED_Z_BOOST

                    val slots = arcSlotAnglesDeg(arcOrder.size)
                    val jitterScale = if (nonFocusedCount <= 5) 0.35f else 0.16f
                    arcOrder.forEachIndexed { slotIdx, id ->
                        val body = bodies.getValue(id)
                        val spec = specById.getValue(id)
                        val destAngle = slots[slotIdx]
                        val radialFactor = if (nonFocusedCount >= 6) {
                            if (slotIdx % 2 == 0) 0.92f else 1.08f
                        } else {
                            1f
                        }
                        val radii = resolveSafeEllipseRadii(
                            stage = stage,
                            cardWidthPx = spec.cardWidthPx,
                            cardHeightPx = spec.cardHeightPx,
                            sinAngle = sin(destAngle * DEG_TO_RAD),
                            radialFactor = radialFactor,
                            isArcMode = true,
                        )
                        if (modeChanged || instant) {
                            body.angleDeg = normalizeNearDeg(body.angleDeg, -90f)
                            beginTransition(body, destAngle, lanePeakPx = 0f)
                        } else {
                            body.targetAngleDeg = normalizeNearDeg(destAngle, body.targetAngleDeg)
                        }
                        body.targetRx = radii.first
                        body.targetRy = radii.second
                        body.targetJitterX = spec.jitterXPx * jitterScale
                        body.targetJitterY = spec.jitterYPx * jitterScale
                        body.zBoost = slotIdx * 0.1f
                    }
                } else {
                    // 3b) 从当前文件 prevFocus 切换查看下一个文件 validFocus（方案 A 侧翼就近让位 + 邻近顺补）
                    val vacatedIdx = arcOrder.indexOf(validFocus)
                    val lastIdx = arcOrder.lastIndex
                    val enterSide: PassSide
                    val exitSide: PassSide

                    when {
                        lastIdx <= 0 -> {
                            enterSide = if (incomingCanon <= -90f) PassSide.Left else PassSide.Right
                            exitSide = enterSide
                            if (arcOrder.isNotEmpty()) arcOrder[0] = prevFocus
                        }

                        vacatedIdx == 0 -> {
                            enterSide = PassSide.Left
                            exitSide = PassSide.Left
                            arcOrder[0] = prevFocus
                        }

                        vacatedIdx == lastIdx -> {
                            enterSide = PassSide.Right
                            exitSide = PassSide.Right
                            arcOrder[lastIdx] = prevFocus
                        }

                        else -> {
                            val distLeft = vacatedIdx
                            val distRight = lastIdx - vacatedIdx
                            if (distLeft <= distRight) {
                                exitSide = PassSide.Left
                                arcOrder.removeAt(vacatedIdx)
                                arcOrder.add(0, prevFocus)
                            } else {
                                exitSide = PassSide.Right
                                arcOrder.removeAt(vacatedIdx)
                                arcOrder.add(prevFocus)
                            }
                            enterSide = when {
                                incomingCanon < -92f -> PassSide.Left
                                incomingCanon > -88f -> PassSide.Right
                                exitSide == PassSide.Left -> PassSide.Right
                                else -> PassSide.Left
                            }
                        }
                    }

                    val sameSideSwap = enterSide == exitSide
                    incoming.angleDeg = incomingCanon
                    beginTransition(
                        body = incoming,
                        targetAngleDeg = if (enterSide == PassSide.Left) -270f else 90f,
                        lanePeakPx = (if (sameSideSwap) 22f else 11f) * densityScale,
                    )
                    incoming.targetRx = frontPassRx
                    incoming.targetRy = frontRy
                    incoming.targetJitterX = 0f
                    incoming.targetJitterY = 0f
                    incoming.zBoost = FOCUSED_Z_BOOST

                    val slots = arcSlotAnglesDeg(arcOrder.size)
                    val jitterScale = if (nonFocusedCount <= 5) 0.35f else 0.16f
                    arcOrder.forEachIndexed { slotIdx, id ->
                        val body = bodies.getValue(id)
                        val spec = specById.getValue(id)
                        val destAngle = slots[slotIdx]
                        val radialFactor = if (nonFocusedCount >= 6) {
                            if (slotIdx % 2 == 0) 0.92f else 1.08f
                        } else {
                            1f
                        }
                        val radii = resolveSafeEllipseRadii(
                            stage = stage,
                            cardWidthPx = spec.cardWidthPx,
                            cardHeightPx = spec.cardHeightPx,
                            sinAngle = sin(destAngle * DEG_TO_RAD),
                            radialFactor = radialFactor,
                            isArcMode = true,
                        )
                        if (id == prevFocus) {
                            val outStartRef = if (exitSide == PassSide.Left) -270f else 90f
                            body.angleDeg = normalizeNearDeg(body.angleDeg, outStartRef)
                            beginTransition(
                                body = body,
                                targetAngleDeg = destAngle,
                                lanePeakPx = (if (sameSideSwap) -18f else -7f) * densityScale,
                            )
                            // 旧文件略微提前滑开半拍，让新旧文件在侧边错峰擦肩
                            body.velAngle += sign(destAngle - body.angleDeg) * OUTGOING_LEAD_DEG_PER_SEC
                            body.zBoost = OUTGOING_Z_BOOST
                        } else {
                            body.angleDeg = normalizeNearDeg(body.angleDeg, -90f)
                            beginTransition(body, destAngle, lanePeakPx = 0f)
                            body.zBoost = slotIdx * 0.1f
                        }
                        body.targetRx = radii.first
                        body.targetRy = radii.second
                        body.targetJitterX = spec.jitterXPx * jitterScale
                        body.targetJitterY = spec.jitterYPx * jitterScale
                    }
                }
            }
        }

        if (instant) {
            snapAllToTargets(stage)
        } else {
            // 同步首帧基准展示点，防止新加入项在第 0 帧等待下一次 VSync
            recomputePoses(stage)
        }
    }

    fun snapAllToTargets(stage: SurroundStageSpec? = lastStage) {
        val activeStage = stage ?: return
        for (b in bodies.values) {
            b.angleDeg = b.targetAngleDeg
            b.velAngle = 0f
            b.rx = b.targetRx
            b.velRx = 0f
            b.ry = b.targetRy
            b.velRy = 0f
            b.curJitterX = b.targetJitterX
            b.curJitterY = b.targetJitterY
            b.laneProgress = 1f
            b.repelX = 0f
            b.repelY = 0f
            b.velRepelX = 0f
            b.velRepelY = 0f
            b.dodgeScaleDelta = 0f
            b.dodgeTiltDeg = 0f
        }
        // 在无动画直达模式下也对静止重合做少量松弛收敛，保证安全间距
        recomputePoses(activeStage)
    }

    fun step(dtSeconds: Float, stage: SurroundStageSpec? = lastStage) {
        val activeStage = stage ?: return
        if (bodies.isEmpty()) return
        val clampedTotalDt = dtSeconds.coerceIn(0f, MAX_FRAME_DT_SEC)
        if (clampedTotalDt <= 0f) return

        val subSteps = ((clampedTotalDt / MAX_SUBSTEP_DT_SEC).toInt() + 1).coerceIn(1, 4)
        val dt = clampedTotalDt / subSteps
        repeat(subSteps) {
            stepSingle(dt, activeStage)
        }
    }

    private fun stepSingle(dt: Float, stage: SurroundStageSpec) {
        val bodyList = bodies.values.toList()
        val densityScale = (stage.baseRxPx / 132f).coerceAtLeast(1f)

        // 1. 推进舒缓极坐标弹簧（角度、椭圆半径与微抖动平滑插值）
        for (b in bodyList) {
            val aAng = (b.targetAngleDeg - b.angleDeg) * ORBIT_SPRING_STIFFNESS -
                b.velAngle * ORBIT_SPRING_DAMPING
            b.velAngle += aAng * dt
            b.angleDeg += b.velAngle * dt

            val aRx = (b.targetRx - b.rx) * ORBIT_SPRING_STIFFNESS -
                b.velRx * ORBIT_SPRING_DAMPING
            b.velRx += aRx * dt
            b.rx += b.velRx * dt

            val aRy = (b.targetRy - b.ry) * ORBIT_SPRING_STIFFNESS -
                b.velRy * ORBIT_SPRING_DAMPING
            b.velRy += aRy * dt
            b.ry += b.velRy * dt

            val jitterLerp = (dt * 6.5f).coerceAtMost(1f)
            b.curJitterX += (b.targetJitterX - b.curJitterX) * jitterLerp
            b.curJitterY += (b.targetJitterY - b.curJitterY) * jitterLerp

            val remDeg = abs(b.targetAngleDeg - b.angleDeg)
            b.laneProgress = (1f - remDeg / b.startAngleSpanDeg.coerceAtLeast(MIN_ANGLE_SPAN_DEG))
                .coerceIn(0f, 1f)

            val laneBump = b.lanePeakPx * sin(PI.toFloat() * b.laneProgress)
            val rad = b.angleDeg * DEG_TO_RAD
            val cosA = cos(rad)
            val sinA = sin(rad)
            val rawX = cosA * (b.rx + laneBump) + b.curJitterX
            val rawY = sinA * (b.ry + laneBump * 0.68f) + b.curJitterY

            val isFocusedCard = b.id == activeFocusedId
            if (isFocusedCard) {
                // 聚焦卡片靠近身前终点时平滑收向 (0, frontOffsetY)，中段绕行时守住侧向角色安全圈
                val minMidClearance = stage.clearanceRadiusPx * PASSING_CLEARANCE_RATIO
                val settled = enforceSafetyBounds(
                    offsetX = rawX,
                    offsetY = rawY,
                    fallbackX = cosA,
                    fallbackY = sinA,
                    cardWidthPx = b.cardWidthPx,
                    cardHeightPx = b.cardHeightPx,
                    stage = stage,
                    minClearancePx = min(minMidClearance, hypot(0f, b.targetRy)),
                )
                b.baseX = settled.x
                b.baseY = settled.y
            } else {
                // 运动途中允许内缩至 PASSING_CLEARANCE_RATIO 以留出宽裕错车走廊，落位静止时回归完整 clearanceRadiusPx
                val transitBlend = sin(PI.toFloat() * b.laneProgress).coerceIn(0f, 1f)
                val effectiveClearance = stage.clearanceRadiusPx *
                    (1f - (1f - PASSING_CLEARANCE_RATIO) * transitBlend)
                val settled = settleAttachmentCoords(
                    offsetX = rawX,
                    offsetY = rawY,
                    fallbackX = cosA,
                    fallbackY = sinA,
                    avatarCenterX = stage.avatarCenterX,
                    avatarCenterY = stage.avatarCenterY,
                    containerWidthPx = stage.containerWidthPx,
                    containerHeightPx = stage.containerHeightPx,
                    cardWidthPx = b.cardWidthPx,
                    cardHeightPx = b.cardHeightPx,
                    edgePaddingPx = stage.edgePaddingPx,
                    topSafeInsetPx = stage.topSafeInsetPx,
                    bottomSafeLimitPx = stage.bottomSafeLimitPx,
                    clearanceRadiusPx = effectiveClearance,
                )
                b.baseX = settled.x
                b.baseY = settled.y
            }
        }

        // 2. 软磁力气泡场：计算成对柔性排斥力 + 右手螺旋切向滑移力
        val n = bodyList.size
        val fxArr = FloatArray(n)
        val fyArr = FloatArray(n)

        for (i in 0 until n) {
            val ci = bodyList[i]
            val xi = ci.baseX + ci.repelX
            val yi = ci.baseY + ci.repelY
            for (j in i + 1 until n) {
                val cj = bodyList[j]
                val xj = cj.baseX + cj.repelX
                val yj = cj.baseY + cj.repelY

                val dx = xi - xj
                val dy = yi - yj
                val dist = hypot(dx, dy)
                val minDist = (ci.bubbleRadiusPx + cj.bubbleRadiusPx) * BUBBLE_SPACING_MULTIPLIER
                if (dist < minDist) {
                    val safeDist = dist.coerceAtLeast(1f)
                    val nx = if (dist > 1f) dx / safeDist else 1f
                    val ny = if (dist > 1f) dy / safeDist else 0f
                    // 右手切向分量使两张迎面靠近的卡片像水滴一样一内一外顺滑错开，不会顶死在连线上
                    val tx = -ny
                    val ty = nx

                    // 只有至少一方在明显移动（未到位）时才激活切向旋流，静止收尾仅保留保守径向斥力以便快速收敛休眠
                    val iMoving = abs(ci.targetAngleDeg - ci.angleDeg) > 2f || abs(ci.velAngle) > 6f
                    val jMoving = abs(cj.targetAngleDeg - cj.angleDeg) > 2f || abs(cj.velAngle) > 6f
                    val activeTransit = iMoving || jMoving
                    val motionScale = if (activeTransit) 1f else 0.3f

                    val overlap = (minDist - dist) * motionScale
                    val wi = resolveRepelMobilityWeight(ci.id, cj.id)
                    val wj = 1f - wi

                    val pushMag = overlap * REPEL_PUSH_GAIN
                    val swirlMag = if (activeTransit) overlap * REPEL_SWIRL_GAIN else 0f

                    fxArr[i] += (nx * pushMag + tx * swirlMag) * wi
                    fyArr[i] += (ny * pushMag + ty * swirlMag) * wi
                    fxArr[j] -= (nx * pushMag + tx * swirlMag) * wj
                    fyArr[j] -= (ny * pushMag + ty * swirlMag) * wj
                }
            }
        }

        // 3. 积分磁力弹性位移并施加中心角色避让圈与屏幕安全边界守护
        val passGuardClearance = stage.clearanceRadiusPx * PASSING_CLEARANCE_RATIO
        for (idx in 0 until n) {
            val b = bodyList[idx]
            val isFocus = b.id == activeFocusedId
            val ax = fxArr[idx] - b.repelX * REPEL_RETURN_STIFFNESS - b.velRepelX * REPEL_RETURN_DAMPING
            val ay = fyArr[idx] - b.repelY * REPEL_RETURN_STIFFNESS - b.velRepelY * REPEL_RETURN_DAMPING
            b.lastRepelAccMag = hypot(ax, ay)
            b.velRepelX += ax * dt
            b.velRepelY += ay * dt
            b.repelX += b.velRepelX * dt
            b.repelY += b.velRepelY * dt

            // 焦点卡片接近身前落位点时与帧率无关地平滑衰减横向排斥偏移，确保最终稳稳停在正前方中轴线
            if (isFocus && abs(b.targetAngleDeg - b.angleDeg) < 15f) {
                val settleFade = (abs(b.targetAngleDeg - b.angleDeg) / 15f).coerceIn(0f, 1f)
                val decay = (1f - 6f * dt * (1f - settleFade)).coerceIn(0f, 1f)
                b.repelX *= decay
            }

            val minGuard = if (isFocus) {
                min(passGuardClearance, hypot(0f, b.targetRy))
            } else {
                passGuardClearance
            }
            val guarded = enforceSafetyBounds(
                offsetX = b.baseX + b.repelX,
                offsetY = b.baseY + b.repelY,
                fallbackX = b.baseX,
                fallbackY = b.baseY,
                cardWidthPx = b.cardWidthPx,
                cardHeightPx = b.cardHeightPx,
                stage = stage,
                minClearancePx = minGuard,
            )
            b.repelX = guarded.x - b.baseX
            b.repelY = guarded.y - b.baseY
            b.poseOffsetX = guarded.x
            b.poseOffsetY = guarded.y

            val repelMagDp = hypot(b.repelX, b.repelY) / densityScale
            b.dodgeTiltDeg = if (isFocus) {
                0f
            } else {
                ((b.repelX / densityScale) * 0.24f).coerceIn(-MAX_DODGE_TILT_DEG, MAX_DODGE_TILT_DEG)
            }
            b.dodgeScaleDelta = if (isFocus) {
                0f
            } else {
                -(repelMagDp / 340f).coerceIn(0f, MAX_DODGE_SCALE_SHRINK)
            }
        }
    }

    private fun recomputePoses(stage: SurroundStageSpec) {
        for (b in bodies.values) {
            val rad = b.angleDeg * DEG_TO_RAD
            val cosA = cos(rad)
            val sinA = sin(rad)
            val isFocus = b.id == activeFocusedId
            val laneBump = b.lanePeakPx * sin(PI.toFloat() * b.laneProgress)
            val rawX = cosA * (b.rx + laneBump) + b.curJitterX
            val rawY = sinA * (b.ry + laneBump * 0.68f) + b.curJitterY
            val point = if (isFocus && abs(b.targetAngleDeg - b.angleDeg) < 1f) {
                OrbitPoint(0f, b.targetRy)
            } else {
                val guard = if (isFocus) {
                    min(stage.clearanceRadiusPx * PASSING_CLEARANCE_RATIO, hypot(0f, b.targetRy))
                } else {
                    stage.clearanceRadiusPx
                }
                enforceSafetyBounds(
                    offsetX = rawX,
                    offsetY = rawY,
                    fallbackX = cosA,
                    fallbackY = sinA,
                    cardWidthPx = b.cardWidthPx,
                    cardHeightPx = b.cardHeightPx,
                    stage = stage,
                    minClearancePx = guard,
                )
            }
            b.baseX = point.x
            b.baseY = point.y
            b.poseOffsetX = point.x + b.repelX
            b.poseOffsetY = point.y + b.repelY
        }
    }

    private fun resolveRepelMobilityWeight(idA: Long, idB: Long): Float {
        val aFocus = idA == activeFocusedId
        val bFocus = idB == activeFocusedId
        if (aFocus && !bFocus) return FOCUSED_REPEL_WEIGHT
        if (!aFocus && bFocus) return 1f - FOCUSED_REPEL_WEIGHT
        val aOut = idA == lastOutgoingId
        val bOut = idB == lastOutgoingId
        if (aOut && !bOut) return 0.42f
        if (!aOut && bOut) return 0.58f
        return 0.5f
    }

    private fun beginTransition(body: BodyState, targetAngleDeg: Float, lanePeakPx: Float) {
        body.targetAngleDeg = targetAngleDeg
        body.startAngleSpanDeg = abs(targetAngleDeg - body.angleDeg).coerceAtLeast(MIN_ANGLE_SPAN_DEG)
        body.lanePeakPx = lanePeakPx
        body.laneProgress = if (abs(targetAngleDeg - body.angleDeg) < 0.5f) 1f else 0f
    }

    private fun resolveSafeFrontOffsetY(stage: SurroundStageSpec, cardHeightPx: Float): Float {
        val halfH = cardHeightPx / 2f
        val minCenterY = stage.topSafeInsetPx + halfH
        val effectiveBottom = min(stage.containerHeightPx - stage.edgePaddingPx, stage.bottomSafeLimitPx)
        val maxCenterY = maxOf(minCenterY, effectiveBottom - halfH)
        return (stage.avatarCenterY + stage.frontOffsetYPx)
            .coerceIn(minCenterY, maxCenterY) - stage.avatarCenterY
    }

    private fun resolveSafeEllipseRadii(
        stage: SurroundStageSpec,
        cardWidthPx: Float,
        cardHeightPx: Float,
        sinAngle: Float,
        radialFactor: Float,
        isArcMode: Boolean,
    ): Pair<Float, Float> {
        val maxSafeRx = (stage.containerWidthPx / 2f - stage.edgePaddingPx - cardWidthPx / 2f)
            .coerceAtLeast(stage.clearanceRadiusPx)
        val rx = min(stage.baseRxPx, maxSafeRx) * radialFactor

        val ry = if (isArcMode) {
            val maxUpRy = (stage.avatarCenterY - stage.topSafeInsetPx - cardHeightPx / 2f)
                .coerceAtLeast(stage.clearanceRadiusPx)
            val maxDownRy = (stage.bottomSafeLimitPx - stage.avatarCenterY - cardHeightPx / 2f)
                .coerceAtLeast(0f)
            val base = if (sinAngle < 0f) min(stage.baseRyPx, maxUpRy) else min(stage.baseRyPx, maxDownRy)
            base * radialFactor
        } else {
            val maxSafeRy = (
                min(stage.avatarCenterY - stage.topSafeInsetPx, stage.bottomSafeLimitPx - stage.avatarCenterY) -
                    cardHeightPx / 2f
                ).coerceAtLeast(stage.clearanceRadiusPx)
            min(stage.baseRyPx, maxSafeRy) * radialFactor
        }
        return rx to ry
    }

    private fun enforceSafetyBounds(
        offsetX: Float,
        offsetY: Float,
        fallbackX: Float,
        fallbackY: Float,
        cardWidthPx: Float,
        cardHeightPx: Float,
        stage: SurroundStageSpec,
        minClearancePx: Float,
    ): OrbitPoint = settleAttachmentCoords(
        offsetX = offsetX,
        offsetY = offsetY,
        fallbackX = fallbackX,
        fallbackY = fallbackY,
        avatarCenterX = stage.avatarCenterX,
        avatarCenterY = stage.avatarCenterY,
        containerWidthPx = stage.containerWidthPx,
        containerHeightPx = stage.containerHeightPx,
        cardWidthPx = cardWidthPx,
        cardHeightPx = cardHeightPx,
        edgePaddingPx = stage.edgePaddingPx,
        topSafeInsetPx = stage.topSafeInsetPx,
        bottomSafeLimitPx = stage.bottomSafeLimitPx,
        clearanceRadiusPx = minClearancePx.coerceAtLeast(0f),
    )

    companion object {
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()
        private const val RAD_TO_DEG = (180.0 / PI).toFloat()

        // 舒缓优雅的极坐标阻尼弹簧参数（约 0.85s 平滑弧线过渡，无急促弹跳）
        private const val ORBIT_SPRING_STIFFNESS = 66f
        private const val ORBIT_SPRING_DAMPING = 14.8f
        private const val OUTGOING_LEAD_DEG_PER_SEC = 48f

        // 软磁力气泡场参数（轻柔推开 + 右手切向滑移 + 柔顺归位）
        private const val BUBBLE_RADIUS_FACTOR = 0.45f
        private const val BUBBLE_SPACING_MULTIPLIER = 1.18f
        private const val REPEL_PUSH_GAIN = 340f
        private const val REPEL_SWIRL_GAIN = 145f
        private const val REPEL_RETURN_STIFFNESS = 62f
        private const val REPEL_RETURN_DAMPING = 15.2f
        private const val FOCUSED_REPEL_WEIGHT = 0.22f
        private const val PASSING_CLEARANCE_RATIO = 0.74f
        private const val MAX_DODGE_TILT_DEG = 9.5f
        private const val MAX_DODGE_SCALE_SHRINK = 0.075f

        private const val MIN_ANGLE_SPAN_DEG = 18f
        private const val MAX_FRAME_DT_SEC = 0.05f
        private const val MAX_SUBSTEP_DT_SEC = 1f / 60f

        private const val SETTLE_ANGLE_EPS_DEG = 0.08f
        private const val SETTLE_VEL_ANGLE_EPS = 0.45f
        private const val SETTLE_POS_EPS_PX = 0.3f
        private const val SETTLE_VEL_POS_EPS = 0.6f
        private const val SETTLE_ACC_POS_EPS = 4.0f

        internal const val FOCUSED_Z_BOOST = 900f
        internal const val OUTGOING_Z_BOOST = 40f

        internal fun normalizeNearDeg(angleDeg: Float, refDeg: Float): Float {
            val turns = ((refDeg - angleDeg) / 360f).roundToInt()
            return angleDeg + turns * 360f
        }

        internal fun surroundRingAnglesDeg(totalCount: Int): List<Float> = when (totalCount) {
            0 -> emptyList()
            1 -> listOf(-78f)
            2 -> listOf(-135f, 45f)
            3 -> List(3) { idx -> -90f + idx * 120f }
            4 -> List(4) { idx -> -135f + idx * 90f }
            else -> List(totalCount) { idx -> -102f + (360f / totalCount) * idx }
        }

        internal fun arcSlotAnglesDeg(totalCount: Int): List<Float> = when (totalCount) {
            0 -> emptyList()
            1 -> listOf(-90f)
            2 -> listOf(-145f, -35f)
            3 -> listOf(-170f, -90f, -10f)
            else -> {
                val startDeg = -200f
                val endDeg = 20f
                List(totalCount) { idx ->
                    startDeg + (endDeg - startDeg) * idx / (totalCount - 1).toFloat()
                }
            }
        }
    }
}
