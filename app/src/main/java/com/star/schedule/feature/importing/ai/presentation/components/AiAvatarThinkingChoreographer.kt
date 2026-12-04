package com.star.schedule.feature.importing.ai.presentation.components

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 四叶草角色「方案 F · 多段式自然思考剧场」实时姿态（基于 296×296 角色视口坐标系）：
 * - 第一幕（0.0s ~ 2.4s）：向斜上方歪头凝视，单侧微眯大小眼深度推演（奇偶幕自动镜像左右方向）；
 * - 切幕轻眨（2.4s ~ 2.56s）：自然快速轻眨眼过渡；
 * - 第二幕（2.56s ~ 4.75s）：左右两拍聚精会神扫视心算核验；
 * - 第三幕（4.75s ~ 5.65s）：四叶草轮廓顺时针弹性旋过 90° 换瓣（五官保持正立不颠倒）并配合闭眼果冻微点头；
 * - 第四幕（5.65s ~ 7.20s）：呼吸舒展回正，无缝衔接下一幕反方向推演。
 *
 * 当中途被打断退出思考态时，四叶草轮廓就近停留在已完成的 `k × 90°` 对称角，绝不倒转回 0°。
 */
internal data class AiAvatarThinkingPose(
    val translateX: Float = 0f,
    val translateY: Float = 0f,
    val tiltDegrees: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val bodySpinDegrees: Float = 0f,
    val eyeOffsetX: Float = 0f,
    val eyeOffsetY: Float = 0f,
    val leftEyeHeight: Float = DEFAULT_EYE_HEIGHT,
    val rightEyeHeight: Float = DEFAULT_EYE_HEIGHT,
    val blendWeight: Float = 0f,
) {
    internal companion object {
        const val DEFAULT_EYE_HEIGHT = 61f
        val Neutral = AiAvatarThinkingPose()
    }
}

internal class AiAvatarThinkingChoreographer {

    private val txSpring = SecondOrderSpring(0f)
    private val tySpring = SecondOrderSpring(0f)
    private val tiltSpring = SecondOrderSpring(0f)
    private val scaleXSpring = SecondOrderSpring(1f)
    private val scaleYSpring = SecondOrderSpring(1f)
    private val bodySpinSpring = SecondOrderSpring(0f)
    private val eyeXSpring = SecondOrderSpring(0f)
    private val eyeYSpring = SecondOrderSpring(0f)
    private val leftEyeHSpring = SecondOrderSpring(AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT)
    private val rightEyeHSpring = SecondOrderSpring(AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT)
    private val blendSpring = SecondOrderSpring(0f)

    private var wasThinking = false
    private var actElapsedSec = 0f
    private var sessionParity = 0
    private var lastTurnedActIndex = -1
    var completedQuarterTurns: Int = 0
        private set

    var currentPose: AiAvatarThinkingPose = AiAvatarThinkingPose.Neutral
        private set

    /**
     * 当退出思考态且所有弹簧均收敛到静止位（含最近的 `k × 90°` 花瓣角）时返回 true，
     * 供外层安全挂起帧循环，避免静止态空耗 VSync。
     */
    val isSettledIdle: Boolean
        get() = !wasThinking &&
            blendSpring.position < 0.002f &&
            abs(blendSpring.velocity) < 0.02f &&
            abs(txSpring.position) < 0.05f &&
            abs(tySpring.position) < 0.05f &&
            abs(tiltSpring.position) < 0.03f &&
            abs(scaleXSpring.position - 1f) < 0.002f &&
            abs(scaleYSpring.position - 1f) < 0.002f &&
            abs(bodySpinSpring.position - completedQuarterTurns * 90f) < 0.08f &&
            abs(bodySpinSpring.velocity) < 0.3f

    fun snapToIdle() {
        wasThinking = false
        actElapsedSec = 0f
        lastTurnedActIndex = -1
        txSpring.snapTo(0f)
        tySpring.snapTo(0f)
        tiltSpring.snapTo(0f)
        scaleXSpring.snapTo(1f)
        scaleYSpring.snapTo(1f)
        bodySpinSpring.snapTo(completedQuarterTurns * 90f)
        eyeXSpring.snapTo(0f)
        eyeYSpring.snapTo(0f)
        leftEyeHSpring.snapTo(AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT)
        rightEyeHSpring.snapTo(AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT)
        blendSpring.snapTo(0f)
        currentPose = AiAvatarThinkingPose(
            bodySpinDegrees = completedQuarterTurns * 90f,
        )
    }

    fun step(dtSeconds: Float, thinking: Boolean): AiAvatarThinkingPose {
        val safeDt = dtSeconds.coerceIn(0f, MAX_FRAME_DT_SEC)
        if (thinking && !wasThinking) {
            // 新一轮进入思考剧场：从第一幕重新起拍，并交替首发歪头方向，增加多次触发间的鲜活度
            actElapsedSec = 0f
            lastTurnedActIndex = -1
            sessionParity = (sessionParity + 1) and 1
        }
        wasThinking = thinking

        val target = if (thinking) {
            val prevElapsed = actElapsedSec
            actElapsedSec += safeDt
            evaluateTheaterTargets(
                elapsedSec = if (prevElapsed == 0f && safeDt > 0f) 0f else actElapsedSec,
            )
        } else {
            TheaterFrameTarget(
                tx = 0f,
                ty = 0f,
                tilt = 0f,
                scaleX = 1f,
                scaleY = 1f,
                bodySpinDegrees = completedQuarterTurns * 90f,
                eyeX = 0f,
                eyeY = 0f,
                leftEyeH = AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT,
                rightEyeH = AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT,
                bodyStiffness = EXIT_STIFFNESS,
                bodyDamping = EXIT_DAMPING,
                eyeStiffness = 260f,
            )
        }

        if (safeDt > 0f) {
            // 将单帧拆分为两个半步积分，保证高刚度眨眼弹簧在偶发掉帧（40ms）下依然绝对数值稳定
            val subDt = safeDt * 0.5f
            repeat(2) {
                txSpring.step(target.tx, target.bodyStiffness, target.bodyDamping, subDt)
                tySpring.step(target.ty, target.bodyStiffness, target.bodyDamping, subDt)
                tiltSpring.step(target.tilt, target.bodyStiffness, target.bodyDamping, subDt)
                scaleXSpring.step(target.scaleX, target.bodyStiffness * 1.1f, target.bodyDamping, subDt)
                scaleYSpring.step(target.scaleY, target.bodyStiffness * 1.1f, target.bodyDamping, subDt)
                bodySpinSpring.step(target.bodySpinDegrees, SPIN_STIFFNESS, SPIN_DAMPING, subDt)
                eyeXSpring.step(target.eyeX, 240f, 0.82f, subDt)
                eyeYSpring.step(target.eyeY, 240f, 0.82f, subDt)
                leftEyeHSpring.step(target.leftEyeH, target.eyeStiffness, 0.82f, subDt)
                rightEyeHSpring.step(target.rightEyeH, target.eyeStiffness, 0.82f, subDt)
                blendSpring.step(if (thinking) 1f else 0f, BLEND_STIFFNESS, BLEND_DAMPING, subDt)
            }
        }

        val weight = blendSpring.position.coerceIn(0f, 1f)
        val pose = AiAvatarThinkingPose(
            translateX = txSpring.position * weight,
            translateY = tySpring.position * weight,
            tiltDegrees = tiltSpring.position * weight,
            scaleX = 1f + (scaleXSpring.position - 1f) * weight,
            scaleY = 1f + (scaleYSpring.position - 1f) * weight,
            bodySpinDegrees = bodySpinSpring.position,
            eyeOffsetX = eyeXSpring.position * weight,
            eyeOffsetY = eyeYSpring.position * weight,
            leftEyeHeight = lerpScalar(
                AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT,
                leftEyeHSpring.position.coerceAtLeast(MIN_EYE_HEIGHT),
                weight,
            ),
            rightEyeHeight = lerpScalar(
                AiAvatarThinkingPose.DEFAULT_EYE_HEIGHT,
                rightEyeHSpring.position.coerceAtLeast(MIN_EYE_HEIGHT),
                weight,
            ),
            blendWeight = weight,
        )
        currentPose = pose
        return pose
    }

    private fun evaluateTheaterTargets(elapsedSec: Float): TheaterFrameTarget {
        val actIndex = (elapsedSec / ACT_DURATION_SEC).toInt().coerceAtLeast(0)
        val dir = if ((actIndex + sessionParity) % 2 == 0) 1f else -1f
        val p = elapsedSec - actIndex * ACT_DURATION_SEC

        if (p >= TURN_TRIGGER_SEC && lastTurnedActIndex != actIndex) {
            lastTurnedActIndex = actIndex
            completedQuarterTurns += 1
        }
        val spinTarget = completedQuarterTurns * 90f

        return when {
            // 第一幕：歪头仰望微眯推演
            p < 2.40f -> TheaterFrameTarget(
                tx = 3.5f * dir,
                ty = -5.5f,
                tilt = 6.8f * dir,
                scaleX = 0.985f,
                scaleY = 1.02f,
                bodySpinDegrees = spinTarget,
                eyeX = 15f * dir,
                eyeY = -10.5f,
                leftEyeH = if (dir > 0f) 43f else 59f,
                rightEyeH = if (dir > 0f) 59f else 43f,
                bodyStiffness = 155f,
                bodyDamping = 0.78f,
                eyeStiffness = 300f,
            )

            // 切幕轻眨
            p < 2.56f -> TheaterFrameTarget(
                tx = 1.2f * dir,
                ty = -2f,
                tilt = 2f * dir,
                scaleX = 1f,
                scaleY = 1f,
                bodySpinDegrees = spinTarget,
                eyeX = 3f * dir,
                eyeY = -5f,
                leftEyeH = BLINK_EYE_HEIGHT,
                rightEyeH = BLINK_EYE_HEIGHT,
                bodyStiffness = 180f,
                bodyDamping = 0.80f,
                eyeStiffness = 420f,
            )

            // 第二幕上半拍：左向心算比对
            p < 3.65f -> TheaterFrameTarget(
                tx = -1.5f,
                ty = 0f,
                tilt = -2.8f,
                scaleX = 1f,
                scaleY = 1f,
                bodySpinDegrees = spinTarget,
                eyeX = -16f,
                eyeY = -5f,
                leftEyeH = 47f,
                rightEyeH = 47f,
                bodyStiffness = 220f,
                bodyDamping = 0.80f,
                eyeStiffness = 320f,
            )

            // 第二幕下半拍：右向心算核验
            p < 4.75f -> TheaterFrameTarget(
                tx = 1.5f,
                ty = 0f,
                tilt = 2.8f,
                scaleX = 1f,
                scaleY = 1f,
                bodySpinDegrees = spinTarget,
                eyeX = 16f,
                eyeY = -5f,
                leftEyeH = 47f,
                rightEyeH = 47f,
                bodyStiffness = 220f,
                bodyDamping = 0.80f,
                eyeStiffness = 320f,
            )

            // 第三幕前半拍：四叶 90° 转瓣 + 闭眼微点头确认
            p < 5.30f -> TheaterFrameTarget(
                tx = 0f,
                ty = 7.5f,
                tilt = 0f,
                scaleX = 1.045f,
                scaleY = 0.955f,
                bodySpinDegrees = spinTarget,
                eyeX = 0f,
                eyeY = 5f,
                leftEyeH = BLINK_EYE_HEIGHT,
                rightEyeH = BLINK_EYE_HEIGHT,
                bodyStiffness = 195f,
                bodyDamping = 0.72f,
                eyeStiffness = 380f,
            )

            // 第三幕后半拍：点头回弹舒展
            p < 5.65f -> TheaterFrameTarget(
                tx = 0f,
                ty = -2.5f,
                tilt = 0f,
                scaleX = 0.985f,
                scaleY = 1.02f,
                bodySpinDegrees = spinTarget,
                eyeX = 0f,
                eyeY = -2f,
                leftEyeH = 58f,
                rightEyeH = 58f,
                bodyStiffness = 190f,
                bodyDamping = 0.76f,
                eyeStiffness = 320f,
            )

            // 第四幕：轻呼吸回正衔接下一幕（下一幕自动切换反方向歪头）
            else -> {
                val restProgress = ((p - 5.65f) / (ACT_DURATION_SEC - 5.65f)).coerceIn(0f, 1f)
                val breathLift = sin(restProgress * PI).toFloat() * -2.5f
                TheaterFrameTarget(
                    tx = 0f,
                    ty = breathLift,
                    tilt = 0f,
                    scaleX = 1f,
                    scaleY = 1f,
                    bodySpinDegrees = spinTarget,
                    eyeX = 0f,
                    eyeY = -2f,
                    leftEyeH = 58f,
                    rightEyeH = 58f,
                    bodyStiffness = 165f,
                    bodyDamping = 0.80f,
                    eyeStiffness = 280f,
                )
            }
        }
    }

    private data class TheaterFrameTarget(
        val tx: Float,
        val ty: Float,
        val tilt: Float,
        val scaleX: Float,
        val scaleY: Float,
        val bodySpinDegrees: Float,
        val eyeX: Float,
        val eyeY: Float,
        val leftEyeH: Float,
        val rightEyeH: Float,
        val bodyStiffness: Float,
        val bodyDamping: Float,
        val eyeStiffness: Float,
    )

    private class SecondOrderSpring(initial: Float) {
        var position: Float = initial
            private set
        var velocity: Float = 0f
            private set

        fun snapTo(value: Float) {
            position = value
            velocity = 0f
        }

        fun step(target: Float, stiffness: Float, dampingRatio: Float, dt: Float) {
            val c = 2f * dampingRatio * sqrt(stiffness)
            val accel = -stiffness * (position - target) - c * velocity
            velocity += accel * dt
            position += velocity * dt
        }
    }

    internal companion object {
        const val ACT_DURATION_SEC = 7.20f
        const val TURN_TRIGGER_SEC = 4.85f
        private const val MAX_FRAME_DT_SEC = 0.05f
        private const val BLINK_EYE_HEIGHT = 21f
        private const val MIN_EYE_HEIGHT = 16f
        private const val SPIN_STIFFNESS = 150f
        private const val SPIN_DAMPING = 0.76f
        private const val BLEND_STIFFNESS = 190f
        private const val BLEND_DAMPING = 0.86f
        private const val EXIT_STIFFNESS = 200f
        private const val EXIT_DAMPING = 0.84f
    }
}

/**
 * 计算当前识别状态下进入角色「方案 F 思考动画」前的等待时长：
 * - 非运行态或存在挂起提问（`ask_user`）时返回 `null`（不播放思考动画）；
 * - 正在查看具体附件/局部裁剪框时返回 [FILE_FOCUS_THINKING_DELAY_MS]（先专注看文件 2 秒，若模型仍在推理再抬头思考）；
 * - 纯思考等待阶段（尚未聚焦任何附件）返回 [PURE_THINKING_BUFFER_MS]（留出升空/收起卡片的短呼吸缓冲后立即进入思考）。
 */
internal fun resolveAvatarThinkingDelayMs(
    isRunningWithoutQuestion: Boolean,
    focusedAttachmentItemId: Long?,
): Long? {
    if (!isRunningWithoutQuestion) return null
    return if (focusedAttachmentItemId != null) {
        FILE_FOCUS_THINKING_DELAY_MS
    } else {
        PURE_THINKING_BUFFER_MS
    }
}

internal const val PURE_THINKING_BUFFER_MS = 350L
internal const val FILE_FOCUS_THINKING_DELAY_MS = 2_000L

private fun lerpScalar(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
