package com.star.schedule.feature.wallpaper.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Liquid Glass `Sweep`（底层物理场源自 Jakub Antalik 的 Distortion Waves，MIT License）
 * 纯 Kotlin 时间轴、波前几何场、边缘呼吸光斑与星尘微粒轨迹计算。
 *
 * 所有长度单位均为虚拟视口点（pt），时间单位为秒（s）；每帧计算支持复用输出实例以实现零 GC 分配。
 */
enum class SweepWaveType {
    VERTICAL,
    HORIZONTAL,
    CENTER,
}

data class SweepSourceRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

data class SweepWaveStyle(
    val type: SweepWaveType,
    val anticipation: Float,
    val travel: Float,
    val launchGap: Float,
    val linger: Float,
    val rimFade: Float,
    val returnSpeed: Float,
    val pull: Float,
    val inhale: Float,
    val gatherGlow: Float,
    val gatherDots: Float,
    val amplitude: Float,
    val lensWidth: Float,
    val aberration: Float,
    val swell: Float,
    val blur: Float,
    val blurAhead: Float,
    val blurBehind: Float,
    val lead: Float,
    val tail: Float,
    val strength: Float,
    val rimWidth: Float,
    val rimUnevenness: Float,
    val rimStrength: Float,
    val rimSoftness: Float,
    val cornerRadius: Float,
    val rimPulse: Float,
    val hairlineWidth: Float,
    val hairlineOpacity: Float,
    val hairlineWhite: Float,
    val hairlineLinger: Float,
    val hairlineFade: Float,
    val orientation: Float,
    val particleCount: Int,
    val particleSize: Float,
    val particleReach: Float,
    val particleFlight: Float,
    val particleGap: Float,
    val particleLife: Float,
    val particleSpread: Float,
    val palette: SweepWavePalette,
)

class SweepWaveFront {
    var ox: Float = 0f
    var oy: Float = 0f
    var tilt: Float = 0f
    var spine: Float = 0f
    var radius: Float = 0f
    var moved: Float = 0f
    var squash: Float = 1f
    var time: Float = 0f
    var energy: Float = 0f
    var swell: Float = 0f
    var width: Float = 0f
    var height: Float = 0f
    var gravity: Float = 0f
    var glow: Float = 0f
    var clearRadius: Float = 0f
    var hairClearRadius: Float = 0f
    var rim: Float = 0f
    var sparkle: Float = 0f
    var flying: Float = 0f
    var launched: Boolean = false
    var hasCleared: Boolean = false
    var ring: Boolean = false
    var sideways: Boolean = false
    var hold: Float = 0f
}

data class SweepParticle(
    val index: Int,
    val column: Float,
    val heading: Float,
    val pace: Float,
    val drift: Float,
    val sway: Float,
    val swayRate: Float,
    val twinkleRate: Float,
    val phase: Float,
    val life: Float,
    val size: Float,
    val brightness: Float,
    val hop: Float,
    val hopOffset: Float,
)

class SweepParticleSpot {
    var x: Float = 0f
    var y: Float = 0f
    var alpha: Float = 0f
}

object SweepWaveTimeline {
    const val COVER_ZONE = 60f
    const val NEAR_BLUR_PT = 7f
    const val RIM_LUMP_COUNT = 7
    const val REFERENCE_PHONE_AREA_DP2 = 393f * 852f

    private const val ARC_SQUASH = 1.4f
    private const val RELEASE_SEC = 0.22f
    private const val GATHERED_GLOW = 0.5f
    private const val OVERSHOOT = 100f
    private const val SETTLE_START = 0.2f
    private const val SETTLE_END = 0.55f
    private const val PARTICLE_FAN = 0.22f
    private const val PARTICLE_BOW = 0.3f

    private const val LIGHT_COLOUR_FACTOR = 0.6f
    private const val LIGHT_BLUR_FACTOR = 0.35f
    private const val LIGHT_TRAIL_FACTOR = 0.5f

    private val frontTravelEasing = cubicBezier(0.22f, 1f, 0.36f, 1f)
    private val rimClearEasing = cubicBezier(0.42f, 0f, 0.58f, 1f)

    /**
     * 按容器 dp 面积相对基准手机屏幕（393×852）的平方根计算虚拟视口比例，
     * 使全屏主页与缩略预览卡上的波峰宽度、曲率及边框流光始终保持同等精致比例。
     */
    fun resolveViewportScale(widthDp: Float, heightDp: Float): Float {
        val area = max(widthDp, 1f) * max(heightDp, 1f)
        return sqrt(area / REFERENCE_PHONE_AREA_DP2).coerceIn(0.42f, 2.2f)
    }

    fun defaultStyle(
        type: SweepWaveType,
        palette: SweepWavePalette,
        cornerRadiusPt: Float = 0f,
        viewportScale: Float = 1f,
        anticipationOverride: Float? = null,
    ): SweepWaveStyle {
        val rootScale = sqrt(viewportScale.coerceAtLeast(0.25f))
        val base = SweepWaveStyle(
            type = type,
            anticipation = anticipationOverride ?: 0.5f,
            travel = 2.28f,
            launchGap = 0f,
            linger = -0.35f,
            rimFade = 3.03f,
            returnSpeed = 1.45f,
            pull = 24f,
            inhale = 56f,
            gatherGlow = 0.33f,
            gatherDots = 1f,
            amplitude = 34f,
            lensWidth = 150f,
            aberration = 0.78f,
            swell = 22f,
            blur = 18f,
            blurAhead = 90f,
            blurBehind = 240f,
            lead = 130f,
            tail = 300f,
            strength = 0.92f,
            rimWidth = 14f,
            rimUnevenness = 1f,
            rimStrength = 0.82f,
            rimSoftness = 343f,
            cornerRadius = cornerRadiusPt.coerceAtLeast(0f),
            rimPulse = 0.6f,
            hairlineWidth = 1.5f / rootScale,
            hairlineOpacity = 0.9f,
            hairlineWhite = 0.95f,
            hairlineLinger = 0.47f,
            hairlineFade = 3f,
            orientation = 0.5f,
            particleCount = 64,
            particleSize = 1.8f / rootScale,
            particleReach = 150f,
            particleFlight = 30f,
            particleGap = 24f,
            particleLife = 2.19f,
            particleSpread = 1f,
            palette = palette,
        )
        if (type != SweepWaveType.CENTER) return base
        return base.copy(
            anticipation = anticipationOverride ?: 0.25f,
            travel = 3.43f,
            rimFade = 2.51f,
            hairlineLinger = 0.96f,
            strength = 0.6f,
            rimStrength = 0.6f,
            aberration = 0f,
            gatherGlow = 0f,
            gatherDots = 0f,
            particleCount = 89,
            particleLife = 3.93f,
            particleSpread = 0.64f,
            pull = 14.4f,
            inhale = 33.6f,
            amplitude = 20.4f,
            lensWidth = 90f,
            swell = 13.2f,
            blur = 10.8f,
            blurAhead = 54f,
            blurBehind = 144f,
            lead = 78f,
            tail = 180f,
            rimSoftness = 205.8f,
            particleReach = 90f,
            particleFlight = 18f,
            particleGap = 11f,
        )
    }

    /** 浅色表面适配：降低 40% 色彩浓度、缩短模糊尾迹并在单色调下关闭高光边线。 */
    fun applyLightSurfaceStyle(style: SweepWaveStyle): SweepWaveStyle = style.copy(
        strength = style.strength * LIGHT_COLOUR_FACTOR,
        rimStrength = style.rimStrength * LIGHT_COLOUR_FACTOR,
        hairlineOpacity = if (style.palette.isMonochrome) {
            0f
        } else {
            style.hairlineOpacity * LIGHT_COLOUR_FACTOR
        },
        gatherGlow = style.gatherGlow * LIGHT_COLOUR_FACTOR,
        blur = style.blur * LIGHT_BLUR_FACTOR,
        blurBehind = style.blurBehind * LIGHT_TRAIL_FACTOR,
    )

    /** 完整动画总时长（秒）：涵盖蓄力、波前推进、边框余晖退去与最后一颗微粒消散。 */
    fun totalDurationSeconds(style: SweepWaveStyle): Float {
        val afterLaunch = maxOf(
            style.travel * 0.6f,
            style.linger + style.rimFade,
            style.linger + style.hairlineLinger + style.hairlineFade,
            style.particleLife,
        )
        return style.anticipation + afterLaunch
    }

    /** 按出发方向构造虚拟视口坐标系下的发射源矩形。 */
    fun sourceRectFor(
        direction: SweepDirection,
        virtualWidth: Float,
        virtualHeight: Float,
    ): SweepSourceRect = when (direction) {
        SweepDirection.CENTER -> {
            val size = 58f
            SweepSourceRect(
                x = (virtualWidth - size) * 0.5f,
                y = (virtualHeight - size) * 0.5f,
                width = size,
                height = size,
            )
        }
        SweepDirection.LEFT,
        SweepDirection.RIGHT,
        -> {
            val longSide = (virtualHeight - 48f).coerceAtLeast(16f)
            SweepSourceRect(
                x = -20f,
                y = (virtualHeight - longSide) * 0.5f,
                width = 40f,
                height = longSide,
            )
        }
        SweepDirection.TOP,
        SweepDirection.BOTTOM,
        -> {
            val longSide = (virtualWidth - 48f).coerceAtLeast(16f)
            SweepSourceRect(
                x = (virtualWidth - longSide) * 0.5f,
                y = virtualHeight - 20f,
                width = longSide,
                height = 40f,
            )
        }
    }

    fun evaluateFront(
        progress: Float,
        source: SweepSourceRect,
        width: Float,
        height: Float,
        style: SweepWaveStyle,
        out: SweepWaveFront = SweepWaveFront(),
    ): SweepWaveFront {
        val duration = totalDurationSeconds(style)
        val t = progress.coerceIn(0f, 1f) * duration
        val sinceLaunch = t - style.anticipation
        val gathered = smoothstep(0f, max(style.anticipation, 0.001f), t)
        val x = (sinceLaunch / max(style.travel, 0.001f)).coerceIn(0f, 1f)
        val moved = frontTravelEasing(x)

        val ring = style.type == SweepWaveType.CENTER
        val sideways = style.type == SweepWaveType.HORIZONTAL
        val fullSquash = if (ring) 1f else ARC_SQUASH
        val midX = source.x + source.width * 0.5f
        val midY = source.y + source.height * 0.5f
        val startRadius = min(source.width, source.height) * 0.5f
        val length = if (sideways) source.height else source.width
        val startSpine = if (ring) 0f else max(0f, length * 0.5f - startRadius)
        val turned = if (sideways) (PI * 0.5).toFloat() else 0f
        val opening = smoothstep(0f, 0.45f, moved)

        val cs = cos(turned)
        val sn = sin(turned)
        var reach = 0f
        for (i in 0 until 4) {
            val cornerX = if ((i and 1) != 0) width else 0f
            val cornerY = if ((i and 2) != 0) height else 0f
            val dx = cornerX - midX
            val dy = cornerY - midY
            val d = hypot((cs * dx + sn * dy) * fullSquash, -sn * dx + cs * dy)
            if (d > reach) reach = d
        }
        val crossed = reach + (style.swell + COVER_ZONE) * fullSquash
        val settling = 1f - smoothstep(SETTLE_START, SETTLE_END, x)
        val launchRadius = startRadius + max(style.launchGap, 0f)
        val radius = if (sinceLaunch < 0f) {
            launchRadius + style.inhale * (1f - gathered)
        } else {
            launchRadius + (crossed + OVERSHOOT - launchRadius) * moved
        }
        val gatheredGlow = min(GATHERED_GLOW * max(style.gatherGlow, 0f), 1f)
        val clearStart = startRadius - style.rimSoftness
        val clearEnd = reach + (style.rimSoftness + style.swell) * fullSquash

        out.ox = midX
        out.oy = midY
        out.tilt = turned
        out.spine = startSpine * (1f - opening)
        out.radius = radius
        out.moved = moved
        out.squash = 1f + (fullSquash - 1f) * smoothstep(0f, 0.5f, moved)
        out.time = t
        out.energy = smoothstep(0f, 0.05f, x) * settling
        out.swell = style.swell * smoothstep(0f, 0.3f, moved)
        out.width = width
        out.height = height
        out.gravity = style.pull * gathered * (1f - smoothstep(0f, RELEASE_SEC, sinceLaunch))
        out.glow = if (sinceLaunch < 0f) {
            gatheredGlow * gathered
        } else {
            (gatheredGlow + (1f - gatheredGlow) * smoothstep(0f, 0.07f, x)) * settling
        }
        out.clearRadius = clearStart + (clearEnd - clearStart) * rimClearEasing(
            (sinceLaunch - style.linger) / max(style.rimFade, 0.01f),
        )
        out.hairClearRadius = clearStart + (clearEnd - clearStart) * rimClearEasing(
            (sinceLaunch - style.linger - style.hairlineLinger) / max(style.hairlineFade, 0.01f),
        )
        out.rim = style.rimStrength * smoothstep(0f, 0.1f, x) * (1f - smoothstep(0.9f, 1f, t / duration))
        out.sparkle = smoothstep(0f, max(style.anticipation, 0.001f) * 0.35f, t)
        out.flying = max(sinceLaunch, 0f)
        out.launched = sinceLaunch > 0f
        out.hasCleared = radius > crossed
        out.ring = ring
        out.sideways = sideways
        out.hold = if (ring) startRadius else 0f
        return out
    }

    /** 计算 7 个沿圆角周长缓慢游走与呼吸的边缘流光厚度波包（[out] 长度须 >= 21）。 */
    fun evaluateRimLumps(
        timeSec: Float,
        width: Float,
        height: Float,
        cornerRadius: Float,
        pulse: Float,
        out: FloatArray = FloatArray(RIM_LUMP_COUNT * 3),
    ): FloatArray {
        val clampedCorner = min(cornerRadius, min(width, height) * 0.5f).coerceAtLeast(0f)
        val ex = max(width * 0.5f - clampedCorner, 0f)
        val ey = max(height * 0.5f - clampedCorner, 0f)
        val perimeter = 4f * (ex + ey + 0.5f * PI.toFloat() * clampedCorner)
        for (i in 0 until RIM_LUMP_COUNT) {
            val a = fractHash(i, 12.9898, 1.3)
            val b = fractHash(i, 78.233, 4.1)
            val c = fractHash(i, 39.425, 2.7)
            val centre = (perimeter * (i + 0.35f * a)) / RIM_LUMP_COUNT +
                timeSec * (-22f + 44f * b) * (1f + 2f * pulse)
            val length = max((perimeter / RIM_LUMP_COUNT) * (0.2f + 0.25f * c), 1f)
            val breath = (0.25f + 0.3f * pulse) *
                sin(timeSec * (1.1f + 1.2f * a) * (1f + pulse) + i * 2.4f)
            out[i * 3] = centre
            out[i * 3 + 1] = length
            out[i * 3 + 2] = (0.2f + 2.6f * b) * (1f + breath)
        }
        return out
    }

    fun createParticles(style: SweepWaveStyle): List<SweepParticle> {
        val count = style.particleCount.coerceAtLeast(0)
        return List(count) { k ->
            val i = k + 1
            fun scatter(step: Double): Float {
                val raw = (i * step) % 1.0
                return (if (raw < 0.0) raw + 1.0 else raw).toFloat()
            }
            val small = scatter(0.5497004779)
            SweepParticle(
                index = i,
                column = (scatter(0.7548776662) * 2f - 1f) * 0.92f,
                heading = scatter(0.7548776662) * 2f * PI.toFloat(),
                pace = 0.35f + 0.72f * sqrt(scatter(0.8191725134)),
                drift = 15f + 50f * scatter(0.6710436067),
                sway = 3f + 11f * scatter(0.4142135624),
                swayRate = 2.5f + 3.5f * scatter(0.7320508076),
                twinkleRate = 8f + 12f * scatter(0.2360679775),
                phase = scatter(0.6180339887) * 2f * PI.toFloat(),
                life = style.particleLife * (0.4f + 0.6f * scatter(0.6457513111)),
                size = style.particleSize * (0.55f + 0.45f * small * small),
                brightness = 0.3f + 0.7f * scatter(0.6055512755),
                hop = 0.16f + 0.14f * scatter(0.1231056256),
                hopOffset = scatter(0.472135955),
            )
        }
    }

    fun evaluateParticle(
        particle: SweepParticle,
        front: SweepWaveFront,
        source: SweepSourceRect,
        style: SweepWaveStyle,
        out: SweepParticleSpot = SweepParticleSpot(),
    ): SweepParticleSpot {
        val twinkle = 0.5f + 0.5f * sin(front.time * particle.twinkleRate + particle.phase)
        val glint = particle.brightness * (0.7f + 0.3f * twinkle)
        val spread = style.particleSpread.coerceIn(0f, 1f)
        val midX = source.x + source.width * 0.5f
        val midY = source.y + source.height * 0.5f

        if (!front.launched) {
            val hops = front.time / particle.hop + particle.hopOffset
            val count = floor(hops).roundToInt()
            val along = hops - floor(hops)
            val hopping = smoothstep(0f, 0.25f, along) * (1f - smoothstep(0.55f, 1f, along))
            val ending = 1f - smoothstep(style.anticipation * 0.75f, style.anticipation, front.time)
            val alpha = front.sparkle * hopping * ending * glint * style.gatherDots
            if (front.ring) {
                val angle = particleHash(particle.index, count, 1) * 2f * PI.toFloat()
                val nearest = min(source.width, source.height) * 0.5f +
                    style.particleGap + style.particleFlight
                val away = nearest +
                    max(style.particleReach - nearest, 0f) * particleHash(particle.index, count, 2)
                val d = away - style.particleFlight * along * along
                out.x = midX + cos(angle) * d
                out.y = midY + sin(angle) * d
                out.alpha = alpha
                return out
            }
            val half = (if (front.sideways) source.height else source.width) * 0.5f
            val face = (if (front.sideways) source.width else source.height) * 0.5f
            val x = (particleHash(particle.index, count, 1) * 2f - 1f) * (half + 24f)
            val nearest = style.particleGap + style.particleFlight
            val away = nearest +
                max(style.particleReach - nearest, 0f) * particleHash(particle.index, count, 2)
            val corner = min(source.width, source.height) * 0.5f
            val far = face + away
            val landing = x.coerceIn(-half + corner, half - corner)
            val startX = if (front.sideways) midX + far else midX + x
            val startY = if (front.sideways) midY + x else midY - far
            val dx = (if (front.sideways) midX + face else midX + landing) - startX
            val dy = (if (front.sideways) midY + landing else midY - face) - startY
            val len = max(hypot(dx, dy), 1f)
            val travelled = style.particleFlight * along * along
            out.x = startX + (dx / len) * travelled
            out.y = startY + (dy / len) * travelled
            out.alpha = alpha
            return out
        }

        val burning = 1f - smoothstep(particle.life * 0.55f, particle.life, front.flying)
        val alpha = burning * glint
        val swaying = particle.sway *
            sin(particle.swayRate * front.flying + particle.phase) *
            min(front.flying / 0.25f, 1f)
        if (front.ring) {
            val edge = min(source.width, source.height) * 0.5f
            val d = edge +
                ((front.radius - edge) * particle.pace + particle.drift * front.flying) * spread
            val dx = cos(particle.heading)
            val dy = sin(particle.heading)
            out.x = front.ox + dx * d - dy * swaying
            out.y = front.oy + dy * d + dx * swaying
            out.alpha = alpha
            return out
        }
        val start = min(source.width, source.height) * 0.5f
        val widening = 1f + PARTICLE_FAN * front.moved * particle.pace * spread
        val xx = ((particle.column * (if (front.sideways) source.height else source.width)) * 0.5f) *
            widening + swaying
        val h = (start + (front.radius - start) * particle.pace * spread) *
            (1f - PARTICLE_BOW * particle.column * particle.column) +
            particle.drift * front.flying * spread
        val cs = cos(front.tilt)
        val sn = sin(front.tilt)
        out.x = front.ox + cs * xx + sn * h
        out.y = front.oy + sn * xx - cs * h
        out.alpha = alpha
        return out
    }

    internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    internal fun cubicBezier(x1: Float, y1: Float, x2: Float, y2: Float): (Float) -> Float {
        fun sample(s: Float, a: Float, c: Float): Float {
            val r = 1f - s
            return 3f * r * r * s * a + 3f * r * s * s * c + s * s * s
        }
        return { x ->
            when {
                x <= 0f -> 0f
                x >= 1f -> 1f
                else -> {
                    var lo = 0f
                    var hi = 1f
                    repeat(24) {
                        val mid = (lo + hi) * 0.5f
                        if (sample(mid, x1, x2) < x) lo = mid else hi = mid
                    }
                    sample((lo + hi) * 0.5f, y1, y2)
                }
            }
        }
    }

    private fun fractHash(i: Int, a: Double, b: Double): Float {
        val v = sin(i * a + b) * 43758.5453
        return (v - floor(v)).toFloat()
    }

    private fun particleHash(index: Int, count: Int, salt: Int): Float {
        val v = sin(index * 12.9898 + count * 78.233 + salt * 37.719) * 43758.5453
        return (v - floor(v)).toFloat()
    }
}
