package com.crowleysimon.clock

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.assertConsumed
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer-4 held-key flow test (guidelines §1 key repeat, §6 tier 4): the REAL
 * `MainActivity`'s `dispatchKeyEvent` over the REAL graph, with real key
 * events that carry a `repeatCount`.
 *
 * `performKeyInput` cannot express a held key — it sends `repeatCount = 0`
 * always — and seven apps in this family shipped unguarded action keys for
 * exactly that reason. [hold] sends the initial press followed by auto-repeat
 * downs with a climbing `repeatCount`.
 *
 * The split under test: ACTION keys (OK, Call, `*`, digits-as-shortcuts) fire
 * once on the initial press; NAVIGATION keys (Up/Down) fire on every repeat,
 * because that is what makes holding a direction scroll. A "fix" that guards
 * directions would be the regression these tests exist to catch.
 *
 * The alarm-store half of this (held OK saving one alarm, held Call pushing
 * one screen, held `*`, held `#`, the digit shortcut) lives in
 * `AlarmSchedulingFlowTest`, which asserts the same key behaviour against real
 * Room and the real AlarmManager. What is left here is what that suite cannot
 * see: the focus system's own state, and the timer entry's key handling.
 *
 * One frame between every event matters. Dispatching a whole burst into a
 * single frame is not what a handset does, and the focus system reads a stale
 * `selectedIndex` for every event but the last, which collapses a hold into
 * one move. [hold] therefore pumps a real frame between each event.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class HeldKeyFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var machine: ClockStateMachine

    private val activity get() = composeRule.activity

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    // -- pumping ---------------------------------------------------------------

    private fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(millis)
        composeRule.waitForIdle()
    }

    private fun settle(frames: Int = 10) {
        repeat(frames) { pump() }
    }

    /**
     * Polls a real-state condition, yielding real CPU between spins.
     *
     * Room's `Flow` queries run on its own background executor, so advancing
     * the looper and compose clock alone never lets a write land.
     */
    private fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    // -- key input -------------------------------------------------------------

    /** One press (initial press, `repeatCount = 0`) plus settle. */
    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, 0) }
        settle()
    }

    /** [keyCode] through the real dispatch: did the app consume the press? */
    private fun keyConsumed(keyCode: Int, repeatCount: Int = 0): Boolean {
        var consumed = false
        composeRule.runOnUiThread { consumed = activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
        return consumed
    }

    /**
     * A held key: the initial press plus `repeats` auto-repeat downs, with a
     * real frame between every event so the focus system sees them one at a
     * time, the way a handset delivers them.
     */
    private fun hold(keyCode: Int, repeats: Int = 3) {
        activity.dispatchHeldKey(keyCode, repeats) { pump() }
    }

    // -- fixtures --------------------------------------------------------------

    private fun seedAlarms() {
        runBlocking {
            listOf(
                AlarmEntity("dawn", 6, 0, "DAILY", true, 0, 0),
                AlarmEntity("work", 8, 0, "DAILY", true, 0, 0),
                AlarmEntity("noon", 12, 0, "DAILY", true, 0, 0),
                AlarmEntity("night", 20, 0, "DAILY", true, 0, 0),
            ).forEach { dao.upsert(it) }
        }
        composeRule.waitForIdle()
    }

    private fun enabled(id: String): Boolean? = runBlocking { dao.findById(id)?.enabled }

    private fun alarmCount(): Int = runBlocking { dao.count() }

    private fun openAlarmsTab() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("the alarms tab is showing", pumpUntil { present("Alarms") && present("06:00", substring = true) })
        settle()
    }

    private fun str(id: Int): String = composeRule.activity.getString(id)

    /**
     * The focused alarm's fire time, read through the `*` More menu's subtitle
     * and popped back out. Selection is otherwise invisible, and the subtitle
     * is exactly what the user sees.
     *
     * `substring = true` is required: `ScreenHeader` prefixes subtitles with
     * two spaces, in all eight apps, deliberately.
     */
    private fun focusedAlarmTime(): String {
        press(KeyEvent.KEYCODE_STAR)
        val time = listOf("06:00", "08:00", "12:00", "20:00")
            .firstOrNull { present(it, substring = true) }
        press(KeyEvent.KEYCODE_BACK)
        return time ?: error("no alarm time subtitle in the More menu")
    }

    // -- directions DO repeat --------------------------------------------------

    @Test
    fun aHeldDownScrollsThreeRowsBecauseDirectionsAreNotGuarded() {
        seedAlarms()
        openAlarmsTab()
        assertEquals("focus starts on the first row", "06:00", focusedAlarmTime())

        hold(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 2) // 3 events: row 1 -> row 4

        // Guarding directions here would leave focus on row 2 and the user
        // could not scroll by holding the key.
        assertEquals("20:00", focusedAlarmTime())
    }

    @Test
    fun aHeldUpFromTheFirstRowWrapsAndKeepsGoingBecauseDirectionsAreNotGuarded() {
        seedAlarms()
        openAlarmsTab()
        assertEquals("06:00", focusedAlarmTime())

        // The unnumbered "New alarm" row leads the list now, so Up reaches it
        // before anything wraps. It has no alarm behind it, so the `*` hint
        // (Settings, where an alarm row's is More) is what says focus is there.
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("the leading New alarm row holds focus", present(str(R.string.hint_settings)))

        // Two events from there: the first wraps to the last alarm, the
        // second climbs to the one before it. A guard would have stopped
        // after the wrap, leaving the last row.
        hold(KeyEvent.KEYCODE_DPAD_UP, repeats = 1)

        assertEquals("holding Up wraps to the last row and keeps climbing", "12:00", focusedAlarmTime())
    }

    @Test
    fun aHeldDownThenOkActivatesTheRowItScrolledTo() {
        seedAlarms()
        openAlarmsTab()

        hold(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 1) // 2 events: row 1 -> row 3
        assertEquals("12:00", focusedAlarmTime())
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(
            "the repeat-scrolled selection is the one OK acts on",
            pumpUntil { enabled("noon") == false },
        )
        assertEquals("the row it did not reach is untouched", true, enabled("dawn"))
        assertEquals("nor is the one below", true, enabled("night"))
    }

    @Test
    fun aHeldDownScrollsPastTheEndAndWrapsToTheFirstRow() {
        seedAlarms()
        openAlarmsTab()

        // 4 events from row 1 on a 5-row list: down the four alarms and back
        // to the top, which is the leading New alarm row. Its `*` hint reads
        // Settings where an alarm row's reads More — focus is otherwise
        // invisible, so the hint is what the assertion sees.
        hold(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 3)

        assertTrue(
            "a held Down that runs off the end wraps to the first row",
            present(str(R.string.hint_settings)),
        )
    }

    // -- digit entry -----------------------------------------------------------

    @Test
    fun digitKeysTypeTheAlarmTimeInMicrowaveOrder() {
        seedAlarms()
        openAlarmsTab()
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("the editor opened on the 07:00 default", present("07:00"))

        // The 07:00 seed was never typed: one Back clears it to the empty
        // entry, and the digits below type the time from there.
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the entry is empty", present("0:00"))

        listOf(0, 7, 3, 0).forEach { press(KeyEvent.KEYCODE_0 + it) }

        assertTrue("0730 reads as 07:30", present("07:30"))
    }

    @Test
    fun aHeldDigitKeepsTypingBecauseEntryIsNotAnActionKey() {
        seedAlarms()
        openAlarmsTab()
        press(KeyEvent.KEYCODE_CALL)
        press(KeyEvent.KEYCODE_BACK) // clear the seeded 07:00 in one press
        assertTrue(present("0:00"))

        // Entering digits IS the action here, so a hold must keep typing —
        // this is the deliberate opposite of the OK/digit-shortcut guard. The
        // rules cap the entry at four digits, so the face can never leave
        // 00:00-23:59 however long it is held.
        hold(KeyEvent.KEYCODE_0 + 9, repeats = 8)

        // `099` is rejected (it would make hour 100), so the entry settles at
        // `10:39` — two digits, because 99 minutes carries into the hour.
        val face = listOf("10:39", "0:09", "9:99", "0:99", "23:59", "0:00")
            .firstOrNull { present(it) }
        assertTrue(
            "the held digits stay inside the hh:mm rules, face was $face",
            face != null && face.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d")),
        )
    }

    @Test
    fun aHeldOkOnTheTimerEntryStartsExactlyOneTimer() {
        composeRule.waitForIdle()
        assertTrue("the timers tab leads with the new-timer row", present("New timer"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("the timer entry opened", present("0:00"))
        press(KeyEvent.KEYCODE_1)
        press(KeyEvent.KEYCODE_3)
        assertTrue("13 typed as 0:13", present("0:13"))

        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)

        assertTrue(
            "one held OK starts one timer",
            pumpUntil { machine.timers.value.size == 1 },
        )
        // A repeated start would have added a second identical timer.
        assertEquals("a held OK acts exactly once", 1, machine.timers.value.size)
        assertEquals("with the duration that was typed", 13_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun aHeldBackErasesTheTypedDigitsOneAtATimeBeforeItPops() {
        seedAlarms()
        openAlarmsTab()
        press(KeyEvent.KEYCODE_CALL)
        assertTrue(present("07:00"))

        // The 07:00 was never typed: the first Back clears the whole seed to
        // the empty entry instead of dropping one digit (070 would carry to
        // the surprising 1:10).
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the seed clears in one press", present("0:00"))
        assertFalse("and never shows the 1:10 carry", present("1:10"))

        // From there only typed digits are erased, one at a time.
        press(KeyEvent.KEYCODE_1)
        press(KeyEvent.KEYCODE_3)
        assertTrue("13 typed as 0:13", present("0:13"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one digit dropped", present("0:01"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the entry is empty again", present("0:00"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue(
            "only an empty entry navigates back",
            pumpUntil { present("1 06:00 Daily ✓") },
        )
    }

    @Test
    fun aHeldBackOnATimerEntryErasesBeforeItPops() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL) // the timers tab's Call opens the entry
        assertTrue("the timer entry opened", present("0:00"))
        press(KeyEvent.KEYCODE_1)
        press(KeyEvent.KEYCODE_5)
        assertTrue("15 typed as 0:15", present("0:15"))

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one digit dropped", present("0:01"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the entry is empty again", present("0:00"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue(
            "an empty entry pops back to the timers tab",
            pumpUntil { present("New timer") },
        )
        assertEquals("and no timer was started", 0, machine.timers.value.size)
    }

    // -- held keys are inert where nothing handles them -------------------------

    @Test
    fun aHeldPoundDoesNothingOnTheAlarmsTab() {
        seedAlarms()
        openAlarmsTab()

        hold(KeyEvent.KEYCODE_POUND, repeats = 3)

        // Clock has no player toggle, so `#` is inert — and must stay inert
        // when held rather than escalating into navigation.
        assertTrue("the alarms tab is still showing", present("1 06:00 Daily ✓"))
        assertFalse("and no screen was pushed by it", present("Settings"))
        assertEquals("the store is untouched", 4, alarmCount())
    }

    @Test
    fun aHeldPoundDoesNothingOnTheTimersTab() {
        composeRule.waitForIdle()
        assertTrue(present("New timer"))

        hold(KeyEvent.KEYCODE_POUND, repeats = 3)

        assertTrue("still on the timers tab", present("New timer"))
        // The Timers bar itself now advertises `* Settings`, so the pushed
        // screen is identified by its first row, not by the word "Settings".
        assertFalse("nothing was pushed", present("Snooze length", substring = true))
    }

    @Test
    fun aHeldPoundDoesNothingOnTheStopwatchTab() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Timers -> Alarms -> Stopwatch
        assertTrue("on the stopwatch tab", pumpUntil { present("Start") })

        hold(KeyEvent.KEYCODE_POUND, repeats = 3)

        assertTrue("the stopwatch is still showing", present("Start"))
        // The Stopwatch bar now advertises `* Settings`, so identify the pushed
        // screen by its first row (same as the Timers test above).
        assertFalse("nothing was pushed", present("Snooze length", substring = true))
        assertTrue("and the stopwatch was not started", !machine.stopwatch.value.running)
    }

    // -- the global-key contract -----------------------------------------------

    /**
     * The global keys are SWALLOWED on their initial press, proved by the value
     * the real `dispatchKeyEvent` returns rather than by the absence of an
     * effect. Each is paired with the effect it is meant to have, because
     * consumption alone can be satisfied by an unrelated handler.
     *
     * Back's consumption is deliberately NOT asserted, contrary to the
     * original brief's sketch. On the JVM and on a device `Activity.onKeyDown`
     * returns true for KEYCODE_BACK — it starts key tracking on the DOWN — so
     * `dispatchKeyEvent` reports Back as consumed even though Clock never
     * handles it. The contract that actually holds is Back's *consequence* at
     * the root: `ClockRoot`'s `BackHandler` is disabled (`navigator.canGoBack`
     * is false), so the press falls through and finishes the activity, and
     * `isFinishing` is true immediately. The lifecycle stays RESUMED for the
     * frame, so a RESUMED assertion would prove nothing.
     *
     * `#` is Clock's unassigned global slot (guidelines §1), but MainActivity
     * still swallows its initial press — the family pattern (RSS swallows its
     * unassigned Call the same way) — so the platform never sees it. The
     * assertion is the app's real contract, not an expectation that `#` be
     * unconsumed.
     */
    @Test
    fun theGlobalKeysAreConsumedAndBackAtTheRootFinishesTheApp() {
        composeRule.waitForIdle()
        assertTrue("the root is the timers tab", present("New timer"))

        // Call: the primary global action. At the root it opens the timer entry,
        // so consumption is paired with the push it is meant to cause.
        assertConsumed(keyConsumed(KeyEvent.KEYCODE_CALL), "Call at the root")
        assertTrue("Call opened the timer entry", pumpUntil { present("0:00") })
        keyConsumed(KeyEvent.KEYCODE_BACK)
        assertTrue("back at the root", pumpUntil { present("New timer") })

        // `*`: the contextual menu. At the root it opens Settings.
        assertConsumed(keyConsumed(KeyEvent.KEYCODE_STAR), "* at the root")
        assertTrue("`*` opened Settings", pumpUntil { present("Snooze length", substring = true) })
        keyConsumed(KeyEvent.KEYCODE_BACK)
        assertTrue("back at the root", pumpUntil { present("New timer") })

        // `#`: unassigned, yet swallowed, and inert.
        assertConsumed(keyConsumed(KeyEvent.KEYCODE_POUND), "# at the root")
        assertTrue("`#` left the root alone", present("New timer"))
        assertFalse("and pushed nothing", present("Snooze length", substring = true))

        // Back: the DOWN is consumed by the framework's key tracking, not by
        // Clock. At the root ClockRoot's BackHandler is disabled
        // (`navigator.canGoBack` is false), so the press falls through and
        // finishes the activity; `isFinishing` is the observable consequence.
        keyConsumed(KeyEvent.KEYCODE_BACK)
        assertTrue(
            "Back at the root has nothing to pop, so it finishes the app",
            composeRule.activity.isFinishing,
        )
    }

    // -- global keys in their remaining contexts --------------------------------

    @Test
    fun callOnTheStopwatchTabOpensHomesTimerEntry() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue("on the stopwatch tab", pumpUntil { present("Start") })

        assertConsumed(keyConsumed(KeyEvent.KEYCODE_CALL), "Call on the stopwatch tab")

        assertTrue("the tab has no override, so Home's default pushes the timer entry", pumpUntil { present("0:00") })
        press(KeyEvent.KEYCODE_BACK)
    }

    @Test
    fun callAndStarOnAPushedScreenAreConsumedButInert() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("`*` opened Settings", pumpUntil { present("Snooze length", substring = true) })

        assertConsumed(keyConsumed(KeyEvent.KEYCODE_CALL), "Call on a pushed screen")
        assertConsumed(keyConsumed(KeyEvent.KEYCODE_STAR), "`*` on a pushed screen")

        // A second Settings pushed by either key would leave one Back still on
        // Settings, and this wait would time out.
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back clears the single pushed screen", pumpUntil { present("New timer") })
    }
}
