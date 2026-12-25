package com.crowleysimon.clock

import android.app.AlarmManager
import android.content.Context
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.status.ClockStatusProvider
import com.crowleysimon.clock.status.ClockStatusSnapshot
import com.crowleysimon.clock.status.ClockStatusStore
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ringing.RingingActivityRobot
import com.crowleysimon.clock.testing.robots.theming.SettingsEffectsRobot
import com.crowleysimon.family.ui.status.FamilyStatusContract
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Layer-4/5 flows for Clock's Settings effects (Theme cycling, Follow family
 * override reset, Snooze length driving real AlarmManager snooze fires) and
 * the exported [ClockStatusProvider] driven end-to-end by keypad actions on
 * the real `MainActivity` (guidelines §6).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class StatusAndSettingsEffectsFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    private val settingsRobot = SettingsEffectsRobot(app)

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
        Robolectric.buildContentProvider(ClockStatusProvider::class.java)
            .create(FamilyStatusContract.Clock.AUTHORITY)
        ClockStatusStore(context).update(null)
    }

    private fun queryStatus(): ClockStatusSnapshot? =
        context.contentResolver.query(
            FamilyStatusContract.Clock.CONTENT_URI,
            FamilyStatusContract.Clock.PROJECTION,
            null,
            null,
            null,
        )!!.use { cursor ->
            if (!cursor.moveToFirst()) return null
            ClockStatusSnapshot(
                text = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.COL_TEXT)),
                kind = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_KIND)),
                targetEpochMs = cursor.getLong(
                    cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_TARGET_EPOCH_MS),
                ),
                label = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_LABEL)),
            )
        }

    // -- ClockStatusProvider end-to-end ----------------------------------------

    @Test
    fun keypadAlarmAndTimerActionsDriveRealClockStatusProvider() {
        settingsRobot.waitForIdle()
        assertNull("starts with empty status", queryStatus())

        // 1. Create a 07:00 alarm via keypad -> status exposes KIND_ALARM.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present(str(R.string.alarm_new_row)) })
        settingsRobot.press(KeyEvent.KEYCODE_CALL) // New alarm, prefilled 07:00
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present(str(R.string.alarm_new_title)) && settingsRobot.present("07:00") })
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER) // Save

        assertTrue(
            "saving alarm published KIND_ALARM to ClockStatusProvider",
            settingsRobot.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_ALARM },
        )
        assertEquals("Alarm 07:00", queryStatus()?.text)

        // 2. Start a 2:00 timer via keypad -> timer takes priority over alarm.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_LEFT) // Timers tab
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present(str(R.string.timer_new_row)) })
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER) // Timer entry
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present("0:00") })
        listOf(2, 0, 0).forEach { settingsRobot.pressDigit(it) }
        assertTrue(settingsRobot.present("2:00"))
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start

        assertTrue(
            "starting timer overrode status with KIND_TIMER",
            settingsRobot.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_TIMER },
        )

        // 3. Cancel the timer via UI confirm dialog -> falls back to alarm.
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present("Timer · ", substring = true) })
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_DOWN)
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present(str(R.string.timer_cancel_title)) })
        settingsRobot.clickText(str(R.string.timer_cancel_confirm))
        settingsRobot.settle()

        assertTrue(
            "cancelling timer fell back to KIND_ALARM",
            settingsRobot.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_ALARM },
        )
        assertEquals("Alarm 07:00", queryStatus()?.text)

        // 4. Disable the alarm via keypad -> status clears completely.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present("1 07:00", substring = true) })
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER) // Toggle off

        assertTrue("disabling the only alarm cleared status", settingsRobot.pumpUntil { queryStatus() == null })
    }

    // -- Settings effects & overrides ------------------------------------------

    @Test
    fun changingSnoozeLengthInSettingsDrivesRealRingingSnoozeSchedule() {
        settingsRobot.openSettings()
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_DOWN) // row 2: Snooze length
        assertTrue(settingsRobot.present("2 Snooze length: 5 minutes", substring = true))

        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // 10 minutes
        assertTrue(settingsRobot.pumpUntil { machine.snoozeMinutes.value == 10L })
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // 15 minutes
        assertTrue(settingsRobot.pumpUntil { machine.snoozeMinutes.value == 15L })
        assertTrue(settingsRobot.present("2 Snooze length: 15 minutes", substring = true))

        settingsRobot.pressBackDispatcher()
        assertTrue(settingsRobot.pumpUntil { settingsRobot.present(str(R.string.timer_new_row)) })

        // Ring an alarm and snooze via RingingActivity Call key.
        runBlocking { dao.upsert(AlarmEntity("morning", 7, 30, "DAILY", true, 0L, 0L)) }
        machine.ring("morning")
        assertTrue(settingsRobot.pumpUntil { machine.ringing.value?.id == "morning" })

        val before = System.currentTimeMillis()
        val face = RingingActivityRobot.launch()
        face.dispatchKey(KeyEvent.KEYCODE_CALL)

        assertTrue("ring cleared on snooze", settingsRobot.pumpUntil { machine.ringing.value == null })
        assertTrue("ringing face finished", settingsRobot.pumpUntil { face.isFinishing })

        val snoozedAt = shadowOf(context.getSystemService(AlarmManager::class.java))
            .scheduledAlarms
            .map { it.triggerAtTime }
            .minOrNull()
        assertNotNull("snooze fire armed", snoozedAt)
        val expected = before + 15 * 60_000L
        assertTrue(
            "snooze fire landed ~15 min ahead (delta=${snoozedAt!! - before}ms)",
            kotlin.math.abs(snoozedAt - expected) < 15_000L,
        )
    }

    @Test
    fun followFamilyRowAppearsOnLocalOverrideAndClearsThemeAndHintOverrides() {
        settingsRobot.openSettings()
        assertFalse(
            "Follow family is hidden when no local override exists",
            settingsRobot.present(str(R.string.settings_follow_family), substring = true),
        )
        assertFalse(machine.hasAppearanceOverride.value)

        // Override Theme: Auto -> Light (row 1 is focused on entry).
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Theme became Light", settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })
        assertTrue("hasAppearanceOverride became true", settingsRobot.pumpUntil { machine.hasAppearanceOverride.value })
        // Wrap Up from row 1 to scroll the new row 8 into the viewport.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(
            "Follow family row appeared",
            settingsRobot.pumpUntil { settingsRobot.present("8 ${str(R.string.settings_follow_family)}") },
        )

        // Also override Hint bar: Default -> Compact via digit 6 + Right.
        settingsRobot.pressDigit(6)
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Hint bar became Compact", settingsRobot.pumpUntil { machine.hintBarStyle.value == HintBarStyle.COMPACT })

        // Activate row 8 (Follow family) via digit 8.
        settingsRobot.pressDigit(8)

        assertTrue("Theme reverted to System", settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.SYSTEM })
        assertTrue("Hint bar reverted to Default", settingsRobot.pumpUntil { machine.hintBarStyle.value == HintBarStyle.DEFAULT })
        assertTrue("override flag cleared", settingsRobot.pumpUntil { !machine.hasAppearanceOverride.value })
        assertTrue(
            "Follow family row disappeared again",
            settingsRobot.pumpUntil { !settingsRobot.present(str(R.string.settings_follow_family), substring = true) },
        )
    }

    @Test
    fun themeSettingCyclesAndWrapsBothDirectionsThroughSettingsScreen() {
        settingsRobot.openSettings()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
        assertTrue(settingsRobot.present("1 Theme: Auto", substring = true))

        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Auto -> Light
        assertTrue(settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })
        assertTrue(settingsRobot.present("1 Theme: Light", substring = true))

        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Light -> Dark
        assertTrue(settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.DARK })
        assertTrue(settingsRobot.present("1 Theme: Dark", substring = true))

        settingsRobot.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Dark -> Auto (wrap)
        assertTrue(settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.SYSTEM })
        assertTrue(settingsRobot.present("1 Theme: Auto", substring = true))

        settingsRobot.press(KeyEvent.KEYCODE_DPAD_LEFT) // Auto -> Dark (wrap backward)
        assertTrue(settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.DARK })
        assertTrue(settingsRobot.present("1 Theme: Dark", substring = true))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun okAndAdjustHintTapStepAdjustableSettingsRows() {
        settingsRobot.openSettings()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)

        // OK on adjustable Theme row steps forward: Auto -> Light.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(settingsRobot.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })

        // Move to Snooze length (row 2): OK steps 5 -> 10, Hint tap steps 10 -> 15.
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_DOWN)
        settingsRobot.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(settingsRobot.pumpUntil { machine.snoozeMinutes.value == 10L })

        settingsRobot.clickText(str(R.string.hint_adjust))
        settingsRobot.settle()
        assertTrue("tapping Adjust hint stepped snooze to 15m", settingsRobot.pumpUntil { machine.snoozeMinutes.value == 15L })
    }
}
