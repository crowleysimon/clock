package com.crowleysimon.clock

import android.app.AlarmManager
import android.content.Context
import android.net.Uri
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
import com.crowleysimon.clock.testing.robots.AlarmsRobot
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.HomeRobot
import com.crowleysimon.clock.testing.robots.RingingActivityRobot
import com.crowleysimon.clock.testing.robots.SettingsRobot
import com.crowleysimon.clock.testing.robots.TimerEntryRobot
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

    private val home = HomeRobot(app)
    private val alarms = AlarmsRobot(app)
    private val timerEntry = TimerEntryRobot(app)
    private val settings = SettingsRobot(app)

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
        val actualPackage = context.packageName
        assertEquals("com.crowleysimon.clock.debug", actualPackage)
        println("S1_RUNTIME_PACKAGE_CONTROL=$actualPackage")
        val debugAuthority = "$actualPackage.status"
        assertEquals("com.crowleysimon.clock.debug.status", debugAuthority)
        val controller = Robolectric.buildContentProvider(ClockStatusProvider::class.java)
            .create(debugAuthority)
        assertEquals("com.crowleysimon.clock.debug", controller.get().context?.packageName)
        ClockStatusStore(context).update(null)
    }

    private fun queryStatus(): ClockStatusSnapshot? =
        context.contentResolver.query(
            Uri.parse("content://${context.packageName}.status/${FamilyStatusContract.PATH_SUMMARY}"),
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
        app.waitForIdle()
        assertNull("starts with empty status", queryStatus())

        // 1. Create a 07:00 alarm via keypad -> status exposes KIND_ALARM.
        home.openAlarmsTab()
        alarms.openNewEditor()
        assertTrue(app.pumpUntil { alarms.isEditorTitleShown() && alarms.showsEditorTime("07:00") })
        alarms.save()

        assertTrue(
            "saving alarm published KIND_ALARM to ClockStatusProvider",
            app.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_ALARM },
        )
        assertEquals("Alarm 07:00", queryStatus()?.text)

        // 2. Start a 2:00 timer via keypad -> timer takes priority over alarm.
        home.openTimersFromAlarms()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(2, 0, 0)
        assertTrue(timerEntry.showsDuration("2:00"))
        timerEntry.confirm()

        assertTrue(
            "starting timer overrode status with KIND_TIMER",
            app.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_TIMER },
        )

        // 3. Cancel the timer via UI confirm dialog -> falls back to alarm.
        assertTrue(home.awaitTimerRow())
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(home.awaitCancelTimerDialog())
        home.confirmCancelTimer()

        assertTrue(
            "cancelling timer fell back to KIND_ALARM",
            app.pumpUntil { queryStatus()?.kind == FamilyStatusContract.Clock.KIND_ALARM },
        )
        assertEquals("Alarm 07:00", queryStatus()?.text)

        // 4. Disable the alarm via keypad -> status clears completely.
        alarms.openTab()
        assertTrue(alarms.awaitRow("1 07:00", substring = true))
        alarms.toggleFocused()

        assertTrue("disabling the only alarm cleared status", app.pumpUntil { queryStatus() == null })
    }

    // -- Settings effects & overrides ------------------------------------------

    @Test
    fun changingSnoozeLengthInSettingsDrivesRealRingingSnoozeSchedule() {
        settings.open()
        app.press(KeyEvent.KEYCODE_DPAD_DOWN) // row 2: Snooze length
        assertTrue(settings.showsRow("2 Snooze length: 5 minutes"))

        settings.stepFocusedNext() // 10 minutes
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 10L })
        settings.stepFocusedNext() // 15 minutes
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 15L })
        assertTrue(settings.showsRow("2 Snooze length: 15 minutes"))

        app.pressBack()
        assertTrue(home.awaitTimersTab())

        // Ring an alarm and snooze via RingingActivity Call key.
        runBlocking { dao.upsert(AlarmEntity("morning", 7, 30, "DAILY", true, 0L, 0L)) }
        machine.ring("morning")
        assertTrue(app.pumpUntil { machine.ringing.value?.id == "morning" })

        val before = System.currentTimeMillis()
        val face = RingingActivityRobot.launch()
        face.dispatchKey(KeyEvent.KEYCODE_CALL)

        assertTrue("ring cleared on snooze", app.pumpUntil { machine.ringing.value == null })
        assertTrue("ringing face finished", app.pumpUntil { face.isFinishing })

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
        settings.open()
        assertFalse(
            "Follow family is hidden when no local override exists",
            settings.isFollowFamilyVisible(),
        )
        assertFalse(machine.hasAppearanceOverride.value)

        // Override Theme: Auto -> Light (row 1 is focused on entry).
        settings.stepFocusedNext()
        assertTrue("Theme became Light", app.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })
        assertTrue("hasAppearanceOverride became true", app.pumpUntil { machine.hasAppearanceOverride.value })
        // Wrap Up from row 1 to scroll the new row 8 into the viewport.
        app.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(
            "Follow family row appeared",
            settings.awaitFollowFamilyRow("8 ${app.string(R.string.settings_follow_family)}"),
        )

        // Also override Hint bar: Default -> Compact via digit 6 + Right.
        settings.selectRow(6)
        settings.stepFocusedNext()
        assertTrue("Hint bar became Compact", app.pumpUntil { machine.hintBarStyle.value == HintBarStyle.COMPACT })

        // Activate row 8 (Follow family) via digit 8.
        settings.selectRow(8)

        assertTrue("Theme reverted to System", app.pumpUntil { machine.themeMode.value == ThemeMode.SYSTEM })
        assertTrue("Hint bar reverted to Default", app.pumpUntil { machine.hintBarStyle.value == HintBarStyle.DEFAULT })
        assertTrue("override flag cleared", app.pumpUntil { !machine.hasAppearanceOverride.value })
        assertTrue(
            "Follow family row disappeared again",
            settings.awaitFollowFamilyHidden(),
        )
    }

    @Test
    fun themeSettingCyclesAndWrapsBothDirectionsThroughSettingsScreen() {
        settings.open()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
        assertTrue(settings.showsRow("1 Theme: Auto"))

        settings.stepFocusedNext() // Auto -> Light
        assertTrue(app.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })
        assertTrue(settings.showsRow("1 Theme: Light"))

        settings.stepFocusedNext() // Light -> Dark
        assertTrue(app.pumpUntil { machine.themeMode.value == ThemeMode.DARK })
        assertTrue(settings.showsRow("1 Theme: Dark"))

        settings.stepFocusedNext() // Dark -> Auto (wrap)
        assertTrue(app.pumpUntil { machine.themeMode.value == ThemeMode.SYSTEM })
        assertTrue(settings.showsRow("1 Theme: Auto"))

        settings.stepFocusedPrevious() // Auto -> Dark (wrap backward)
        assertTrue(app.pumpUntil { machine.themeMode.value == ThemeMode.DARK })
        assertTrue(settings.showsRow("1 Theme: Dark"))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun okAndAdjustHintTapStepAdjustableSettingsRows() {
        settings.open()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)

        // OK on adjustable Theme row steps forward: Auto -> Light.
        settings.activateFocused()
        assertTrue(app.pumpUntil { machine.themeMode.value == ThemeMode.LIGHT })

        // Move to Snooze length (row 2): OK steps 5 -> 10, Hint tap steps 10 -> 15.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        settings.activateFocused()
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 10L })

        settings.tapAdjustHint()
        assertTrue("tapping Adjust hint stepped snooze to 15m", app.pumpUntil { machine.snoozeMinutes.value == 15L })
    }
}
