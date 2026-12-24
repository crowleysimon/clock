package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/**
 * Layer-5 alarm scheduling over the REAL graph (guidelines §6): the production
 * Hilt wiring, real Room, the real [AlarmScheduler] and the real
 * [AlarmManager] behind Robolectric's shadow — all of it driven by dispatched
 * keypad events through the real `MainActivity`.
 *
 * This is the suite that answers the question guideline 6 says Clock got wrong.
 * `AlarmSchedulerTest` proves the scheduler class works with a hand-built
 * scheduler and a fake DAO, and the screen tests prove the screens call the
 * connection — but neither proves the production DI graph actually holds a
 * scheduler on the machine that the UI drives. Every assertion here reads
 * [ShadowAlarmManager.scheduledAlarms], so a graph that saved alarms without
 * arming them (review finding C1) leaves these assertions with nothing to find.
 *
 * Assertions are on the platform boundary, not on ViewModel internals: the
 * alarm type, the trigger time, and the PendingIntent's target component,
 * action and alarm-id extra.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class AlarmSchedulingFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var clock: Clock

    private val activity get() = composeRule.activity

    private val context: Context get() = ApplicationProvider.getApplicationContext()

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

    /**
     * Polls a real-state condition, yielding real CPU between spins.
     *
     * The yield matters: Room's `Flow` queries and the scheduler's
     * `snapshot()` run on Room's own background executor, so advancing the
     * looper and the compose clock alone never lets the write land. This is
     * also what keeps the suite honest under load, where a spin can outrun the
     * writer.
     */
    private fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    /**
     * Lets every in-flight frame land.
     *
     * A press dispatched while the previous one is still recomposing (a row's
     * label swapping between the ticked and muted forms re-lays-out the list)
     * is swallowed by the focus system, so tests settle between presses rather
     * than pretending a handset delivers two keys in one frame.
     */
    private fun settle(frames: Int = 10) {
        repeat(frames) { pump() }
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    /** A listed enabled ONCE row, including the day its next fire lands on. */
    private fun onceRow(hour: Int, minute: Int, position: Int = 1): String {
        val now = clock.instant().atZone(clock.zone)
        val day = if (now.toLocalTime().isBefore(LocalTime.of(hour, minute))) "Today" else "Tomorrow"
        return "$position %02d:%02d $day · %s ✓".format(hour, minute, activity.getString(R.string.repeat_once))
    }

    // -- real key input --------------------------------------------------------

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, 0) }
        pump()
    }

    /** A held key: initial press, then auto-repeat downs, one frame between each. */
    private fun hold(keyCode: Int, repeats: Int = 3) {
        activity.dispatchHeldKey(keyCode, repeats) { pump() }
    }

    // -- the platform boundary -------------------------------------------------

    private fun scheduled() =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    private fun savedIntent(operation: PendingIntent?): Intent =
        shadowOf(checkNotNull(operation) { "the scheduled alarm carries no PendingIntent" }).savedIntent

    /** The single armed fire for [id], or null if that alarm has nothing armed. */
    private fun fireFor(id: String) = scheduled().firstOrNull {
        it.operation?.let(::shadowOf)?.savedIntent?.data?.host == "alarm" &&
            it.operation.let(::shadowOf).savedIntent.data?.lastPathSegment == id
    }

    private fun at(triggerAtTime: Long): ZonedDateTime =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(triggerAtTime), clock.zone)

    private fun clockMillisAsDate() = at(clock.millis()).toLocalDate()

    /** Asserts the armed fire lands on exactly [hour]:[minute] and is still ahead. */
    private fun assertFiresAt(hour: Int, minute: Int, triggerAtTime: Long) {
        val whenAt = at(triggerAtTime)
        assertEquals("the armed fire's hour", hour, whenAt.hour)
        assertEquals("the armed fire's minute", minute, whenAt.minute)
        assertTrue("the armed fire is in the future, not $whenAt", triggerAtTime > clock.millis())
    }

    // -- fixtures --------------------------------------------------------------

    private fun seed(vararg alarms: AlarmEntity) {
        runBlocking { alarms.forEach { dao.upsert(it) } }
        composeRule.waitForIdle()
        // The alarms tab is Home's second tab; get there the way the user does.
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        // Wait for the rows to actually list: an OK dispatched into a list that
        // has not rendered yet is swallowed, which is a harness race and not a
        // behaviour worth asserting.
        val first = alarms.minBy { it.hour * 60 + it.minute }
        assertTrue(
            "the seeded rows are listed",
            pumpUntil { present("${first.hour.toString().padStart(2, '0')}:${first.minute.toString().padStart(2, '0')}", substring = true) },
        )
        settle()
    }

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: String = "DAILY",
        enabled: Boolean = true,
    ) = AlarmEntity(id, hour, minute, repeat, enabled, 0L, 0L)

    /**
     * Arms the focused row with one OK.
     *
     * Seeding a row straight into Room arms NOTHING: the scheduler only runs
     * off a user mutation. And a row seeded `enabled = true` has its first OK
     * spent turning it OFF (which cancels), so a test that wants a pending fire
     * seeds it disabled and lets this one OK enable it.
     */
    private fun armFocusedRow(id: String) {
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(
            "OK on the focused row armed $id",
            pumpUntil { fireFor(id) != null },
        )
        settle()
    }

    /** Waits for the persisted `enabled` flag, which lands on the machine scope. */
    private fun awaitEnabled(id: String, enabled: Boolean) {
        assertTrue(
            "$id's enabled flag reached $enabled in real Room",
            pumpUntil { runBlocking { repository.findById(id)?.enabled } == enabled },
        )
    }

    /**
     * Confirms a `ConfirmDialog` by clicking its confirm button.
     *
     * The dialog is an M3 `AlertDialog` in its own window: the real key path
     * does not reach it through the activity's `dispatchKeyEvent` under
     * Robolectric (the dialog owns its own window focus), so the key map over
     * this is covered by `RingingKeysTest` and the dialog's own wiring is
     * clicked. What these tests assert is the consequence — real Room and the
     * real AlarmManager — not the dialog's focus order.
     */
    private fun confirmDialog(confirmLabel: String) {
        composeRule.onNodeWithText(confirmLabel).performClick()
        settle()
    }

    /** The hardware keycode for a 0-9 digit. */
    private fun digitKey(digit: Int): Int = KeyEvent.KEYCODE_0 + digit

    /**
     * Replaces the editor's prefilled seed (07:00 for a new alarm, the stored
     * time when editing) with [digits]: the seed was never typed, so one Back
     * clears it to 0:00, and the digits type the new time.
     */
    private fun typeTime(vararg digits: Int) {
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the entry was cleared to 0:00", present("0:00"))
        digits.forEach { press(digitKey(it)) }
    }

    // -- tests -----------------------------------------------------------------

    @Test
    fun savingANewAlarmThroughTheKeypadArmsARealAlarmManagerFire() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab
        press(KeyEvent.KEYCODE_CALL) // new-alarm editor, prefilled 07:00

        assertTrue("the editor opened on the 07:00 default", present("07:00"))
        press(KeyEvent.KEYCODE_DPAD_CENTER) // save

        var id: String? = null
        assertTrue("saving persisted and armed exactly one alarm", pumpUntil {
            val saved = runBlocking { repository.snapshot() }.singleOrNull()
            id = saved?.id
            saved != null && fireFor(checkNotNull(saved.id)) != null
        })
        val savedId = checkNotNull(id)
        assertTrue("the saved alarm is listed", pumpUntil { present(onceRow(7, 0)) })

        val fire = fireFor(savedId)
        assertNotNull("saving an alarm must arm a real AlarmManager fire", fire)
        fire!!
        assertEquals("an alarm is a real-time wakeup, not an elapsed-realtime one", AlarmManager.RTC_WAKEUP, fire.type)
        assertFiresAt(hour = 7, minute = 0, triggerAtTime = fire.triggerAtTime)

        val intent = savedIntent(fire.operation)
        assertEquals(
            "the fire intent is the scheduler's FIRE_ALARM action",
            AlarmScheduler.ACTION_FIRE_ALARM,
            intent.action,
        )
        assertEquals(
            "the fire intent starts the real service, not an activity",
            ClockService::class.java.name,
            intent.component?.className,
        )
        assertEquals("carrying the alarm id the service rings", savedId, intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun theEditorDigitsDecideWhichTimeIsArmed() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_CALL)
        // Microwave entry: four digits, last two are the minutes.
        typeTime(0, 6, 4, 5)
        assertTrue("0645 reads as 06:45", present("06:45"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(
            "the edited alarm must be persisted and armed",
            pumpUntil {
                val id = runBlocking { repository.snapshot().singleOrNull()?.id }
                id != null && fireFor(id) != null
            },
        )

        val id = runBlocking { repository.snapshot().single().id }
        val fire = fireFor(id)
        assertNotNull("the edited time is what got armed", fire)
        assertFiresAt(hour = 6, minute = 45, triggerAtTime = fire!!.triggerAtTime)
    }

    /**
     * The editor's digits, pristine flag and repeat are visit state: the next
     * New alarm must open on the 07:00/Once defaults, not restore the visit
     * that was saved. ClockRoot keeps a SaveableStateProvider per screen, so a
     * rememberSaveable editor survived the pop and reopened as 0:05.
     */
    @Test
    fun reopeningNewAlarmAfterSavingStartsFromTheDefaultsAgain() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab
        press(KeyEvent.KEYCODE_CALL) // New alarm, prefilled 07:00
        assertTrue("the first editor opened on the 07:00 default", pumpUntil { present("07:00") })

        // Type 0:05 over the seeded 07:00 (the first digit replaces the seed)
        // and move the repeat off Once, so a restored visit would show both.
        press(digitKey(0))
        press(digitKey(0))
        press(digitKey(5))
        assertTrue("005 reads as 0:05", present("0:05"))
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Once → Daily
        assertTrue("the repeat moved to Daily", pumpUntil { present("Daily") })

        press(KeyEvent.KEYCODE_DPAD_CENTER) // save and pop
        assertTrue("the saved alarm is listed", pumpUntil { present("1 00:05", substring = true) })

        press(KeyEvent.KEYCODE_CALL) // open New alarm again
        assertTrue(
            "the second New alarm opens on the fresh 07:00 default, not the last visit's 0:05",
            pumpUntil { present("07:00") },
        )
        assertTrue("and the repeat is back to Once", present("Once"))
        assertTrue("the previous digits are gone", !present("0:05"))

        // A pristine seed, not an empty or four-digit entry: the first digit
        // replaces 07:00 rather than being swallowed by the four-digit cap.
        press(digitKey(5))
        assertTrue("the first digit after reopening replaces the seed", present("0:05"))
    }

    @Test
    fun activityRecreationPreservesEditedAlarmTimeAndRepeat() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab
        press(KeyEvent.KEYCODE_CALL) // New alarm
        assertTrue(pumpUntil { present("07:00") })

        typeTime(0, 6, 4, 5)
        assertTrue("0645 reads as 06:45", present("06:45"))
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Once -> Daily
        assertTrue("repeat moved to Daily", pumpUntil { present("Daily") })

        composeRule.activityRule.scenario.recreate()
        settle()

        assertTrue("edited time 06:45 survived recreation", pumpUntil { present("06:45") })
        assertTrue("edited repeat Daily survived recreation", pumpUntil { present("Daily") })
    }

    @Test
    fun togglingAnAlarmOffCancelsItsPendingFire() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        awaitEnabled(id, enabled = true)
        assertFiresAt(6, 0, fireFor(id)!!.triggerAtTime)

        press(KeyEvent.KEYCODE_DPAD_CENTER) // off
        awaitEnabled(id, enabled = false)

        assertTrue(
            "a disabled alarm must leave nothing armed — this is the whole point of cancel",
            pumpUntil { fireFor(id) == null },
        )
        assertTrue("and nothing else was left behind", pumpUntil { scheduled().isEmpty() })
    }

    @Test
    fun togglingAnAlarmBackOnReArmsTheFireAtTheSameTime() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        val armedAt = fireFor(id)!!.triggerAtTime

        press(KeyEvent.KEYCODE_DPAD_CENTER) // off
        awaitEnabled(id, enabled = false)
        assertTrue(pumpUntil { fireFor(id) == null })
        settle()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // on again
        awaitEnabled(id, enabled = true)

        assertTrue("re-enabling re-arms the fire", pumpUntil { fireFor(id) != null })
        assertEquals(
            "at the same fire time, not a new one",
            armedAt,
            fireFor(id)!!.triggerAtTime,
        )
    }

    @Test
    fun togglingOneAlarmOffLeavesTheOthersArmed() {
        seed(alarm("dawn", 6, 0), alarm("work", 8, 0))
        // The first OK turns dawn off; the wholesale re-arm that follows leaves
        // work — the other enabled alarm — armed.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("work got armed by the wholesale re-arm", pumpUntil { fireFor("work") != null })
        awaitEnabled("dawn", enabled = false)
        assertTrue("dawn's fire is gone", pumpUntil { fireFor("dawn") == null })

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // turn work OFF
        awaitEnabled("work", enabled = false)
        assertTrue("work's fire is gone", pumpUntil { fireFor("work") == null })
        assertTrue("nothing is armed at all now", pumpUntil { scheduled().isEmpty() })
    }

    @Test
    fun editingAnAlarmsTimeReArmsThePendingFireAtTheNewTime() {
        val id = "morning"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        assertFiresAt(6, 0, fireFor(id)!!.triggerAtTime)

        // `*` -> the alarm's More menu; row 1 is Edit.
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("the More menu names the alarm", present("Alarm options"))
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Edit
        assertTrue("the editor opened on the stored time", present("06:00"))

        typeTime(0, 9, 1, 5)
        assertTrue("0915 reads as 09:15", present("09:15"))
        press(KeyEvent.KEYCODE_DPAD_CENTER) // save and pop

        assertTrue("the store kept the new time", pumpUntil { runBlocking { repository.findById(id) }?.hour == 9 })
        assertTrue(
            "the edited alarm is re-armed at the new time",
            pumpUntil {
                fireFor(id)?.triggerAtTime?.let { at(it).hour == 9 && at(it).minute == 15 } == true
            },
        )
        val rearmed = fireFor(id)
        assertNotNull("the edited alarm is armed again", rearmed)
        assertFiresAt(hour = 9, minute = 15, triggerAtTime = rearmed!!.triggerAtTime)
    }

    @Test
    fun cyclingTheRepeatToWeekendArmsTheNextWeekendRatherThanToday() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_CALL)
        // A new alarm starts ONCE; three Rights walk it to WEEKENDS.
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertTrue("the repeat row reads Weekend", present("Weekends"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle()

        assertTrue("the weekend repeat reached real Room", pumpUntil {
            runBlocking { repository.snapshot().singleOrNull()?.repeat } == Repeat.WEEKENDS.name
        })
        val id = runBlocking { repository.snapshot().single().id }

        assertTrue(
            "a weekend alarm is armed",
            pumpUntil { fireFor(id) != null },
        )
        val fire = fireFor(id)
        assertNotNull(fire)
        val whenAt = at(fire!!.triggerAtTime)
        assertTrue(
            "a weekend fire must land on a Saturday or Sunday, not $whenAt",
            whenAt.dayOfWeek.value == 6 || whenAt.dayOfWeek.value == 7,
        )
    }

    @Test
    fun deletingAnAlarmCancelsItsPendingFire() {
        val id = "doomed"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)

        press(KeyEvent.KEYCODE_STAR) // More menu
        press(KeyEvent.KEYCODE_DPAD_DOWN) // Delete
        press(KeyEvent.KEYCODE_DPAD_CENTER) // asks to confirm
        assertTrue("deleting asks first", present("Delete alarm"))
        confirmDialog(context.getString(R.string.alarm_delete_confirm))

        assertTrue("the row is gone from real Room", pumpUntil { runBlocking { repository.findById(id) } == null })
        assertTrue("its pending fire is cancelled too", pumpUntil { fireFor(id) == null })
        assertTrue(pumpUntil { scheduled().isEmpty() })
    }

    /**
     * Back while the delete confirmation is up does not delete.
     *
     * The dialog is an M3 `AlertDialog` in its own window, so the activity's
     * `dispatchKeyEvent` cannot reach it: what Back actually hits is the
     * screen's `BackHandler`, which pops `AlarmMore` (verified — the Home
     * alarms tab is showing afterwards). Either way the alarm and its pending
     * fire survive, which is what this asserts. The dialog's OWN Back
     * dismissal is on the device checklist, because the JVM cannot deliver a
     * key into the dialog's window.
     */
    @Test
    fun backAtTheDeleteDialogLeavesTheAlarmAndItsFire() {
        val id = "spared"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)

        press(KeyEvent.KEYCODE_STAR)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER) // the confirm dialog
        assertTrue(present("Delete alarm"))
        press(KeyEvent.KEYCODE_BACK)
        settle()
        assertTrue("the dialog closed", pumpUntil { !present("Delete alarm") })

        assertTrue("the alarm survives", pumpUntil { runBlocking { repository.findById(id) } != null })
        assertTrue("and so does its pending fire", pumpUntil { fireFor(id) != null })
        assertEquals("nothing was deleted", 1, runBlocking { repository.count() })
    }

    @Test
    fun withTheExactAlarmGrantTheFireIsExactWithNoWindow() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        seed(alarm("exact", 5, 45, enabled = false))

        armFocusedRow("exact")

        val fire = fireFor("exact")
        assertNotNull(fire)
        assertEquals("setExactAndAllowWhileIdle arms no window", 0L, fire!!.windowLengthMs)
        assertTrue("and it is allowed to fire while idle", fire.allowWhileIdle)
        assertFiresAt(5, 45, fire.triggerAtTime)
    }

    @Test
    fun withoutTheExactAlarmGrantTheFireStillArmsJustWithAWindow() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        seed(alarm("inexact", 5, 45, enabled = false))

        armFocusedRow("inexact")

        val fire = fireFor("inexact")
        assertNotNull("a missing grant must not silently drop the alarm", fire)
        assertTrue("the setWindow fallback keeps a window", fire!!.windowLengthMs > 0)
        assertFiresAt(5, 45, fire.triggerAtTime)
    }

    @Test
    fun aHeldOkOnTheEditorArmsTheAlarmRatherThanSavingItTwice() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_CALL)

        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        settle()

        assertTrue("one held OK saves one alarm", pumpUntil { runBlocking { repository.count() } == 1 })
        assertTrue("and it is listed once", pumpUntil { present(onceRow(7, 0)) })
        // A second save would have left a second row and a second armed fire.
        assertEquals("exactly one alarm", 1, runBlocking { repository.count() })
        assertEquals("exactly one armed fire", 1, scheduled().size)
    }

    @Test
    fun aHeldOkOnAFocusedRowDoesNotToggleItBackOnAgain() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))

        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        settle()

        // The initial press turned it on; a second activation would have turned
        // it straight back off, so "still on" is what acts-once means here.
        awaitEnabled(id, enabled = true)
        assertEquals("a held OK acts exactly once", true, runBlocking { repository.findById(id)?.enabled })
        assertTrue("and the row shows its enabled mark", pumpUntil { present("1 06:00 Daily ✓") })
    }

    @Test
    fun aHeldDigitShortcutTogglesOneRowAndLeavesTheRestAlone() {
        seed(alarm("dawn", 6, 0), alarm("work", 8, 0), alarm("noon", 12, 0))
        assertTrue("all three start ticked", pumpUntil { present("1 06:00 Daily ✓") && present("3 12:00 Daily ✓") })

        hold(digitKey(3), repeats = 3) // the 3 shortcut is row 3

        // Three repeats would toggle noon three times, landing it back on the
        // value it started with; "still off" is what acting-once looks like.
        awaitEnabled("noon", enabled = false)
        assertEquals("a held digit must not re-activate it", false, runBlocking { repository.findById("noon")?.enabled })
        assertTrue("only row 3 lost its tick", pumpUntil { present("3 12:00 Daily") && !present("3 12:00 Daily ✓") })
        assertTrue("row 1 keeps its tick", present("1 06:00 Daily ✓"))
        assertTrue("row 2 keeps its tick", present("2 08:00 Daily ✓"))
    }

    @Test
    fun aHeldCallOnTheAlarmsTabPushesOneEditorNotAStack() {
        seed(alarm("dawn", 6, 0))

        hold(KeyEvent.KEYCODE_CALL, repeats = 3)

        assertTrue("Call reached the dispatch override", pumpUntil { present("07:00") })
        // One clear and one pop per pushed editor: a repeated Call would have
        // stacked a second editor, and the list would not reappear.
        press(KeyEvent.KEYCODE_BACK) // clear the seeded 07:00
        press(KeyEvent.KEYCODE_BACK) // empty → pop
        assertTrue("a single Call left a single screen to pop", pumpUntil { present("1 06:00 Daily ✓") })
        assertEquals("and it changed nothing in the store", 1, runBlocking { repository.count() })
    }

    @Test
    fun aHeldStarOnTheAlarmsTabOpensTheMoreMenuOnlyOnce() {
        seed(alarm("dawn", 6, 0))

        hold(KeyEvent.KEYCODE_STAR, repeats = 3)

        assertTrue("`*` opened the alarm's More menu", pumpUntil { present("Alarm options") })
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to the tab", pumpUntil { present("1 06:00 Daily ✓") })
    }

    /**
     * A held `#` is inert on the Alarms tab (guidelines §1 records the slot as
     * unassigned). The Timers and Stopwatch tabs carry their own held-`#` tests
     * in `HeldKeyFlowTest`, so this one names the single tab it drives.
     */
    @Test
    fun aHeldPoundStaysInertOnTheAlarmsTab() {
        seed(alarm("dawn", 6, 0))

        hold(KeyEvent.KEYCODE_POUND, repeats = 3)

        // Clock has no player toggle, so `#` must do nothing at all — and stay
        // inert rather than escalating into navigation when held.
        assertTrue("still on the alarms tab", present("1 06:00 Daily ✓"))
        assertTrue("nothing was pushed by it", !present("Settings"))
        assertEquals("the store is untouched", 1, runBlocking { repository.count() })
    }

    /**
     * A ONCE alarm, once it has rung, is stored disabled and leaves nothing
     * armed behind.
     *
     * This calls `machine.ring(...)` directly — it proves the Room/scheduler
     * OUTCOME of a fire, not the fire intent itself. The REAL service-intent
     * path (`AlarmScheduler.ACTION_FIRE_ALARM` through
     * `ClockService.onStartCommand`) is covered in
     * `RingingFlowTest.theServiceFireIntentRingsTheAlarmItNames`.
     */
    @Test
    fun ringingAOnceAlarmAutoDisablesItInRealRoomAndLeavesNothingArmed() {
        seed(alarm("once-1", 7, 30, repeat = "ONCE", enabled = false))
        armFocusedRow("once-1")
        val armedAt = fireFor("once-1")!!.triggerAtTime

        machine.ring("once-1")

        assertTrue("the ring is up", pumpUntil { machine.ringing.value != null })
        awaitEnabled("once-1", enabled = false)
        assertTrue(
            "and leaves nothing armed behind",
            pumpUntil { fireFor("once-1") == null },
        )
        assertTrue(pumpUntil { scheduled().isEmpty() })
        assertTrue("it really was armed before the fire", armedAt > clock.millis())
    }

    /**
     * A DAILY alarm, once it has rung, is re-armed for tomorrow rather than
     * going silent.
     *
     * Calls `machine.ring(...)` directly; the real service-intent path is in
     * `RingingFlowTest.theServiceFireIntentRingsTheAlarmItNames`.
     */
    @Test
    fun ringingADailyAlarmReArmsItForTomorrowRatherThanGoingSilent() {
        val now = at(clock.millis())
        val past = if (now.hour == 0 && now.minute == 0) now else now.minusMinutes(1)
        seed(alarm("daily-1", past.hour, past.minute, repeat = "DAILY", enabled = false))
        armFocusedRow("daily-1")

        machine.ring("daily-1")

        assertTrue(pumpUntil { machine.ringing.value != null })
        awaitEnabled("daily-1", enabled = true)
        val rearmed = fireFor("daily-1")
        assertNotNull("tomorrow's fire is armed", rearmed)
        val whenAt = at(rearmed!!.triggerAtTime)
        assertEquals("at the same time of day", past.hour, whenAt.hour)
        assertEquals(past.minute, whenAt.minute)
        assertTrue("on a later day than the fire, not the same one", whenAt.toLocalDate().isAfter(now.toLocalDate()))
    }

    @Test
    fun snoozingFromTheRealGraphReArmsTheFireAtNowPlusTheSnoozeSetting() {
        seed(alarm("daily-1", 7, 30, enabled = false))
        armFocusedRow("daily-1")

        machine.ring("daily-1")
        assertTrue(pumpUntil { machine.ringing.value != null })

        val snoozeMinutes = machine.snoozeMinutes.value
        val before = clock.millis()
        machine.snoozeRinging()

        assertTrue("the ring clears immediately", pumpUntil { machine.ringing.value == null })
        val target = before + snoozeMinutes * 60_000
        assertTrue(
            "the snooze lands a real pending fire at now + the snooze length",
            pumpUntil {
                fireFor("daily-1")?.triggerAtTime?.let { kotlin.math.abs(it - target) < 10_000 } == true
            },
        )
        val snoozed = fireFor("daily-1")!!.triggerAtTime
        assertEquals(
            "the snooze is the setting's length in minutes, measured from now",
            snoozeMinutes.toDouble(),
            (snoozed - before) / 60_000.0,
            0.2,
        )
    }

    @Test
    fun theMoreMenusDigitsOpenEditAndDelete() {
        val id = "dawn"
        seed(alarm(id, 6, 0))
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Alarm options") })

        press(digitKey(1)) // Edit
        assertTrue("digit 1 opened the editor", pumpUntil { present("06:00") })
        press(KeyEvent.KEYCODE_DPAD_CENTER) // save and pop back to More
        assertTrue(pumpUntil { present("Alarm options") })

        press(digitKey(2)) // Delete
        assertTrue("digit 2 opened the delete confirmation", pumpUntil { present("Delete alarm") })
        confirmDialog(context.getString(R.string.alarm_delete_confirm))

        assertTrue("the delete went through", pumpUntil { runBlocking { repository.findById(id) } == null })
    }

    @Test
    fun aTenthAlarmIsNotNumberedAndDigitShortcutsStopAtNine() {
        seed(
            alarm("a1", 1, 0), alarm("a2", 2, 0), alarm("a3", 3, 0), alarm("a4", 4, 0),
            alarm("a5", 5, 0), alarm("a6", 6, 0), alarm("a7", 7, 0), alarm("a8", 8, 0),
            alarm("a9", 9, 0), alarm("a10", 10, 0),
        )

        // Walk focus down to compose the lower rows (the default Robolectric
        // viewport shows only the first few), the way a user scrolls.
        repeat(8) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        settle()
        assertTrue("row nine is numbered", present("9 09:00 Daily ✓"))

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        assertTrue("row ten carries no number", present("10:00 Daily ✓"))

        press(digitKey(9))
        awaitEnabled("a9", enabled = false)
        assertEquals(
            "digit 9 hit row nine, not row ten",
            true,
            runBlocking { repository.findById("a10")?.enabled },
        )
    }

    @Test
    fun editingAnExistingAlarmLoadsItsStoredTimeAndRepeat() {
        val id = "weekday"
        seed(alarm(id, 6, 30, repeat = Repeat.WEEKDAYS.name))
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Alarm options") })
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Edit

        assertTrue("the stored time loaded", pumpUntil { present("06:30") })
        assertTrue("and the stored repeat, not the Once default", present("Weekdays"))
    }

    @Test
    fun theEditorCyclesRepeatLeftAndWrapsAndTheHintTapCyclesToo() {
        val id = "roundtrip"
        seed(alarm(id, 7, 0, repeat = "ONCE"))
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Alarm options") })
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Edit
        assertTrue(pumpUntil { present("07:00") })
        assertTrue("opens on the stored Once", present("Once"))

        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left wraps Once to the last repeat", pumpUntil { present("Weekends") })

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present("Once") })

        composeRule.onNodeWithText("Repeat").performClick()
        assertTrue("the hint tap cycles once", pumpUntil { present("Daily") })

        press(KeyEvent.KEYCODE_DPAD_CENTER) // save
        assertTrue(
            "the hint-tapped repeat persisted",
            pumpUntil { runBlocking { repository.findById(id)?.repeat } == "DAILY" },
        )
    }

    @Test
    fun starOnAnEmptyAlarmsTabStillPushesSettingsThroughTheRealDispatch() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms tab, no seeds
        assertTrue(pumpUntil { present(context.getString(R.string.alarm_new_row)) })

        press(KeyEvent.KEYCODE_STAR)

        assertTrue(
            "the tab override declined, so Home's default pushed Settings",
            pumpUntil { present(context.getString(R.string.settings_title)) },
        )
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to the alarms tab", pumpUntil { present(context.getString(R.string.alarm_new_row)) })
    }

    @Test
    fun theAlarmEditorOwnsKeypadFocusOnTheRealScreen() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_CALL) // the alarms tab's Call opens a new editor
        assertTrue(pumpUntil { present("07:00") })

        // The editor column must be the focused node, or every digit would fall
        // through to the launcher behind it (the tier-3 test proves the same on
        // a host; this proves the real activity's tree).
        composeRule.onNode(isFocusable() and isFocused()).assertIsFocused()
    }

    @Test
    fun anOutOfRangeAlarmDigitIsRejectedAndTheFaceStaysValid() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_CALL)
        assertTrue(pumpUntil { present("07:00") })
        press(KeyEvent.KEYCODE_BACK) // clear the seeded 07:00 in one press
        assertTrue(present("0:00"))

        listOf(2, 4, 0).forEach { press(digitKey(it)) }
        assertTrue("240 reads as 2:40", present("2:40"))

        press(digitKey(0)) // 2400 would be hour 24: rejected
        assertTrue("the face stays a valid time", present("2:40"))
        assertTrue("and never shows an invalid face", !present("0:00"))

        press(KeyEvent.KEYCODE_BACK) // the rejected key left the entry at three digits
        assertTrue("one Back drops to 0:24", present("0:24"))
        press(digitKey(5)) // a valid fourth digit still appends
        assertTrue("245 reads as 2:45", present("2:45"))
    }

    @Test
    fun theMoreMenuRendersItsHeaderAndNumberedActionsWithoutHintDock() {
        seed(alarm("morning", 7, 30))
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Alarm options") })

        assertTrue("the time subtitle identifies the alarm", present("07:30", substring = true))
        assertTrue(present("1 ${context.getString(R.string.alarm_more_edit)}"))
        assertTrue(present("2 ${context.getString(R.string.alarm_more_delete)}"))
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun theMoreMenuForAnUnknownAlarmRendersWithoutATimeSubtitle() {
        // Navigator has no @Singleton scope, so an injected instance would be a
        // different object from the one the activity's tree observes; push on
        // the activity's own navigator.
        composeRule.runOnUiThread {
            composeRule.activity.navigator.push(Screen.AlarmMore(alarmId = "missing"))
        }
        assertTrue(pumpUntil { present("Alarm options") })

        assertTrue("the actions still render", present("1 ${context.getString(R.string.alarm_more_edit)}"))
        // No subtitle means no time-shaped text anywhere on the menu: the title,
        // actions and hints contain no colon.
        composeRule.onAllNodes(hasText(":", substring = true)).assertCountEquals(0)
    }
}
