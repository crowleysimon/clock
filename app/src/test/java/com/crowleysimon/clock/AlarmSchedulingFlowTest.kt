package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.robots.AlarmsRobot
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.SettingsRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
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
    val app = ClockAppRobot(defaultSettleFrames = 1)

    private val alarms = AlarmsRobot(app)
    private val settings = SettingsRobot(app)

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var clock: Clock

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    /** A listed enabled ONCE row, including the day its next fire lands on. */
    private fun onceRow(hour: Int, minute: Int, position: Int = 1): String {
        val now = clock.instant().atZone(clock.zone)
        val day = if (now.toLocalTime().isBefore(LocalTime.of(hour, minute))) "Today" else "Tomorrow"
        return "$position %02d:%02d $day · %s ✓".format(hour, minute, app.string(R.string.repeat_once))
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

    /** Asserts the armed fire lands on exactly [hour]:[minute] and is still ahead. */
    private fun assertFiresAt(hour: Int, minute: Int, triggerAtTime: Long) {
        val whenAt = at(triggerAtTime)
        assertEquals("the armed fire's hour", hour, whenAt.hour)
        assertEquals("the armed fire's minute", minute, whenAt.minute)
        assertTrue("the armed fire is in the future, not $whenAt", triggerAtTime > clock.millis())
    }

    // -- fixtures --------------------------------------------------------------

    private fun seed(vararg entities: AlarmEntity) {
        alarms.openSeededTab(dao, *entities)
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
        alarms.toggleFocused()
        assertTrue(
            "OK on the focused row armed $id",
            app.pumpUntil { fireFor(id) != null },
        )
        app.settle(frames = 10)
    }

    /** Waits for the persisted `enabled` flag, which lands on the machine scope. */
    private fun awaitEnabled(id: String, enabled: Boolean) {
        assertTrue(
            "$id's enabled flag reached $enabled in real Room",
            app.pumpUntil { runBlocking { repository.findById(id)?.enabled } == enabled },
        )
    }

    // -- tests -----------------------------------------------------------------

    @Test
    fun savingANewAlarmThroughTheKeypadArmsARealAlarmManagerFire() {
        alarms.openTab()
        alarms.openNewEditor()

        assertTrue("the editor opened on the 07:00 default", alarms.showsEditorTime("07:00"))
        alarms.save()

        var id: String? = null
        assertTrue("saving persisted and armed exactly one alarm", app.pumpUntil {
            val saved = runBlocking { repository.snapshot() }.singleOrNull()
            id = saved?.id
            saved != null && fireFor(checkNotNull(saved.id)) != null
        })
        val savedId = checkNotNull(id)
        assertTrue("the saved alarm is listed", alarms.awaitRow(onceRow(7, 0)))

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
        alarms.openTab()
        alarms.openNewEditor()
        // Microwave entry: four digits, last two are the minutes.
        alarms.typeTime(0, 6, 4, 5)
        assertTrue("0645 reads as 06:45", alarms.showsEditorTime("06:45"))
        alarms.save()
        assertTrue(
            "the edited alarm must be persisted and armed",
            app.pumpUntil {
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
        alarms.openTab()
        alarms.openNewEditor()
        assertTrue("the first editor opened on the 07:00 default", alarms.awaitEditorTime("07:00"))

        // Type 0:05 over the seeded 07:00 (the first digit replaces the seed)
        // and move the repeat off Once, so a restored visit would show both.
        app.press(app.digitKey(0))
        app.press(app.digitKey(0))
        app.press(app.digitKey(5))
        assertTrue("005 reads as 0:05", alarms.showsEditorTime("0:05"))
        alarms.cycleRepeatNext() // Once → Daily
        assertTrue("the repeat moved to Daily", alarms.awaitRepeat("Daily"))

        alarms.save()
        assertTrue("the saved alarm is listed", alarms.awaitRow("1 00:05", substring = true))

        alarms.openNewEditor()
        assertTrue(
            "the second New alarm opens on the fresh 07:00 default, not the last visit's 0:05",
            alarms.awaitEditorTime("07:00"),
        )
        assertTrue("and the repeat is back to Once", alarms.showsRepeat("Once"))
        assertTrue("the previous digits are gone", !alarms.showsEditorTime("0:05"))

        // A pristine seed, not an empty or four-digit entry: the first digit
        // replaces 07:00 rather than being swallowed by the four-digit cap.
        app.press(app.digitKey(5))
        assertTrue("the first digit after reopening replaces the seed", alarms.showsEditorTime("0:05"))
    }

    @Test
    fun activityRecreationPreservesEditedAlarmTimeAndRepeat() {
        alarms.openTab()
        alarms.openNewEditor()
        assertTrue(alarms.awaitEditorTime("07:00"))

        alarms.typeTime(0, 6, 4, 5)
        assertTrue("0645 reads as 06:45", alarms.showsEditorTime("06:45"))
        alarms.cycleRepeatNext() // Once -> Daily
        assertTrue("repeat moved to Daily", alarms.awaitRepeat("Daily"))

        app.recreate()

        assertTrue("edited time 06:45 survived recreation", alarms.awaitEditorTime("06:45"))
        assertTrue("edited repeat Daily survived recreation", alarms.awaitRepeat("Daily"))
    }

    @Test
    fun togglingAnAlarmOffCancelsItsPendingFire() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        awaitEnabled(id, enabled = true)
        assertFiresAt(6, 0, fireFor(id)!!.triggerAtTime)

        alarms.toggleFocused() // off
        awaitEnabled(id, enabled = false)

        assertTrue(
            "a disabled alarm must leave nothing armed — this is the whole point of cancel",
            app.pumpUntil { fireFor(id) == null },
        )
        assertTrue("and nothing else was left behind", app.pumpUntil { scheduled().isEmpty() })
    }

    @Test
    fun togglingAnAlarmBackOnReArmsTheFireAtTheSameTime() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        val armedAt = fireFor(id)!!.triggerAtTime

        alarms.toggleFocused() // off
        awaitEnabled(id, enabled = false)
        assertTrue(app.pumpUntil { fireFor(id) == null })
        app.settle(frames = 10)
        alarms.toggleFocused() // on again
        awaitEnabled(id, enabled = true)

        assertTrue("re-enabling re-arms the fire", app.pumpUntil { fireFor(id) != null })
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
        alarms.toggleFocused()
        assertTrue("work got armed by the wholesale re-arm", app.pumpUntil { fireFor("work") != null })
        awaitEnabled("dawn", enabled = false)
        assertTrue("dawn's fire is gone", app.pumpUntil { fireFor("dawn") == null })

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.settle(frames = 10)
        alarms.toggleFocused() // turn work OFF
        awaitEnabled("work", enabled = false)
        assertTrue("work's fire is gone", app.pumpUntil { fireFor("work") == null })
        assertTrue("nothing is armed at all now", app.pumpUntil { scheduled().isEmpty() })
    }

    @Test
    fun editingAnAlarmsTimeReArmsThePendingFireAtTheNewTime() {
        val id = "morning"
        seed(alarm(id, 6, 0, enabled = false))
        armFocusedRow(id)
        assertFiresAt(6, 0, fireFor(id)!!.triggerAtTime)

        // `*` -> the alarm's More menu; row 1 is Edit.
        alarms.openMoreMenu()
        assertTrue("the More menu names the alarm", alarms.isMoreMenuOpen())
        alarms.openEditFromMore()
        assertTrue("the editor opened on the stored time", alarms.showsEditorTime("06:00"))

        alarms.typeTime(0, 9, 1, 5)
        assertTrue("0915 reads as 09:15", alarms.showsEditorTime("09:15"))
        alarms.save()

        assertTrue("the store kept the new time", app.pumpUntil { runBlocking { repository.findById(id) }?.hour == 9 })
        assertTrue(
            "the edited alarm is re-armed at the new time",
            app.pumpUntil {
                fireFor(id)?.triggerAtTime?.let { at(it).hour == 9 && at(it).minute == 15 } == true
            },
        )
        val rearmed = fireFor(id)
        assertNotNull("the edited alarm is armed again", rearmed)
        assertFiresAt(hour = 9, minute = 15, triggerAtTime = rearmed!!.triggerAtTime)
    }

    @Test
    fun cyclingTheRepeatToWeekendArmsTheNextWeekendRatherThanToday() {
        alarms.openTab()
        alarms.openNewEditor()
        // A new alarm starts ONCE; three Rights walk it to WEEKENDS.
        repeat(3) { alarms.cycleRepeatNext() }
        assertTrue("the repeat row reads Weekend", alarms.showsRepeat("Weekends"))
        alarms.save()
        app.settle(frames = 10)

        assertTrue("the weekend repeat reached real Room", app.pumpUntil {
            runBlocking { repository.snapshot().singleOrNull()?.repeat } == Repeat.WEEKENDS.name
        })
        val id = runBlocking { repository.snapshot().single().id }

        assertTrue(
            "a weekend alarm is armed",
            app.pumpUntil { fireFor(id) != null },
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

        alarms.openMoreMenu()
        alarms.requestDeleteFromMore()
        assertTrue("deleting asks first", alarms.isDeleteDialogShown())
        alarms.confirmDelete()

        assertTrue("the row is gone from real Room", app.pumpUntil { runBlocking { repository.findById(id) } == null })
        assertTrue("its pending fire is cancelled too", app.pumpUntil { fireFor(id) == null })
        assertTrue(app.pumpUntil { scheduled().isEmpty() })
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

        alarms.openMoreMenu()
        alarms.requestDeleteFromMore()
        assertTrue(alarms.isDeleteDialogShown())
        app.press(KeyEvent.KEYCODE_BACK)
        app.settle(frames = 10)
        assertTrue("the dialog closed", alarms.awaitDeleteDialogClosed())

        assertTrue("the alarm survives", app.pumpUntil { runBlocking { repository.findById(id) } != null })
        assertTrue("and so does its pending fire", app.pumpUntil { fireFor(id) != null })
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
        alarms.openTab()
        alarms.openNewEditor()

        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        app.settle(frames = 10)

        assertTrue("one held OK saves one alarm", app.pumpUntil { runBlocking { repository.count() } == 1 })
        assertTrue("and it is listed once", alarms.awaitRow(onceRow(7, 0)))
        // A second save would have left a second row and a second armed fire.
        assertEquals("exactly one alarm", 1, runBlocking { repository.count() })
        assertEquals("exactly one armed fire", 1, scheduled().size)
    }

    @Test
    fun aHeldOkOnAFocusedRowDoesNotToggleItBackOnAgain() {
        val id = "dawn"
        seed(alarm(id, 6, 0, enabled = false))

        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        app.settle(frames = 10)

        // The initial press turned it on; a second activation would have turned
        // it straight back off, so "still on" is what acts-once means here.
        awaitEnabled(id, enabled = true)
        assertEquals("a held OK acts exactly once", true, runBlocking { repository.findById(id)?.enabled })
        assertTrue("and the row shows its enabled mark", alarms.awaitRow("1 06:00 Daily ✓"))
    }

    @Test
    fun aHeldDigitShortcutTogglesOneRowAndLeavesTheRestAlone() {
        seed(alarm("dawn", 6, 0), alarm("work", 8, 0), alarm("noon", 12, 0))
        assertTrue("all three start ticked", app.pumpUntil { alarms.hasRow("1 06:00 Daily ✓") && alarms.hasRow("3 12:00 Daily ✓") })

        app.hold(app.digitKey(3), repeats = 3) // the 3 shortcut is row 3

        // Three repeats would toggle noon three times, landing it back on the
        // value it started with; "still off" is what acting-once looks like.
        awaitEnabled("noon", enabled = false)
        assertEquals("a held digit must not re-activate it", false, runBlocking { repository.findById("noon")?.enabled })
        assertTrue("only row 3 lost its tick", app.pumpUntil { alarms.hasRow("3 12:00 Daily") && !alarms.hasRow("3 12:00 Daily ✓") })
        assertTrue("row 1 keeps its tick", alarms.hasRow("1 06:00 Daily ✓"))
        assertTrue("row 2 keeps its tick", alarms.hasRow("2 08:00 Daily ✓"))
    }

    @Test
    fun aHeldCallOnTheAlarmsTabPushesOneEditorNotAStack() {
        seed(alarm("dawn", 6, 0))

        app.hold(KeyEvent.KEYCODE_CALL, repeats = 3)

        assertTrue("Call reached the dispatch override", alarms.awaitEditorTime("07:00"))
        // One clear and one pop per pushed editor: a repeated Call would have
        // stacked a second editor, and the list would not reappear.
        app.press(KeyEvent.KEYCODE_BACK) // clear the seeded 07:00
        app.press(KeyEvent.KEYCODE_BACK) // empty → pop
        assertTrue("a single Call left a single screen to pop", alarms.awaitRow("1 06:00 Daily ✓"))
        assertEquals("and it changed nothing in the store", 1, runBlocking { repository.count() })
    }

    @Test
    fun aHeldStarOnTheAlarmsTabOpensTheMoreMenuOnlyOnce() {
        seed(alarm("dawn", 6, 0))

        app.hold(KeyEvent.KEYCODE_STAR, repeats = 3)

        assertTrue("`*` opened the alarm's More menu", alarms.awaitMoreMenuOpen())
        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to the tab", alarms.awaitRow("1 06:00 Daily ✓"))
    }

    /**
     * A held `#` is inert on the Alarms tab (guidelines §1 records the slot as
     * unassigned). The Timers and Stopwatch tabs carry their own held-`#` tests
     * in `HeldKeyFlowTest`, so this one names the single tab it drives.
     */
    @Test
    fun aHeldPoundStaysInertOnTheAlarmsTab() {
        seed(alarm("dawn", 6, 0))

        app.hold(KeyEvent.KEYCODE_POUND, repeats = 3)

        // Clock has no player toggle, so `#` must do nothing at all — and stay
        // inert rather than escalating into navigation when held.
        assertTrue("still on the alarms tab", alarms.hasRow("1 06:00 Daily ✓"))
        assertTrue("nothing was pushed by it", !settings.isTitleShown())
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

        assertTrue("the ring is up", app.pumpUntil { machine.ringing.value != null })
        awaitEnabled("once-1", enabled = false)
        assertTrue(
            "and leaves nothing armed behind",
            app.pumpUntil { fireFor("once-1") == null },
        )
        assertTrue(app.pumpUntil { scheduled().isEmpty() })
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

        assertTrue(app.pumpUntil { machine.ringing.value != null })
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
        assertTrue(app.pumpUntil { machine.ringing.value != null })

        val snoozeMinutes = machine.snoozeMinutes.value
        val before = clock.millis()
        machine.snoozeRinging()

        assertTrue("the ring clears immediately", app.pumpUntil { machine.ringing.value == null })
        val target = before + snoozeMinutes * 60_000
        assertTrue(
            "the snooze lands a real pending fire at now + the snooze length",
            app.pumpUntil {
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
        alarms.openMoreMenu()
        assertTrue(alarms.awaitMoreMenuOpen())

        alarms.openEditFromMoreByDigit()
        assertTrue("digit 1 opened the editor", alarms.awaitEditorTime("06:00"))
        alarms.save()
        assertTrue(alarms.awaitMoreMenuOpen())

        alarms.requestDeleteByDigit()
        assertTrue("digit 2 opened the delete confirmation", alarms.awaitDeleteDialog())
        alarms.confirmDelete()

        assertTrue("the delete went through", app.pumpUntil { runBlocking { repository.findById(id) } == null })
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
        repeat(8) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        app.settle(frames = 10)
        assertTrue("row nine is numbered", alarms.hasRow("9 09:00 Daily ✓"))

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.settle(frames = 10)
        assertTrue("row ten carries no number", alarms.hasRow("10:00 Daily ✓"))

        alarms.toggleRowByDigit(9)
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
        alarms.openMoreMenu()
        assertTrue(alarms.awaitMoreMenuOpen())
        alarms.openEditFromMore()

        assertTrue("the stored time loaded", alarms.awaitEditorTime("06:30"))
        assertTrue("and the stored repeat, not the Once default", alarms.showsRepeat("Weekdays"))
    }

    @Test
    fun theEditorCyclesRepeatLeftAndWrapsAndTheHintTapCyclesToo() {
        val id = "roundtrip"
        seed(alarm(id, 7, 0, repeat = "ONCE"))
        alarms.openMoreMenu()
        assertTrue(alarms.awaitMoreMenuOpen())
        alarms.openEditFromMore()
        assertTrue(alarms.awaitEditorTime("07:00"))
        assertTrue("opens on the stored Once", alarms.showsRepeat("Once"))

        alarms.cycleRepeatPrevious()
        assertTrue("Left wraps Once to the last repeat", alarms.awaitRepeat("Weekends"))

        alarms.cycleRepeatNext()
        assertTrue("Right wraps Weekends back to Once", alarms.awaitRepeat("Once"))

        alarms.tapRepeatHint()
        assertTrue("the hint tap cycles once", alarms.awaitRepeat("Daily"))

        alarms.save()
        assertTrue(
            "the hint-tapped repeat persisted",
            app.pumpUntil { runBlocking { repository.findById(id)?.repeat } == "DAILY" },
        )
    }

    @Test
    fun starOnAnEmptyAlarmsTabStillPushesSettingsThroughTheRealDispatch() {
        alarms.openTab()
        assertTrue(alarms.awaitTab())

        app.press(KeyEvent.KEYCODE_STAR)

        assertTrue(
            "the tab override declined, so Home's default pushed Settings",
            settings.awaitTitleShown(),
        )
        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to the alarms tab", alarms.awaitTab())
    }

    @Test
    fun theAlarmEditorOwnsKeypadFocusOnTheRealScreen() {
        alarms.openTab()
        alarms.openNewEditor()
        assertTrue(alarms.awaitEditorTime("07:00"))

        // The editor column must be the focused node, or every digit would fall
        // through to the launcher behind it (the tier-3 test proves the same on
        // a host; this proves the real activity's tree).
        alarms.assertEditorOwnsKeypadFocus()
    }

    @Test
    fun anOutOfRangeAlarmDigitIsRejectedAndTheFaceStaysValid() {
        alarms.openTab()
        alarms.openNewEditor()
        assertTrue(alarms.awaitEditorTime("07:00"))
        alarms.clearSeed()

        listOf(2, 4, 0).forEach { app.press(app.digitKey(it)) }
        assertTrue("240 reads as 2:40", alarms.showsEditorTime("2:40"))

        app.press(app.digitKey(0)) // 2400 would be hour 24: rejected
        assertTrue("the face stays a valid time", alarms.showsEditorTime("2:40"))
        assertTrue("and never shows an invalid face", !alarms.showsEditorTime("0:00"))

        app.press(KeyEvent.KEYCODE_BACK) // the rejected key left the entry at three digits
        assertTrue("one Back drops to 0:24", alarms.showsEditorTime("0:24"))
        app.press(app.digitKey(5)) // a valid fourth digit still appends
        assertTrue("245 reads as 2:45", alarms.showsEditorTime("2:45"))
    }

    @Test
    fun theMoreMenuRendersItsHeaderAndNumberedActionsWithoutHintDock() {
        seed(alarm("morning", 7, 30))
        alarms.openMoreMenu()
        assertTrue(alarms.awaitMoreMenuOpen())

        assertTrue("the time subtitle identifies the alarm", alarms.showsMoreSubtitle("07:30"))
        assertTrue(alarms.hasEditAction())
        assertTrue(alarms.hasDeleteAction())
        alarms.assertHintBarAbsent()
    }

    @Test
    fun theMoreMenuForAnUnknownAlarmRendersWithoutATimeSubtitle() {
        // Navigator has no @Singleton scope, so an injected instance would be a
        // different object from the one the activity's tree observes; push on
        // the activity's own navigator.
        alarms.openMoreFor("missing")
        assertTrue(alarms.awaitMoreMenuOpen())

        assertTrue("the actions still render", alarms.hasEditAction())
        // No subtitle means no time-shaped text anywhere on the menu: the title,
        // actions and hints contain no colon.
        alarms.assertNoTimeSubtitle()
    }
}
