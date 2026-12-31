package com.star.schedule.feature.settings.presentation

internal enum class SettingsSection {
    Notifications,
    Simulation,
    Behavior,
    Ai,
    Privacy,
    Data,
    About,
}

/**
 * 设置页顶层分组顺序。
 *
 * 「模拟其他课表」与「课前提醒」独立，不再放进通知组内，而是单独成栏，仅在支持的设备上展示。
 */
internal fun settingsSections(wakeUpAvailable: Boolean): List<SettingsSection> = buildList {
    add(SettingsSection.Notifications)
    if (wakeUpAvailable) add(SettingsSection.Simulation)
    add(SettingsSection.Behavior)
    add(SettingsSection.Ai)
    add(SettingsSection.Privacy)
    add(SettingsSection.Data)
    add(SettingsSection.About)
}
