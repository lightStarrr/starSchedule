package com.star.schedule.feature.wallpaper.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.star.schedule.feature.wallpaper.domain.OklabColor
import com.star.schedule.feature.wallpaper.domain.SweepWaveFront
import com.star.schedule.feature.wallpaper.domain.SweepWaveStyle
import com.star.schedule.feature.wallpaper.domain.SweepWaveTimeline
import com.star.schedule.feature.wallpaper.domain.WallpaperSweepPaletteGenerator
import com.star.schedule.feature.wallpaper.domain.srgbRelativeLuminance
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 单幅画面在 Sweep 折射透镜下所需的三级采样器：
 * - [sharp]：原始分辨率清晰画面；
 * - [nearBlur]：约 `7pt` 近场降采样高斯模糊画面（通过 `localMatrix` 映射回原始像素坐标系）；
 * - [farBlur]：约 `18pt` 远场降采样高斯模糊画面；
 * - [averageLuminance]：整幅画面的平均 WCAG 相对亮度，供判定深色/浅色表面光学模式。
 */
internal class SweepScreenTextures(
    val sharp: BitmapShader,
    val nearBlur: BitmapShader,
    val farBlur: BitmapShader,
    val averageLuminance: Float,
    private val ownedBitmaps: List<Bitmap>,
) {
    fun release() {
        // BitmapShader 仍可能被当前帧 RenderThread 持有，不主动调用 recycle() 触发 native abort，
        // 仅断开引用交由 GC 在下一帧结束后安全回收。
        ownedBitmaps.size
    }
}

internal fun buildSweepScreenTextures(
    snapshot: ImageBitmap,
    nearBlurPt: Float,
    farBlurPt: Float,
    pxPerPt: Float,
): SweepScreenTextures {
    val source = snapshot.asAndroidBitmap()
    val fullW = source.width.coerceAtLeast(1)
    val fullH = source.height.coerceAtLeast(1)

    val sharpShader = BitmapShader(
        source,
        Shader.TileMode.CLAMP,
        Shader.TileMode.CLAMP,
    ).apply {
        filterMode = BitmapShader.FILTER_MODE_LINEAR
    }

    val nearSigmaPx = max(nearBlurPt * pxPerPt, 1.5f)
    val farSigmaPx = max(max(farBlurPt, nearBlurPt) * pxPerPt, nearSigmaPx)

    val nearFactor = max(2, (nearSigmaPx / 2.6f).roundToInt())
    val nearW = max(2, (fullW.toFloat() / nearFactor).roundToInt())
    val nearH = max(2, (fullH.toFloat() / nearFactor).roundToInt())
    // 每幅快照仅执行 1 次 GPU 硬件降采样回读，far 级直接由 near 软件小图二次缩小，消除重复创建 HardwareRenderer 开销。
    val nearSoftware = downsampleToSoftwareBitmap(source, fullW, fullH, nearW, nearH)

    val farFactor = max(nearFactor + 1, (farSigmaPx / 2.6f).roundToInt())
    val farW = max(2, (fullW.toFloat() / farFactor).roundToInt())
    val farH = max(2, (fullH.toFloat() / farFactor).roundToInt())
    val farSoftware = Bitmap.createScaledBitmap(nearSoftware, farW, farH, true).let { scaled ->
        if (scaled === nearSoftware) scaled.copy(Bitmap.Config.ARGB_8888, true) else scaled
    }

    val (nearBitmap, nearShader, avgLuminance) = blurSoftwareBitmapToShader(
        smallSoftware = nearSoftware,
        fullW = fullW,
        fullH = fullH,
        localSigma = max(nearSigmaPx / nearFactor.toFloat(), 0.6f),
        computeLuminance = true,
    )
    val (farBitmap, farShader, _) = blurSoftwareBitmapToShader(
        smallSoftware = farSoftware,
        fullW = fullW,
        fullH = fullH,
        localSigma = max(farSigmaPx / farFactor.toFloat(), 0.6f),
        computeLuminance = false,
    )

    return SweepScreenTextures(
        sharp = sharpShader,
        nearBlur = nearShader,
        farBlur = farShader,
        averageLuminance = avgLuminance,
        ownedBitmaps = listOf(nearBitmap, farBitmap),
    )
}

private data class BlurredLevel(
    val bitmap: Bitmap,
    val shader: BitmapShader,
    val luminance: Float,
)

private fun blurSoftwareBitmapToShader(
    smallSoftware: Bitmap,
    fullW: Int,
    fullH: Int,
    localSigma: Float,
    computeLuminance: Boolean,
): BlurredLevel {
    val dw = smallSoftware.width
    val dh = smallSoftware.height
    val pixels = IntArray(dw * dh)
    smallSoftware.getPixels(pixels, 0, dw, 0, 0, dw, dh)

    val luminance = if (computeLuminance && pixels.isNotEmpty()) {
        val step = max(1, pixels.size / 256)
        var sum = 0.0
        var count = 0
        var idx = 0
        while (idx < pixels.size) {
            sum += srgbRelativeLuminance(pixels[idx]).toDouble()
            count++
            idx += step
        }
        if (count > 0) (sum / count).toFloat() else 0.5f
    } else {
        0.5f
    }

    // 三遍盒式模糊半径：w = sqrt(12 * sigma^2 / 3 + 1)，radius = (w - 1) / 2
    val boxWidth = sqrt(4f * localSigma * localSigma + 1f).roundToInt()
    val radius = max(1, (boxWidth - 1) / 2)
    val scratch = IntArray(dw * dh)
    repeat(3) {
        boxBlurHorizontal(pixels, scratch, dw, dh, radius)
        boxBlurVertical(scratch, pixels, dw, dh, radius)
    }
    smallSoftware.setPixels(pixels, 0, dw, 0, 0, dw, dh)

    val shader = BitmapShader(
        smallSoftware,
        Shader.TileMode.CLAMP,
        Shader.TileMode.CLAMP,
    ).apply {
        filterMode = BitmapShader.FILTER_MODE_LINEAR
        setLocalMatrix(
            Matrix().apply {
                setScale(fullW.toFloat() / dw.toFloat(), fullH.toFloat() / dh.toFloat())
            },
        )
    }
    return BlurredLevel(smallSoftware, shader, luminance)
}

private fun downsampleToSoftwareBitmap(
    source: Bitmap,
    fullW: Int,
    fullH: Int,
    targetW: Int,
    targetH: Int,
): Bitmap {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    if (source.config == Bitmap.Config.HARDWARE) {
        // 先由 GPU 硬件管线把全尺寸 HARDWARE 位图直接缩放到极小尺寸（如 240×530），再拷贝极小图到 CPU 做模糊，
        // 避免把数百万像素的全屏大图拷回内存。
        val viaHardware = runCatching {
            val picture = Picture()
            val canvas = picture.beginRecording(targetW, targetH)
            canvas.scale(targetW.toFloat() / fullW.toFloat(), targetH.toFloat() / fullH.toFloat())
            canvas.drawBitmap(source, 0f, 0f, paint)
            picture.endRecording()
            val smallHw = Bitmap.createBitmap(picture, targetW, targetH, Bitmap.Config.HARDWARE)
            try {
                smallHw.copy(Bitmap.Config.ARGB_8888, true)
            } finally {
                smallHw.recycle()
            }
        }.getOrNull()
        if (viaHardware != null) return viaHardware

        val softFull = source.copy(Bitmap.Config.ARGB_8888, false)
        return try {
            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.scale(targetW.toFloat() / fullW.toFloat(), targetH.toFloat() / fullH.toFloat())
            canvas.drawBitmap(softFull, 0f, 0f, paint)
            out
        } finally {
            softFull.recycle()
        }
    }

    val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.scale(targetW.toFloat() / fullW.toFloat(), targetH.toFloat() / fullH.toFloat())
    canvas.drawBitmap(source, 0f, 0f, paint)
    return out
}

/** O(1) 滑动窗口水平盒式模糊（边缘 CLAMP）。 */
private fun boxBlurHorizontal(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    for (y in 0 until h) {
        val rowOffset = y * w
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -radius..radius) {
            val c = src[rowOffset + i.coerceIn(0, w - 1)]
            sumA += (c ushr 24) and 0xFF
            sumR += (c ushr 16) and 0xFF
            sumG += (c ushr 8) and 0xFF
            sumB += c and 0xFF
        }
        for (x in 0 until w) {
            val a = (sumA + radius) / window
            val r = (sumR + radius) / window
            val g = (sumG + radius) / window
            val b = (sumB + radius) / window
            dst[rowOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b

            val outIdx = (x - radius).coerceIn(0, w - 1)
            val inIdx = (x + radius + 1).coerceIn(0, w - 1)
            val outC = src[rowOffset + outIdx]
            val inC = src[rowOffset + inIdx]
            sumA += ((inC ushr 24) and 0xFF) - ((outC ushr 24) and 0xFF)
            sumR += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
            sumG += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
            sumB += (inC and 0xFF) - (outC and 0xFF)
        }
    }
}

/** O(1) 滑动窗口垂直盒式模糊（边缘 CLAMP）。 */
private fun boxBlurVertical(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    for (x in 0 until w) {
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -radius..radius) {
            val c = src[i.coerceIn(0, h - 1) * w + x]
            sumA += (c ushr 24) and 0xFF
            sumR += (c ushr 16) and 0xFF
            sumG += (c ushr 8) and 0xFF
            sumB += c and 0xFF
        }
        for (y in 0 until h) {
            val a = (sumA + radius) / window
            val r = (sumR + radius) / window
            val g = (sumG + radius) / window
            val b = (sumB + radius) / window
            dst[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b

            val outIdx = (y - radius).coerceIn(0, h - 1)
            val inIdx = (y + radius + 1).coerceIn(0, h - 1)
            val outC = src[outIdx * w + x]
            val inC = src[inIdx * w + x]
            sumA += ((inC ushr 24) and 0xFF) - ((outC ushr 24) and 0xFF)
            sumR += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
            sumG += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
            sumB += (inC and 0xFF) - (outC and 0xFF)
        }
    }
}

internal fun bindSweepShaderUniforms(
    shader: RuntimeShader,
    oldTextures: SweepScreenTextures,
    newTextures: SweepScreenTextures,
    virtualWidth: Float,
    virtualHeight: Float,
    pixelWidth: Float,
    pixelHeight: Float,
    flipX: Boolean,
    flipY: Boolean,
    front: SweepWaveFront,
    style: SweepWaveStyle,
    lumps: FloatArray,
    palOklab: List<OklabColor>,
    aheadOklab: OklabColor,
    behindOklab: OklabColor,
    isLightSurface: Boolean,
    floorShare: Float,
    sameScreen: Boolean,
) {
    shader.setInputShader("uC0", oldTextures.sharp)
    shader.setInputShader("uC1", oldTextures.nearBlur)
    shader.setInputShader("uC2", oldTextures.farBlur)
    shader.setInputShader("uR0", newTextures.sharp)
    shader.setInputShader("uR1", newTextures.nearBlur)
    shader.setInputShader("uR2", newTextures.farBlur)

    shader.setFloatUniform("uSize", virtualWidth, virtualHeight)
    shader.setFloatUniform("uPx", pixelWidth, pixelHeight)
    shader.setFloatUniform("uFlip", if (flipX) 1f else 0f, if (flipY) 1f else 0f)

    shader.setFloatUniform("uFrontOrigin", front.ox, front.oy)
    shader.setFloatUniform("uFrontGeom", front.spine, front.radius, front.squash, front.tilt)
    shader.setFloatUniform("uFrontMotion", front.time, front.energy, front.swell, front.gravity)
    shader.setFloatUniform("uFrontRim", front.glow, front.clearRadius, front.rim, front.hairClearRadius)
    shader.setFloatUniform(
        "uFrontFlags",
        if (front.ring) 1f else 0f,
        front.hold,
        if (front.launched) 1f else 0f,
    )

    val acting = front.energy > 0f
    shader.setIntUniform("uContent", if (front.hasCleared) 0 else 1)
    shader.setIntUniform("uRevealed", if (front.launched) 1 else 0)
    shader.setIntUniform("uLens", if (acting || front.gravity > 0f) 1 else 0)
    shader.setIntUniform("uSame", if (sameScreen) 1 else 0)
    shader.setFloatUniform("uFloor", floorShare.coerceIn(0f, 1f))
    shader.setFloatUniform("uAmplitude", style.amplitude)
    shader.setFloatUniform("uLensWidth", style.lensWidth)
    shader.setFloatUniform("uAberration", style.aberration)
    shader.setFloatUniform(
        "uBlur",
        if (acting) max(style.blur, SweepWaveTimeline.NEAR_BLUR_PT) else 0f,
    )
    shader.setFloatUniform("uBlurAhead", style.blurAhead)
    shader.setFloatUniform("uBlurBehind", style.blurBehind)
    shader.setFloatUniform("uNear", SweepWaveTimeline.NEAR_BLUR_PT)

    val count = min(palOklab.size, 7).coerceAtLeast(1)
    shader.setIntUniform("uPalCount", count)
    for (idx in 0 until 7) {
        val c = palOklab[min(idx, palOklab.lastIndex)]
        shader.setFloatUniform("uPal$idx", c.l, c.a, c.b)
    }
    shader.setFloatUniform("uAhead", aheadOklab.l, aheadOklab.a, aheadOklab.b)
    shader.setFloatUniform("uBehind", behindOklab.l, behindOklab.a, behindOklab.b)

    shader.setFloatUniform("uLead", style.lead)
    shader.setFloatUniform("uTail", style.tail)
    shader.setFloatUniform("uStrength", style.strength)
    shader.setFloatUniform("uRimWidth", style.rimWidth)
    shader.setFloatUniform("uRimSoftness", style.rimSoftness)
    shader.setFloatUniform("uCorner", style.cornerRadius)
    shader.setFloatUniform("uUneven", style.rimUnevenness)
    shader.setFloatUniform("uPulse", style.rimPulse)
    shader.setFloatUniform("uHairW", style.hairlineWidth)
    shader.setFloatUniform("uHairO", style.hairlineOpacity)
    shader.setFloatUniform("uHairWhite", style.hairlineWhite)
    shader.setFloatUniform("uLight", if (isLightSurface) 1f else 0f)

    for (idx in 0 until SweepWaveTimeline.RIM_LUMP_COUNT) {
        val base = idx * 3
        shader.setFloatUniform("uLump$idx", lumps[base], lumps[base + 1], lumps[base + 2])
    }
}

internal fun precomputePaletteOklab(style: SweepWaveStyle): Triple<List<OklabColor>, OklabColor, OklabColor> {
    val colors = style.palette.colors.take(7).map(WallpaperSweepPaletteGenerator::srgbToOklab)
    val ahead = WallpaperSweepPaletteGenerator.srgbToOklab(style.palette.ahead)
    val behind = WallpaperSweepPaletteGenerator.srgbToOklab(style.palette.behind)
    return Triple(colors, ahead, behind)
}

/**
 * Liquid Glass `Sweep`（底层源自 Jakub Antalik 的 Distortion Waves，MIT License）Android AGSL 实现：
 * 单遍完成有向波前距离场、向心蓄力吸合、法向膨胀透镜与五通道光谱色散、三级渐进模糊采样、
 * 圆角边缘流光留色与高光细边线，以及 Oklab 感知均匀色彩空间虹彩合成。
 *
 * 严格规避原生 `fract()`（部分移动 GPU 负数域表现不一致）、动态数组下标及负底数 `pow()`。
 */
internal val SWEEP_WAVE_AGSL = """
uniform float2 uSize;
uniform float2 uPx;
uniform float2 uFlip;
uniform shader uC0;
uniform shader uC1;
uniform shader uC2;
uniform shader uR0;
uniform shader uR1;
uniform shader uR2;

uniform float2 uFrontOrigin;
uniform float4 uFrontGeom;
uniform float4 uFrontMotion;
uniform float4 uFrontRim;
uniform float3 uFrontFlags;

uniform int uContent;
uniform int uRevealed;
uniform int uLens;
uniform int uSame;
uniform float uFloor;
uniform float uAmplitude;
uniform float uLensWidth;
uniform float uAberration;
uniform float uBlur;
uniform float uBlurAhead;
uniform float uBlurBehind;
uniform float uNear;

uniform float3 uPal0;
uniform float3 uPal1;
uniform float3 uPal2;
uniform float3 uPal3;
uniform float3 uPal4;
uniform float3 uPal5;
uniform float3 uPal6;
uniform int uPalCount;
uniform float3 uAhead;
uniform float3 uBehind;

uniform float uLead;
uniform float uTail;
uniform float uStrength;
uniform float uRimWidth;
uniform float uRimSoftness;
uniform float uCorner;
uniform float uUneven;
uniform float uPulse;
uniform float uHairW;
uniform float uHairO;
uniform float uHairWhite;
uniform float uLight;

uniform float3 uLump0;
uniform float3 uLump1;
uniform float3 uLump2;
uniform float3 uLump3;
uniform float3 uLump4;
uniform float3 uLump5;
uniform float3 uLump6;

const float COVER_ZONE = 60.0;
const float PI = 3.14159265;

struct Field {
    float d;
    float2 n;
    float2 q;
    float2 raw;
    float g;
};

float posFract(float x) {
    float r = x - floor(x);
    return clamp(r, 0.0, 0.999999);
}

float safeAtan(float y, float x) {
    float sx = (abs(x) < 1e-5 && abs(y) < 1e-5) ? 1e-5 : x;
    return atan(y, sx);
}

float heldAt(float2 fp) {
    float hold = uFrontFlags.y;
    if (hold <= 0.0) return 1.0;
    return smoothstep(hold * 0.9, hold * 1.8, length(fp - uFrontOrigin));
}

Field fieldAt(float2 fp) {
    float2 raw = fp - uFrontOrigin;
    float tilt = uFrontGeom.w;
    float cs = cos(tilt);
    float sn = sin(tilt);
    float2 q = float2(cs * raw.x + sn * raw.y, -sn * raw.x + cs * raw.y);
    float spine = uFrontGeom.x;
    float radius = uFrontGeom.y;
    float squash = uFrontGeom.z;
    float time = uFrontMotion.x;
    float swell = uFrontMotion.z;
    float mx = q.x * squash;
    float2 v = float2(max(abs(mx) - spine, 0.0), q.y);
    float l = max(length(v), 1e-3);
    float qSign = q.x > 0.0 ? 1.0 : (q.x < 0.0 ? -1.0 : 0.0);
    float2 grad = float2(v.x * qSign * squash, v.y) / l;
    float g = max(length(grad), 1e-3);
    float bend;
    if (uFrontFlags.x > 0.5) {
        float a = safeAtan(q.y, q.x);
        bend = 0.62 * sin(2.0 * a + time * 1.1) + 0.38 * sin(3.0 * a - time * 1.5 + 1.7);
    } else {
        float s = mx * 0.0058;
        bend = 0.62 * sin(s + time * 1.1) + 0.38 * sin(s * 2.1 - time * 1.5 + 1.7);
    }
    float2 n = grad / g;
    Field o;
    o.d = (l - radius) / g + swell * bend;
    o.n = float2(cs * n.x - sn * n.y, sn * n.x + cs * n.y);
    o.q = q;
    o.raw = raw;
    o.g = g;
    return o;
}

float3 sampleOld(float2 sPt, float tn, float tf) {
    float2 toPx = uPx / max(uSize, float2(1.0));
    float2 px = clamp(sPt * toPx, float2(0.5), max(uPx - 0.5, float2(0.5)));
    float3 col = float3(uC0.eval(px).rgb);
    if (tn > 0.0) col = mix(col, float3(uC1.eval(px).rgb), tn);
    if (tf > 0.0) col = mix(col, float3(uC2.eval(px).rgb), tf);
    return col;
}

float3 sampleNew(float2 sPt, float tn, float tf) {
    float2 toPx = uPx / max(uSize, float2(1.0));
    float2 px = clamp(sPt * toPx, float2(0.5), max(uPx - 0.5, float2(0.5)));
    float3 col = float3(uR0.eval(px).rgb);
    if (tn > 0.0) col = mix(col, float3(uR1.eval(px).rgb), tn);
    if (tf > 0.0) col = mix(col, float3(uR2.eval(px).rgb), tf);
    return col;
}

float3 spectrumWeight(int idx) {
    if (idx == 0) return float3(0.571, 0.0, 0.0);
    if (idx == 1) return float3(0.343, 0.206, 0.0);
    if (idx == 2) return float3(0.086, 0.588, 0.086);
    if (idx == 3) return float3(0.0, 0.206, 0.343);
    return float3(0.0, 0.0, 0.571);
}

float3 lensed(int which, float2 sPt, float2 splitPt, float tn, float tf) {
    if (dot(splitPt, splitPt) < 0.0625) {
        if (which == 0) return sampleOld(sPt, tn, tf);
        return sampleNew(sPt, tn, tf);
    }
    float3 acc = float3(0.0);
    for (int i = 0; i < 5; i++) {
        float along = float(i) / 4.0 * 2.0 - 1.0;
        float2 sampleAt = sPt + splitPt * along;
        float3 c;
        if (which == 0) {
            c = sampleOld(sampleAt, tn, tf);
        } else {
            c = sampleNew(sampleAt, tn, tf);
        }
        acc += c * spectrumWeight(i);
    }
    return acc;
}

float edgeSDF(float2 p, float2 halfSize, float radius) {
    float r = min(max(radius, 0.0), min(halfSize.x, halfSize.y));
    float2 q = abs(p) - (halfSize - r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 perimeterAt(float2 p, float2 halfSize, float radius) {
    float r = min(max(radius, 0.0), min(halfSize.x, halfSize.y));
    float ex = max(halfSize.x - r, 0.0);
    float ey = max(halfSize.y - r, 0.0);
    float arc = 0.5 * PI * r;
    float perim = max(4.0 * (ex + ey + arc), 1.0);
    float ax = abs(p.x);
    float ay = abs(p.y);
    if (r > 0.0 && ax > ex && ay > ey) {
        float sx = p.x >= 0.0 ? 1.0 : -1.0;
        float sy = p.y >= 0.0 ? 1.0 : -1.0;
        float2 v = p - float2(sx * ex, sy * ey);
        float a;
        float base;
        if (p.x >= 0.0 && p.y < 0.0) {
            a = safeAtan(v.x, -v.y);
            base = ex;
        } else if (p.x >= 0.0) {
            a = safeAtan(v.y, v.x);
            base = ex + arc + 2.0 * ey;
        } else if (p.y >= 0.0) {
            a = safeAtan(-v.x, v.y);
            base = 3.0 * ex + 2.0 * arc + 2.0 * ey;
        } else {
            a = safeAtan(-v.y, -v.x);
            base = 3.0 * ex + 3.0 * arc + 4.0 * ey;
        }
        return float2(base + r * clamp(a, 0.0, 0.5 * PI), perim);
    }
    bool sideHit = ax > ex ? true : (ay > ey ? false : (halfSize.x - ax) < (halfSize.y - ay));
    if (sideHit) {
        float pos = p.x >= 0.0
            ? (ex + arc + (p.y + ey))
            : (3.0 * ex + 3.0 * arc + 2.0 * ey + (ey - p.y));
        return float2(pos, perim);
    }
    float topOrBottom = p.y < 0.0
        ? (p.x >= 0.0 ? p.x : perim + p.x)
        : (ex + 2.0 * arc + 2.0 * ey + (ex - p.x));
    return float2(topOrBottom, perim);
}

float lumpEval(float s, float perim, float3 lump) {
    float ds = s - lump.x;
    ds -= perim * floor(ds / perim + 0.5);
    float k = ds / max(lump.y, 1e-3);
    return lump.z * exp(-k * k);
}

float rimThickness(float s, float perim) {
    float t = 0.08;
    t += lumpEval(s, perim, uLump0);
    t += lumpEval(s, perim, uLump1);
    t += lumpEval(s, perim, uLump2);
    t += lumpEval(s, perim, uLump3);
    t += lumpEval(s, perim, uLump4);
    t += lumpEval(s, perim, uLump5);
    t += lumpEval(s, perim, uLump6);
    return t / 1.0498;
}

float dither(float2 px) {
    return posFract(52.9829189 * posFract(dot(px, float2(0.06711056, 0.00583715)))) - 0.5;
}

float3 palColor(int idx) {
    if (idx <= 0) return uPal0;
    if (idx == 1) return uPal1;
    if (idx == 2) return uPal2;
    if (idx == 3) return uPal3;
    if (idx == 4) return uPal4;
    if (idx == 5) return uPal5;
    return uPal6;
}

float3 paletteAt(float u) {
    int cnt = uPalCount > 1 ? uPalCount : 1;
    float x = posFract(u) * float(cnt);
    int i = int(floor(x));
    if (i >= cnt) i = cnt - 1;
    if (i < 0) i = 0;
    int j = (i + 1 >= cnt) ? 0 : (i + 1);
    float m = posFract(x);
    m = m * m * (3.0 - 2.0 * m);
    return mix(palColor(i), palColor(j), m);
}

float3 oklabToSRGB(float3 c) {
    float l = c.x + 0.3963377774 * c.y + 0.2158037573 * c.z;
    float m = c.x - 0.1055613458 * c.y - 0.0638541728 * c.z;
    float s = c.x - 0.0894841775 * c.y - 1.2914855480 * c.z;
    l = l * l * l;
    m = m * m * m;
    s = s * s * s;
    float3 lin = clamp(
        float3(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
        ),
        0.0,
        1.0
    );
    float3 safeLin = max(lin, float3(1e-6));
    float3 gamma = 1.055 * pow(safeLin, float3(1.0 / 2.4)) - 0.055;
    return mix(12.92 * lin, gamma, step(float3(0.0031308), lin));
}

half4 main(float2 fragCoord) {
    float2 safePx = max(uPx, float2(1.0));
    float2 p = fragCoord * (uSize / safePx);
    float2 flipSign = float2(uFlip.x > 0.5 ? -1.0 : 1.0, uFlip.y > 0.5 ? -1.0 : 1.0);
    float2 fp = float2(
        uFlip.x > 0.5 ? (uSize.x - p.x) : p.x,
        uFlip.y > 0.5 ? (uSize.y - p.y) : p.y
    );

    Field w = fieldAt(fp);
    float energy = uFrontMotion.y;
    float gravity = uFrontMotion.w;
    float held = heldAt(fp);

    float2 sPt = p;
    float2 splitPt = float2(0.0);
    if (uLens == 1) {
        float lensScale = max(uLensWidth * (w.d > 0.0 ? 0.85 : 1.5), 1e-3);
        float u = w.d / lensScale;
        float lift = exp(-u * u);
        float r = max(length(w.raw), 1.0);
        float2 swollen = w.n * energy * uAmplitude * lift * held;
        float2 inward = w.raw / r;
        float2 deltaField = -swollen + inward * gravity * exp(-r / 900.0) * held;
        float2 splitField = (swollen - inward * gravity * exp(-r / 240.0) * held) * uAberration;
        sPt = p + deltaField * flipSign;
        splitPt = splitField * flipSign;
    }

    float blurScale = max(w.d > 0.0 ? uBlurAhead : uBlurBehind, 1e-3);
    float bu = w.d / blurScale;
    float radius = energy * uBlur * exp(-bu * bu) * held;
    float tn = clamp(radius / max(uNear, 1e-3), 0.0, 1.0);
    tn = tn * tn * (3.0 - 2.0 * tn);
    float tf = clamp((radius - uNear) / max(uBlur - uNear, 1e-3), 0.0, 1.0);
    tf = tf * tf * (3.0 - 2.0 * tf);

    float cover = 1.0;
    if (uContent == 1 && uFrontFlags.z > 0.5) {
        cover = smoothstep(-COVER_ZONE, COVER_ZONE, w.d);
    }
    if (uContent == 0) {
        cover = 0.0;
    }

    float own = uFloor;
    if (own < 1.0) {
        float moved = max(
            smoothstep(0.03, 0.4, length(sPt - p)),
            smoothstep(0.03, 0.4, length(splitPt))
        );
        own = max(own, max(moved, smoothstep(0.0, 0.6, radius)));
        if (uSame == 0 && uContent == 1) {
            own = max(own, 1.0 - smoothstep(0.9, 1.0, cover));
        }
    }

    float3 col = float3(0.0);
    if (own > 0.0) {
        if (uSame == 1) {
            col = lensed(1, sPt, splitPt, tn, tf);
        } else {
            bool showRevealed = (uRevealed == 1) && (w.d <= COVER_ZONE + 6.0) && (cover < 1.0);
            if (showRevealed) {
                col = lensed(1, sPt, splitPt, tn, tf);
            }
            if (cover > 0.0) {
                col = mix(col, lensed(0, sPt, splitPt, tn, tf), cover);
            }
        }
    }

    float d = w.d;
    float time = uFrontMotion.x;
    float glow = uFrontRim.x;
    float clearRadius = uFrontRim.y;
    float rim = uFrontRim.z;
    float hairClearRadius = uFrontRim.w;

    float2 c = p - uSize * 0.5;
    float inset = max(-edgeSDF(c, uSize * 0.5, uCorner), 0.0);
    float maxRimReach = max(uRimWidth * 2.2 * (1.0 + 1.9 * uUneven), uHairW * 0.5 + 0.75);
    bool nearEdge = (rim > 0.0) && (inset < maxRimReach);
    if (glow <= 0.0 && !nearEdge) {
        float3 dithered = clamp(col + dither(fragCoord) / 255.0, 0.0, 1.0);
        return half4(half3(dithered * own), half(own));
    }

    bool ring = uFrontFlags.x > 0.5;
    float turn = safeAtan(w.q.y, w.q.x);
    float along = w.q.x * 0.0068;
    float lobes = ring
        ? (0.5 + 0.5 * sin(2.0 * turn + time * 1.4) * cos(turn - time * 0.7 + 1.2))
        : (0.5 + 0.5 * sin(along * 1.3 + time * 1.4) * cos(along * 0.6 - time * 0.7 + 1.2));

    float bandA = 0.0;
    if (glow > 0.0 && d < uLead) {
        if (d >= 0.0) {
            float k = clamp(1.0 - d / max(uLead, 1e-3), 0.0, 1.0);
            bandA = k * k * k * (k * (k * 6.0 - 15.0) + 10.0);
        } else {
            float tailBase = max(1.0 - clamp(-d / max(uTail * mix(0.6, 1.3, lobes), 1e-3), 0.0, 1.0), 0.0);
            bandA = pow(tailBase, 2.3);
        }
        bandA *= glow * uStrength * mix(0.6, 1.0, exp(-inset / 140.0)) * held;
    }

    float aroundA = safeAtan(c.y / max(uSize.y, 1.0), c.x / max(uSize.x, 1.0));
    float rimA = 0.0;
    float hairA = 0.0;
    float shimmer = 0.5;
    if (nearEdge) {
        float2 edge = perimeterAt(c, uSize * 0.5, uCorner);
        float thickness = 1.0;
        if (uUneven > 0.0) {
            thickness = max(1.0 + (rimThickness(edge.x, edge.y) - 1.0) * uUneven, 0.04);
        }
        float hk = inset / max(uRimWidth * thickness, 1e-3);
        float hug = exp(-hk * hk);
        float reached = 1.0 - smoothstep(-uLead * 0.7, uLead * 0.5, d);
        float frontRadius = uFrontGeom.y;
        float kept = smoothstep(-uRimSoftness, uRimSoftness, d + (frontRadius - clearRadius) / w.g);
        shimmer = 0.5 + 0.5 * sin(time * 3.4 - edge.x / edge.y * 4.0 * PI);
        rimA = hug * reached * kept * rim * mix(1.0, 0.7 + 0.3 * shimmer, uPulse);
        if (uHairW > 0.0 && uHairO > 0.0) {
            float line = 1.0 - smoothstep(uHairW * 0.5, uHairW * 0.5 + 0.75, inset);
            float hairKept = smoothstep(
                -uRimSoftness,
                uRimSoftness,
                d + (frontRadius - hairClearRadius) / w.g
            );
            hairA = line * reached * hairKept * rim * uHairO
                * mix(0.5, 1.0, smoothstep(0.1, 1.5, thickness))
                * mix(1.0, 0.55 + 0.45 * shimmer, uPulse);
        }
    }

    float a = 1.0 - (1.0 - bandA) * (1.0 - rimA);
    float total = 1.0 - (1.0 - a) * (1.0 - hairA);
    if (total <= 0.0005) {
        float3 dithered = clamp(col + dither(fragCoord) / 255.0, 0.0, 1.0);
        return half4(half3(dithered * own), half(own));
    }

    float flow = 0.62
        + (ring ? (turn / (2.0 * PI)) : (along * 0.2))
        + time * 0.13
        + d * 0.0015
        + (ring ? 0.0 : (0.05 * sin(w.q.y * 0.009 + time)));
    float3 lab = paletteAt(flow);
    float aheadK = (d - 30.0) / 50.0;
    float behindK = (d + 84.0) / 72.0;
    lab = mix(lab, uAhead, 0.5 * exp(-(aheadK * aheadK)));
    lab = mix(lab, uBehind, 0.5 * exp(-(behindK * behindK)));
    lab.yz *= 1.22;

    float coreK = (d + 8.0) / 26.0;
    lab = mix(lab, float3(0.99, 0.0, 0.0), 0.7 * (1.0 - uLight) * exp(-(coreK * coreK)));

    float3 rimLab = paletteAt(aroundA / (2.0 * PI) + time * (0.12 + 0.25 * uPulse) + inset * 0.0012);
    rimLab.yz *= 1.1;
    lab = mix(lab, rimLab, rimA / (rimA + bandA + 1e-4));
    float3 rgb = oklabToSRGB(lab);
    if (hairA > 0.0) {
        float3 hair = mix(
            oklabToSRGB(rimLab),
            mix(float3(1.0), float3(0.05), uLight),
            uHairWhite * (0.5 + 0.5 * shimmer)
        );
        rgb = (rgb * a * (1.0 - hairA) + hair * hairA) / total;
    }

    float noise = dither(fragCoord) * 2.0 / 255.0;
    float over = clamp(total + noise, 0.0, 1.0);
    float outAlpha = 1.0 - (1.0 - own) * (1.0 - over);
    float3 outRgb = clamp(col, 0.0, 1.0) * own * (1.0 - over) + clamp(rgb + noise, 0.0, 1.0) * over;
    return half4(half3(outRgb), half(outAlpha));
}
""".trimIndent()
