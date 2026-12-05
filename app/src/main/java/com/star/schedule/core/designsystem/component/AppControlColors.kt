package com.star.schedule.core.designsystem.component

import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

private const val DISABLED_CONTAINER_ALPHA = 0.12f
private const val DISABLED_CONTENT_ALPHA = 0.38f

/**
 * 容器感知的 [androidx.compose.material3.Switch] 配色。
 *
 * Material 3 默认 `SwitchDefaults.colors()` 为避免滑块阴影透出轨道，会将禁用态的半透明颜色硬编码
 * 预合成（[compositeOver]）到全应用最暗的 `colorScheme.surface` 上；当开关位于 `surfaceBright` 或
 * `surfaceContainerHigh` 等更亮卡片上时，禁用轨道会呈现比卡片甚至页面背景更黑的下陷色块。
 * 这里改为基于开关所在容器的实际底色 [containerColor] 进行预合成，保证深浅模式下禁用态均自然淡化融入卡片。
 */
object AppSwitchDefaults {

    @Composable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surface,
    ): SwitchColors {
        val scheme = MaterialTheme.colorScheme
        return SwitchDefaults.colors(
            disabledCheckedThumbColor = containerColor,
            disabledCheckedTrackColor = scheme.onSurface
                .copy(alpha = DISABLED_CONTAINER_ALPHA)
                .compositeOver(containerColor),
            disabledCheckedBorderColor = Color.Transparent,
            disabledCheckedIconColor = scheme.onSurface
                .copy(alpha = DISABLED_CONTENT_ALPHA)
                .compositeOver(containerColor),
            disabledUncheckedThumbColor = scheme.onSurface
                .copy(alpha = DISABLED_CONTENT_ALPHA)
                .compositeOver(containerColor),
            disabledUncheckedTrackColor = scheme.surfaceContainerHighest
                .copy(alpha = DISABLED_CONTAINER_ALPHA)
                .compositeOver(containerColor),
            disabledUncheckedBorderColor = scheme.onSurface
                .copy(alpha = DISABLED_CONTAINER_ALPHA)
                .compositeOver(containerColor),
            disabledUncheckedIconColor = scheme.surfaceContainerHighest
                .copy(alpha = DISABLED_CONTENT_ALPHA)
                .compositeOver(containerColor),
        )
    }
}

/**
 * 容器感知的 [androidx.compose.material3.Slider] 配色：
 * 将禁用态滑块手柄预合成到所在卡片底色 [containerColor]，避免在亮层级卡片上偏黑。
 */
object AppSliderDefaults {

    @Composable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surface,
    ): SliderColors {
        val scheme = MaterialTheme.colorScheme
        return SliderDefaults.colors(
            disabledThumbColor = scheme.onSurface
                .copy(alpha = DISABLED_CONTENT_ALPHA)
                .compositeOver(containerColor),
        )
    }
}

/**
 * 容器感知的 [androidx.compose.material3.Checkbox] 配色：
 * 禁用且已勾选时的对勾颜色跟随弹窗/卡片底色 [containerColor]，而非硬编码 `colorScheme.surface`。
 */
object AppCheckboxDefaults {

    @Composable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surface,
    ): CheckboxColors = CheckboxDefaults.colors(
        disabledCheckmarkColor = containerColor,
    )
}
