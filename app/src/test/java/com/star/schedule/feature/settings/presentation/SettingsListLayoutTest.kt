package com.star.schedule.feature.settings.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsListLayoutTest {
    @Test
    fun `simulation section is hidden when unavailable`() {
        val sections = settingsSections(wakeUpAvailable = false)

        assertEquals(
            listOf(
                SettingsSection.Notifications,
                SettingsSection.Behavior,
                SettingsSection.Ai,
                SettingsSection.Privacy,
                SettingsSection.Data,
                SettingsSection.About,
            ),
            sections,
        )
    }

    @Test
    fun `simulation section appears as its own section after notifications`() {
        val sections = settingsSections(wakeUpAvailable = true)

        assertEquals(
            listOf(
                SettingsSection.Notifications,
                SettingsSection.Simulation,
                SettingsSection.Behavior,
                SettingsSection.Ai,
                SettingsSection.Privacy,
                SettingsSection.Data,
                SettingsSection.About,
            ),
            sections,
        )
    }
}
