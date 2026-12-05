package com.star.schedule.core.designsystem.optical

import androidx.compose.runtime.Immutable

/**
 * 图标在归一化 `[0, 1] × [0, 1]` 视口内的光学几何特征（以 LTR 原始视口坐标系存储）。
 *
 * - [inkLeft] / [inkTop] / [inkRight] / [inkBottom]：矢量路径实际墨迹紧致外接框；
 * - [opticalCenterX] / [opticalCenterY]：融合墨迹外接框中心与填充面积质心后的阻尼视觉中心；
 * - [autoMirror]：是否在 RTL 布局下水平镜像翻转（与 `ImageVector.autoMirror` 对齐）。
 */
@Immutable
data class IconOpticalMetrics(
    val inkLeft: Float = REFERENCE_BEARING_FRACTION,
    val inkTop: Float = REFERENCE_BEARING_FRACTION,
    val inkRight: Float = 1f - REFERENCE_BEARING_FRACTION,
    val inkBottom: Float = 1f - REFERENCE_BEARING_FRACTION,
    val opticalCenterX: Float = 0.5f,
    val opticalCenterY: Float = 0.5f,
    val autoMirror: Boolean = false,
) {
    /**
     * 朝向逻辑起始端（Start）一侧的视口内置透明留白占比。
     *
     * - LTR 下逻辑起始端为物理左侧（`inkLeft`）；
     * - RTL 且 `autoMirror = true` 时图标本身已做左右镜像，逻辑起始端（物理右侧）展示的仍是原图左侧轮廓（`inkLeft`）；
     * - RTL 且 `autoMirror = false` 时图标不翻转，逻辑起始端（物理右侧）对应原图右侧留白（`1f - inkRight`）。
     */
    fun startBearingFraction(isRtl: Boolean): Float {
        val raw = if (isRtl && !autoMirror) 1f - inkRight else inkLeft
        return raw.coerceIn(0f, MAX_BEARING_FRACTION)
    }

    /** 朝向逻辑结束端（End）一侧的视口内置透明留白占比。 */
    fun endBearingFraction(isRtl: Boolean): Float {
        val raw = if (isRtl && !autoMirror) inkLeft else 1f - inkRight
        return raw.coerceIn(0f, MAX_BEARING_FRACTION)
    }

    companion object {
        /** 24dp 视口内留 2dp 呼吸边距（2 / 24 ≈ 0.0833）的紧凑图标基准留白率。 */
        const val REFERENCE_BEARING_FRACTION: Float = 2f / 24f

        /** 透明留白率上限保护，避免极端细线图标过度收紧边距。 */
        const val MAX_BEARING_FRACTION: Float = 0.40f

        /** 对称且占满标准 20/24 安全区的默认光学特征（用于普通位图或对称自定义图标）。 */
        val Balanced = IconOpticalMetrics()

        /** 占满 24/24 画布的满幅图标特征（如带完整底板的应用图标）。 */
        val FullBleed = IconOpticalMetrics(
            inkLeft = 0f,
            inkTop = 0f,
            inkRight = 1f,
            inkBottom = 1f,
            opticalCenterX = 0.5f,
            opticalCenterY = 0.5f,
        )
    }
}
