package com.star.schedule.feature.wallpaper.domain

/**
 * Sweep 光波出发方向：
 * - [TOP] / [BOTTOM] / [LEFT] / [RIGHT]：从对应整条边缘蓄力聚光后横扫整个视图；
 * - [CENTER]：从指定控制点中心向外扩散圆环波。
 */
enum class SweepDirection {
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
    CENTER,
}

/** 0..255 sRGB 颜色三元组。 */
data class SweepRgb(
    val r: Int,
    val g: Int,
    val b: Int,
) {
    init {
        require(r in 0..255 && g in 0..255 && b in 0..255) {
            "RGB channels must be in 0..255, got ($r, $g, $b)"
        }
    }

    fun toArgb(): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    companion object {
        fun fromArgb(argb: Int): SweepRgb = SweepRgb(
            r = (argb ushr 16) and 0xFF,
            g = (argb ushr 8) and 0xFF,
            b = argb and 0xFF,
        )
    }
}

/** Oklab 感知均匀色彩空间坐标，供 AGSL 着色器做无灰阶脏色的色彩混合。 */
data class OklabColor(
    val l: Float,
    val a: Float,
    val b: Float,
)

/**
 * 一套完整的 Sweep 光波调色板：
 * - [colors]：沿波峰与边框循环流转的主色环（最多 7 色，由 deep/vivid/light/pale 及副色交织）；
 * - [ahead]：骑在波前前缘的浅亮色（浅色表面下自动压低亮度以避免乳白雾边）；
 * - [behind]：拖在波前尾迹后方的深醇色；
 * - [isMonochrome]：是否为黑白灰无彩色调色板（浅色表面下隐藏细白高光边线）。
 */
data class SweepWavePalette(
    val colors: List<SweepRgb>,
    val ahead: SweepRgb,
    val behind: SweepRgb,
    val isMonochrome: Boolean = false,
) {
    init {
        require(colors.isNotEmpty()) { "SweepWavePalette colors must not be empty" }
    }
}

/** 跨页面返回时承载 Sweep 特效的目标页面。 */
enum class SweepTarget {
    SCHEDULE_HOME,
    TIMETABLE_SETTINGS_PREVIEW,
}

/**
 * 一次换壁纸触发的 Sweep 光波过渡描述。
 * [id] 单调递增，目标页面消费一次即失效，横竖屏旋转或后台恢复不会重播。
 */
data class WallpaperSweepEvent(
    val id: Long,
    val timetableId: Long,
    val target: SweepTarget,
    val previousWallpaper: WallpaperState,
    val newWallpaper: WallpaperState,
    val direction: SweepDirection,
    val accentColorsArgb: List<Int> = emptyList(),
)
