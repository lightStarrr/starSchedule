package com.star.schedule.feature.importing.ai.presentation.components

import android.graphics.RuntimeShader
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.star.schedule.core.designsystem.rememberAnimationsEnabled
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * 参考 obsidian-prism 设计的全屏径向棱镜极光背景（基于 AGSL RuntimeShader）。
 *
 * 采用宽域柔和的水彩棱镜光谱、各向同性 2D 笛卡尔丝绸 FBM 与 `5.5dp` 等距正圆微点阵；
 * 通过 0.5× 半分辨率离屏渲染 + GPU 双线性放大、精简片元噪声和稳态 30fps 自适应节流
 * 大幅降低 GPU/CPU 功耗，同时在点击「继续」与转场时保持原生满帧流畅光涌。
 */
@Composable
fun PrismRadialAurora(
    active: Boolean,
    centerProvider: () -> Offset,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val darkTheme = isSystemInDarkTheme()
    val density = LocalDensity.current.density

    val targetReach = if (active) ACTIVE_REACH else IDLE_REACH
    val targetPrism = if (active) ACTIVE_PRISM else IDLE_PRISM
    val targetPresence = when {
        active && darkTheme -> 0.86f
        active -> 0.82f
        darkTheme -> 0.72f
        else -> 0.66f
    }
    val targetSpeed = if (active) ACTIVE_SPEED else IDLE_SPEED

    val reachState = animateFloatAsState(
        targetValue = targetReach,
        animationSpec = tween(durationMillis = STATE_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "prism_radial_reach",
    )
    val prismState = animateFloatAsState(
        targetValue = targetPrism,
        animationSpec = tween(durationMillis = STATE_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "prism_radial_prism",
    )
    val presenceState = animateFloatAsState(
        targetValue = targetPresence,
        animationSpec = tween(durationMillis = STATE_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "prism_radial_presence",
    )
    val speedState = animateFloatAsState(
        targetValue = targetSpeed,
        animationSpec = tween(durationMillis = STATE_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "prism_radial_speed",
    )

    val revealAnim = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible, animationsEnabled) {
        val targetReveal = if (visible) 1f else 0f
        if (!animationsEnabled) {
            revealAnim.snapTo(targetReveal)
            return@LaunchedEffect
        }
        if (visible) {
            revealAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = REVEAL_DURATION_MS, easing = REVEAL_EASING),
            )
        } else {
            revealAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = REVEAL_HIDE_MS, easing = FastOutSlowInEasing),
            )
        }
    }

    val surgeAnim = remember { Animatable(0f) }
    var previousActive by remember { mutableFloatStateOf(if (active) 1f else 0f) }
    LaunchedEffect(active, animationsEnabled) {
        val nowActive = if (active) 1f else 0f
        if (!animationsEnabled) {
            surgeAnim.snapTo(0f)
            previousActive = nowActive
            return@LaunchedEffect
        }
        if (active && previousActive < 0.5f) {
            surgeAnim.snapTo(0f)
            surgeAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = SURGE_DURATION_MS, easing = LinearEasing),
            )
            surgeAnim.snapTo(0f)
        } else if (!active) {
            surgeAnim.snapTo(0f)
        }
        previousActive = nowActive
    }

    var flowSec by remember { mutableFloatStateOf(STATIC_SNAPSHOT_TIME_SEC) }
    val currentSpeed by rememberUpdatedState(speedState.value)
    val currentTargetReach by rememberUpdatedState(targetReach)
    val currentReach by rememberUpdatedState(reachState.value)
    val currentCenterProvider by rememberUpdatedState(centerProvider)
    LaunchedEffect(animationsEnabled, active, visible) {
        if (!animationsEnabled) {
            flowSec = STATIC_SNAPSHOT_TIME_SEC
            return@LaunchedEffect
        }
        if (!visible && revealAnim.value <= 0.001f) {
            return@LaunchedEffect
        }
        var lastTickNanos = System.nanoTime()
        var lastCenter = currentCenterProvider()
        val targetReveal = if (visible) 1f else 0f
        while (true) {
            val nowCenter = currentCenterProvider()
            val revealDelta = abs(revealAnim.value - targetReveal)
            val isHighRate = surgeAnim.isRunning ||
                revealAnim.isRunning ||
                revealDelta > 0.002f ||
                abs(currentReach - currentTargetReach) > 0.002f ||
                nowCenter != lastCenter
            if (isHighRate) {
                val frameNanos = withFrameNanos { it }
                val dt = ((frameNanos - lastTickNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_DT_SEC)
                val swell = computeSurgeSwell(surgeAnim.value.coerceIn(0f, 1f))
                val revealSwell = computeRevealSwell(revealAnim.value.coerceIn(0f, 1f))
                flowSec += dt * (currentSpeed + 0.65f * swell + 0.35f * revealSwell)
                lastTickNanos = frameNanos
                lastCenter = currentCenterProvider()
            } else {
                val nowMs = SystemClock.uptimeMillis()
                val waitMs = IDLE_FRAME_INTERVAL_MS - (nowMs % IDLE_FRAME_INTERVAL_MS)
                delay(waitMs)
                val nowNanos = System.nanoTime()
                val dt = ((nowNanos - lastTickNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_DT_SEC)
                flowSec += dt * currentSpeed
                lastTickNanos = nowNanos
                lastCenter = currentCenterProvider()
            }
        }
    }

    val shader = remember {
        runCatching { RuntimeShader(PRISM_RADIAL_AGSL) }.getOrNull()
    }
    val shaderBrush = remember(shader) {
        shader?.let { ShaderBrush(it) }
    }

    if (shader != null && shaderBrush != null) {
        BoxWithConstraints(modifier = modifier) {
            val fullWidthPx = if (constraints.hasBoundedWidth) {
                constraints.maxWidth.toFloat().coerceAtLeast(1f)
            } else {
                0f
            }
            val fullHeightPx = if (constraints.hasBoundedHeight) {
                constraints.maxHeight.toFloat().coerceAtLeast(1f)
            } else {
                0f
            }
            val scaledWidthDp = maxWidth * RENDER_SCALE
            val scaledHeightDp = maxHeight * RENDER_SCALE

            Box(
                modifier = Modifier
                    .size(width = scaledWidthDp, height = scaledHeightDp)
                    .graphicsLayer {
                        // 0.5× 离屏缓冲缓存纹理，稳态节流帧无需重绘着色器，交由 GPU 免费双线性放大铺满。
                        compositingStrategy = CompositingStrategy.Offscreen
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = if (size.width > 0f && fullWidthPx > 0f) {
                            fullWidthPx / size.width
                        } else {
                            1f / RENDER_SCALE
                        }
                        scaleY = if (size.height > 0f && fullHeightPx > 0f) {
                            fullHeightPx / size.height
                        } else {
                            1f / RENDER_SCALE
                        }
                    }
                    .drawBehind {
                        if (size.width <= 1f || size.height <= 1f) return@drawBehind
                        val reveal = revealAnim.value.coerceIn(0f, 1f)
                        if (reveal <= 0.001f) return@drawBehind

                        val toBufferX = if (fullWidthPx > 0f) size.width / fullWidthPx else RENDER_SCALE
                        val toBufferY = if (fullHeightPx > 0f) size.height / fullHeightPx else RENDER_SCALE
                        val rawCenter = centerProvider()
                        val bufferCenterX = if (rawCenter == Offset.Zero) {
                            size.width * 0.5f
                        } else {
                            rawCenter.x * toBufferX
                        }
                        val bufferCenterY = if (rawCenter == Offset.Zero) {
                            size.height * 0.5f
                        } else {
                            rawCenter.y * toBufferY
                        }

                        val sp = surgeAnim.value.coerceIn(0f, 1f)
                        val swell = computeSurgeSwell(sp)
                        val revealSwell = computeRevealSwell(reveal)
                        val baseReach = reachState.value + 0.18f * swell
                        val reachCurve = smoothstep(0f, 1f, reveal)
                        val effectiveReach = (
                            REVEAL_MIN_REACH + (baseReach - REVEAL_MIN_REACH) * reachCurve + 0.045f * revealSwell
                            ).coerceAtLeast(0.05f)
                        val effectivePrism = (
                            (prismState.value + 0.18f * swell) * smoothstep(0.10f, 0.92f, reveal) +
                                0.12f * revealSwell
                            ).coerceIn(0f, 1f)
                        val presenceRamp = smoothstep(0f, 0.95f, reveal)
                        val presence = (
                            (presenceState.value + 0.18f * swell) * presenceRamp + 0.10f * revealSwell
                            ).coerceIn(0f, 1f)
                        val effectivePresence = (
                            presence.pow(0.72f) * smoothstep(0f, 0.35f, reveal)
                            ).coerceIn(0f, 1f)
                        val effectiveSpeed = currentSpeed + 0.65f * swell + 0.35f * revealSwell

                        val t = if (animationsEnabled) {
                            TIME_BASE_OFFSET_SEC + flowSec
                        } else {
                            TIME_BASE_OFFSET_SEC + STATIC_SNAPSHOT_TIME_SEC
                        }
                        val breath = if (animationsEnabled) {
                            0.52f + 0.22f * sin(flowSec * 1.15f) + 0.06f * sin(flowSec * 2.05f + 0.9f)
                        } else {
                            0.64f
                        }

                        shader.setFloatUniform("uRes", size.width, size.height)
                        shader.setFloatUniform("uCenter", bufferCenterX, bufferCenterY)
                        shader.setFloatUniform("uDpr", (density * toBufferX).coerceIn(0.4f, 3.5f))
                        shader.setFloatUniform("uTime", t)
                        shader.setFloatUniform("uDark", if (darkTheme) 1f else 0f)
                        shader.setFloatUniform("uReach", effectiveReach)
                        shader.setFloatUniform("uIntensity", breath.coerceIn(0f, 1f))
                        shader.setFloatUniform("uPresence", presence)
                        shader.setFloatUniform("uEffectivePresence", effectivePresence)
                        shader.setFloatUniform("uPrism", effectivePrism)
                        shader.setFloatUniform("uSurge", sp)
                        shader.setFloatUniform("uStretch", 1f + 0.12f * (effectiveSpeed - 1f))
                        drawRect(brush = shaderBrush)
                    },
            )
        }
    } else {
        // RuntimeShader 不可用时的纯正极光渐变降级。
        val fallbackColors = if (darkTheme) {
            listOf(
                Color(0xFF3186FF).copy(alpha = 0.24f),
                Color(0xFF9B72CB).copy(alpha = 0.14f),
                Color.Transparent,
            )
        } else {
            listOf(
                Color(0xFF3B82F6).copy(alpha = 0.16f),
                Color(0xFF8B5CF6).copy(alpha = 0.10f),
                Color.Transparent,
            )
        }
        Box(
            modifier = modifier
                .graphicsLayer { alpha = revealAnim.value.coerceIn(0f, 1f) }
                .background(
                    brush = Brush.radialGradient(colors = fallbackColors),
                ),
        )
    }
}

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun computeSurgeSwell(sp: Float): Float {
    if (sp <= 0.0001f || sp >= 0.9999f) return 0f
    val rise = smoothstep(0f, 0.24f, sp)
    val decay = 1f - smoothstep(0.28f, 1f, sp)
    return rise * decay * decay
}

private fun computeRevealSwell(reveal: Float): Float {
    if (reveal <= 0.0001f || reveal >= 0.9999f) return 0f
    return smoothstep(0f, 0.45f, reveal) * (1f - smoothstep(0.45f, 1f, reveal))
}

private val REVEAL_EASING = CubicBezierEasing(0.22f, 0f, 0.20f, 1f)
private const val RENDER_SCALE = 0.5f
private const val IDLE_FRAME_INTERVAL_MS = 33L
private const val STATE_TRANSITION_MS = 820
private const val REVEAL_DURATION_MS = 2_100
private const val REVEAL_HIDE_MS = 320
private const val REVEAL_MIN_REACH = 0.08f
private const val SURGE_DURATION_MS = 1_450
private const val IDLE_REACH = 0.38f
private const val ACTIVE_REACH = 0.54f
private const val IDLE_PRISM = 0.54f
private const val ACTIVE_PRISM = 0.88f
private const val IDLE_SPEED = 0.80f
private const val ACTIVE_SPEED = 1.30f
private const val TIME_BASE_OFFSET_SEC = 12f
private const val STATIC_SNAPSHOT_TIME_SEC = 2.4f
private const val MAX_FRAME_DT_SEC = 0.08f

internal val PRISM_RADIAL_AGSL = """
uniform float2 uRes;
uniform float2 uCenter;
uniform float uDpr;
uniform float uTime;
uniform float uDark;
uniform float uReach;
uniform float uIntensity;
uniform float uPresence;
uniform float uEffectivePresence;
uniform float uPrism;
uniform float uSurge;
uniform float uStretch;

// 避免对负数直接调用 fract()/x-floor(x)（部分移动 GPU 会按 abs(x)-floor(abs(x)) 处理），统一映射到正域后再取小数。
float posFract(float x) {
    float s = max(x - 16.0 * floor(x * 0.0625), 0.0);
    return s - floor(s);
}

float2 posFract2(float2 x) {
    float2 s = max(x - 16.0 * floor(x * 0.0625), float2(0.0));
    return s - floor(s);
}

float2 wrapPos256(float2 p) {
    return max(p - 256.0 * floor(p * 0.00390625), float2(0.0));
}

float hash21(float2 p) {
    p = wrapPos256(p);
    p = p * float2(123.34, 456.21);
    p = p - floor(p);
    p += dot(p, p + 45.32);
    float prod = p.x * p.y;
    return prod - floor(prod);
}

float ign(float2 p) {
    return posFract(52.9829189 * posFract(dot(p, float2(0.06711056, 0.00583715))));
}

float valueNoise(float2 p) {
    float2 pPos = wrapPos256(p);
    float2 i = floor(pPos);
    float2 f = pPos - i;
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
        mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm2(float2 p) {
    return 0.65 * valueNoise(p) + 0.35 * valueNoise(p * 2.03 + 17.1);
}

float halftoneIsotropic(float2 dpPx, float dpr, float t, float dotMsk) {
    float cell = 5.5;
    float2 g = dpPx + float2(t * 1.4, -t * 1.8);
    float2 cellUv = posFract2(g / cell) - 0.5;
    float dist = length(cellUv);
    float aa = clamp(1.15 / (cell * dpr), 0.04, 0.18);
    float dotR = 0.065 + 0.145 * dotMsk;
    return (1.0 - smoothstep(dotR - aa, dotR + aa * 0.35, dist)) * dotMsk;
}

float sf(float t) {
    return smoothstep(0.0, 1.0, posFract(t));
}

float3 lmix(float3 a, float3 b, float f) {
    return sqrt(max(mix(a * a, b * b, clamp(f, 0.0, 1.0)), float3(0.0)));
}

float3 blueLoop(float x) {
    float t = posFract(x) * 4.0;
    float f = sf(t);
    float3 deepBlue = float3(0.059, 0.090, 0.227);
    float3 zenithBlue = float3(0.192, 0.525, 1.000);
    float3 skyBlue = float3(0.361, 0.776, 0.988);
    float3 hazeBlue = float3(0.733, 0.886, 1.000);
    float3 mid = lmix(deepBlue, zenithBlue, 0.84);
    float3 crest = lmix(skyBlue, hazeBlue, 0.35);
    if (t < 1.0) return lmix(zenithBlue, mid, f);
    if (t < 2.0) return lmix(mid, skyBlue, f);
    if (t < 3.0) return lmix(skyBlue, crest, f);
    return lmix(crest, zenithBlue, f);
}

float3 prismLoop(float x) {
    float t = posFract(x) * 7.0;
    float f = sf(t);
    float3 cobalt = float3(0.259, 0.522, 0.957);
    float3 iris = float3(0.608, 0.447, 0.796);
    float3 sky = float3(0.361, 0.776, 0.988);
    float3 coral = float3(0.94, 0.40, 0.48);
    float3 amber = float3(0.95, 0.64, 0.32);
    if (t < 1.0) return lmix(cobalt, iris, f);
    if (t < 2.0) return lmix(iris, coral, f);
    if (t < 3.0) return lmix(coral, amber, f);
    if (t < 4.0) return lmix(amber, coral, f);
    if (t < 5.0) return lmix(coral, iris, f);
    if (t < 6.0) return lmix(iris, sky, f);
    return lmix(sky, cobalt, f);
}

float3 daylightInkLoop(float x) {
    float t = posFract(x) * 5.0;
    float f = sf(t);
    float3 dayCobalt = float3(0.16, 0.45, 0.96);
    float3 dayIris = float3(0.54, 0.34, 0.96);
    float3 dayCoral = float3(0.95, 0.40, 0.52);
    float3 dayAmber = float3(0.96, 0.66, 0.28);
    float3 dayCerulean = float3(0.05, 0.62, 0.92);
    if (t < 1.0) return mix(dayCobalt, dayIris, f);
    if (t < 2.0) return mix(dayIris, dayCoral, f);
    if (t < 3.0) return mix(dayCoral, dayAmber, f);
    if (t < 4.0) return mix(dayAmber, dayCerulean, f);
    return mix(dayCerulean, dayCobalt, f);
}

half4 main(float2 fragCoord) {
    float dpr = max(uDpr, 0.4);
    float2 resPx = max(uRes, float2(1.0));
    float2 res = resPx / dpr;
    float2 dpPx = (fragCoord - uCenter) / dpr;
    float rPx = length(dpPx);
    float baseRadius = max(min(res.x, res.y) * max(uReach, 0.05), 1.0);
    float r = rPx / baseRadius;

    // 外羽化边界外直接早退，在任意噪声与三角计算之前剪除无效像素。
    if (r >= 1.66) {
        return half4(0.0);
    }

    float t = uTime;
    float sp = clamp(uSurge, 0.0, 1.0);
    float surgeRise = smoothstep(0.0, 0.24, sp);
    float surgeDecay = 1.0 - smoothstep(0.28, 1.0, sp);
    float surgeEnv = sp > 0.0001 ? surgeRise * surgeDecay * surgeDecay : 0.0;

    // 精简 4 次 valueNoise 的各向同性 2D 笛卡尔丝绸云雾场。
    float2 p = dpPx / 185.0;
    float2 warp = float2(
        valueNoise(p * 1.55 + float2(t * 0.16, -t * 0.11)),
        valueNoise(p * 1.55 + float2(4.2 - t * 0.12, 1.7 + t * 0.15))
    ) - 0.5;
    float2 q = p + 0.24 * warp;
    float silk = fbm2(q * 1.85 + float2(t * 0.14, -t * 0.10));

    float outerFeather = 1.0 - smoothstep(1.06, 1.66, r);
    float rEff = max(
        r - 0.12 + uStretch * 0.20 * (silk - 0.5) + 0.05 * sin(dot(p, float2(2.4, -1.9)) - t * 0.55),
        0.0
    );
    float curtain = 0.62 +
        0.26 * sin(dot(q, float2(3.1, 1.8)) - t * 0.72) +
        0.12 * sin(dot(q, float2(-2.2, 3.6)) + t * 0.48);
    float glow = exp(-rEff * rEff * 2.45) * curtain;
    float field = (1.0 - exp(-1.75 * glow * (0.68 + 0.64 * silk))) * 1.1304178;

    // 拉宽色彩相位尺度，仅呈现 2-3 个宽阔柔缓的大色块过渡。
    float2 colorPos = dpPx / 480.0;
    float basePhase = dot(colorPos, float2(0.58, 0.36)) + t * 0.07 + 0.12 * silk;
    float pPhase = dot(colorPos, float2(-0.52, 0.44)) - t * 0.08 + 0.14 * silk;
    float3 base = blueLoop(basePhase);

    float effPrism = clamp(uPrism, 0.0, 1.0);
    float3 dotPrismTint = float3(0.0);
    float dotPrismMix = 0.0;
    float dotBoost = 0.0;
    float surgeArc = 0.0;
    float surgePhase = pPhase;

    if (effPrism > 0.0001) {
        float3 pCol = prismLoop(pPhase);
        float wing = smoothstep(0.06, 0.36, field) * (1.0 - 0.18 * smoothstep(0.76, 0.99, field));
        float caustics = 0.65 + 0.35 * smoothstep(0.30, 0.72, silk) + 0.14 * surgeEnv;
        base = mix(base, pCol, clamp(effPrism * 1.25, 0.0, 1.0)) * (0.88 + 0.24 * wing * caustics);
        dotPrismTint = pCol;
        dotPrismMix = clamp(effPrism * 1.25 * (0.45 + 0.55 * caustics), 0.0, 0.82);
    }

    if (surgeEnv > 0.0001) {
        float frontR = 1.78 * (1.0 - pow(max(1.0 - sp, 0.0001), 1.30));
        float spread = 1.0 + 1.15 * sp;
        float dr = (r - (frontR + 0.14 * (silk - 0.5))) / spread;
        float arc = (dr >= 0.0 ? exp(-dr * dr * 15.0) : exp(-dr * dr * 3.2)) * surgeEnv;
        surgeArc = arc;
        surgePhase = pPhase + dr * 0.18 - sp * 0.12;
        float3 surgeLead = uDark > 0.5 ? float3(0.361, 0.776, 0.988) : float3(0.24, 0.64, 0.99);
        float3 surgeTrail = uDark > 0.5 ? prismLoop(surgePhase) : daylightInkLoop(surgePhase);
        float3 surgeCol = mix(surgeLead, surgeTrail, 0.60);
        field = clamp(field + arc * 0.58, 0.0, 1.0);
        base = mix(base, surgeCol, clamp(arc * 0.78, 0.0, 0.85));
        dotBoost = arc * 0.58 * (1.0 - 0.45 * sp);
        dotPrismTint = mix(dotPrismTint, surgeCol, clamp(arc * 0.85, 0.0, 1.0));
        dotPrismMix = max(dotPrismMix, clamp(arc * 0.82, 0.0, 0.85));
    }

    float hot = 0.75 * smoothstep(0.62, 1.0, field);
    field *= outerFeather;
    dotBoost *= outerFeather;
    if (field < 0.001 && dotBoost < 0.001) {
        return half4(0.0);
    }

    float band = smoothstep(0.22, 0.50, field) * (1.0 - smoothstep(0.72, 0.98, field));
    float dotMsk = clamp(band * (0.72 + 0.16 * surgeEnv) * smoothstep(0.28, 0.68, silk) + dotBoost, 0.0, 1.0);
    float dA = dotMsk > 0.001 ? halftoneIsotropic(dpPx, dpr, t, dotMsk) : 0.0;

    float3 c;
    float3 dc;
    float a;
    float da;
    if (uDark > 0.5) {
        float3 fill = base * (1.0 + 0.28 * hot) * mix(0.92, 1.24, uIntensity);
        c = fill;
        dc = min(fill * 1.6, 1.0);
        if (dotPrismMix > 0.0001) {
            dc = mix(dc, min(dotPrismTint * 1.22 + 0.08, 1.0), dotPrismMix);
        }
        float breathMod = mix(0.74, 1.20, clamp(uIntensity, 0.0, 1.0));
        a = clamp(field * 0.54 * breathMod * uPresence, 0.0, 0.80);
        da = clamp(dA * sqrt(a) * 0.74, 0.0, 0.78);
    } else {
        float washPh = dot(colorPos, float2(1.2, 0.8)) + t * 0.28 + 0.40 * silk;
        float3 prismInk = daylightInkLoop(pPhase);
        float3 dayCobalt = float3(0.16, 0.45, 0.96);
        float3 dayCerulean = float3(0.05, 0.62, 0.92);
        float3 washBase = mix(dayCobalt, dayCerulean, 0.5 + 0.5 * sin(washPh));
        float causticsL = 0.52 + 0.48 * smoothstep(0.28, 0.72, silk);
        float dichroicW = clamp((0.48 + 0.46 * effPrism) * (0.58 + 0.42 * causticsL), 0.0, 0.94);
        float3 inkRgb = mix(washBase, prismInk, dichroicW);
        if (surgeArc > 0.0001) {
            float3 surgeInk = mix(washBase, daylightInkLoop(surgePhase), 0.72);
            inkRgb = mix(inkRgb, surgeInk, clamp(surgeArc * 0.82, 0.0, 0.88));
        }
        inkRgb = mix(inkRgb, clamp(inkRgb * 1.12 + 0.05, 0.0, 1.0), hot * 0.28);
        c = clamp(inkRgb, 0.0, 1.0);
        dc = clamp(mix(washBase, prismInk, clamp(0.34 + dotPrismMix * 0.62, 0.0, 0.92)), 0.0, 1.0);
        float washGain = mix(0.88, 1.24, clamp(uIntensity, 0.0, 1.0));
        a = clamp(field * 0.54 * washGain * uEffectivePresence, 0.0, 0.72);
        da = clamp(dA * (0.44 + 0.38 * sqrt(a)) * uEffectivePresence, 0.0, 0.64);
    }

    float outAlpha = clamp(a + da * (1.0 - a), 0.0, 1.0);
    float3 premulRgb = clamp(c, 0.0, 1.0) * a * (1.0 - da) + clamp(dc, 0.0, 1.0) * da;
    if (outAlpha > 0.0006) {
        float d = (ign(fragCoord + posFract(t * 1.7) * float2(37.0, 19.0)) - 0.5) * (1.4 / 255.0);
        float dF = smoothstep(0.0006, 0.008, outAlpha);
        outAlpha = clamp(outAlpha + d * dF, 0.0, 1.0);
        premulRgb = clamp(premulRgb + float3(d * dF), float3(0.0), float3(outAlpha));
    }
    return half4(half3(premulRgb), half(outAlpha));
}
""".trimIndent()
