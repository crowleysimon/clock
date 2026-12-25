package com.crowleysimon.clock

import android.app.UiModeManager
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.theming.ThemeRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ThemeToggleTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    private val theme = ThemeRobot(app)

    @Inject
    lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `the stored theme mode is applied to the platform`() {
        theme.awaitAppliedNightMode(UiModeManager.MODE_NIGHT_AUTO)

        listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM).forEach { mode ->
            runBlocking { settings.setThemeMode(mode) }
            theme.awaitAppliedNightMode(mode.toUiNightMode())
            assertEquals(
                "the activity must apply the stored mode to the platform",
                mode.toUiNightMode(),
                theme.appliedNightMode(),
            )
        }
    }
}
