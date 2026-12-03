package com.crowleysimon.clock.ui.screens.alarm

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Alarms tab rendered on its own: the leading "New alarm" row, the
 * numbered alarm rows with their repeat and enabled mark, the OK toggle (and
 * the OK Open on the new row), and the tab's Call/`*` key override (which
 * takes over the controller's Home defaults while composed).
 */
@RunWith(RobolectricTestRunner::class)
class AlarmTabScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = FakeAlarmDao()
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = testSettingsStore(context(), scope),
    )
    private val connection = ClockConnection(
        context = context(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private val navigator = Navigator()
    private val controller = AppController(navigator)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun setTabScreen() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    AlarmTabScreen(
                        connection = connection,
                        navigator = navigator,
                        controller = controller,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    private fun assertHint(key: String, label: String) {
        val keyNode = composeRule.onNodeWithText(key, useUnmergedTree = true).assertIsDisplayed()
        val labelNode = composeRule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        val keyBounds = keyNode.getBoundsInRoot()
        val labelBounds = labelNode.getBoundsInRoot()
        assertTrue(
            "'$key' and '$label' must share a hint row",
            labelBounds.top < keyBounds.bottom && keyBounds.top < labelBounds.bottom,
        )
        assertTrue("'$label' must sit next to '$key'", labelBounds.left > keyBounds.left)
    }

    private fun seed() {
        dao.rows.value = listOf(
            AlarmEntity(
                id = "morning",
                hour = 7,
                minute = 30,
                repeat = Repeat.DAILY.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
            AlarmEntity(
                id = "night",
                hour = 22,
                minute = 15,
                repeat = Repeat.ONCE.name,
                enabled = false,
                createdAt = 0L,
                updatedAt = 0L,
            ),
        )
    }

    @Test
    fun `rows are numbered and only enabled ones carry the tick`() {
        seed()
        setTabScreen()

        composeRule.onNodeWithTag("alarms-tab").assertExists()
        // The enabled mark is what tells the user the alarm will actually ring.
        composeRule.onNodeWithText("1 07:30 Daily ✓").assertIsDisplayed()
        composeRule.onNodeWithText("2 22:15 Today · Once").assertIsDisplayed()
        composeRule.onNodeWithText("2 22:15 Today · Once ✓").assertDoesNotExist()
    }

    @Test
    fun oneShotRowsShowTodayAndTomorrow() {
        clock.nowMillis = ZonedDateTime.of(2026, 10, 17, 8, 40, 0, 0, ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        dao.rows.value = listOf(
            AlarmEntity(
                id = "daily",
                hour = 7,
                minute = 0,
                repeat = Repeat.DAILY.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
            AlarmEntity(
                id = "missed",
                hour = 7,
                minute = 0,
                repeat = Repeat.ONCE.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
            AlarmEntity(
                id = "soon",
                hour = 8,
                minute = 45,
                repeat = Repeat.ONCE.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
        )
        setTabScreen()

        // The day belongs only to one-shot rows: Daily keeps its familiar
        // time-and-repeat face, while the two Once rows say which day their
        // tick refers to.
        composeRule.onNodeWithText("1 07:00 Daily ✓").assertIsDisplayed()
        composeRule.onNodeWithText("2 07:00 Tomorrow · Once ✓").assertIsDisplayed()
        composeRule.onNodeWithText("3 08:45 Today · Once ✓").assertIsDisplayed()
    }

    @Test
    fun `an empty tab leads with the New alarm row and shows only non-obvious hints`() {
        setTabScreen()

        // The Timers tab's affordance, mirrored: the add row is the list.
        composeRule.onNodeWithText(str(R.string.alarm_new_row)).assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("◀▶").assertDoesNotExist()
        // The Call hint is still in the bar, so the row and its hint agree on
        // how the user adds an alarm. It must be *visible*: this bar used to be
        // laid out at zero height when the empty state filled the column, and
        // assertExists() alone would not have noticed.
        composeRule.onNodeWithText(str(R.string.hint_new_alarm)).assertIsDisplayed()
    }

    @Test
    fun `the New alarm row leads the list without renumbering the alarms`() {
        seed()
        setTabScreen()

        composeRule.onNodeWithText(str(R.string.alarm_new_row)).assertIsDisplayed()
        // The digits and the printed numbers both still belong to the alarms.
        composeRule.onNodeWithText("1 07:30 Daily ✓").assertIsDisplayed()
        composeRule.onNodeWithText("2 22:15 Today · Once").assertIsDisplayed()
    }

    @Test
    fun `the tab opens on the first alarm so OK still toggles immediately`() {
        seed()
        setTabScreen()

        press(Key.DirectionCenter) // no Down first: the first alarm holds focus

        composeRule.waitUntilAtLeastOneExists(hasText("1 07:30 Daily", substring = true), timeoutMillis = 5_000)
        assertFalse(
            "OK toggles the first alarm, not the New alarm row",
            dao.rows.value.single { it.id == "morning" }.enabled,
        )
        composeRule.runOnIdle {
            assertFalse(
                "the tab did not open the editor behind the user's back",
                navigator.current == Screen.AlarmEdit(alarmId = null),
            )
        }
    }

    @Test
    fun `OK on the New alarm row pushes the editor`() {
        seed()
        setTabScreen()

        press(Key.DirectionUp) // the leading New alarm row
        composeRule.onNodeWithText(str(R.string.alarm_new_row)).assertIsDisplayed()
        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.AlarmEdit(alarmId = null), navigator.current) }
    }

    @Test
    fun `digit 1 still reaches the first alarm with the New alarm row in front`() {
        seed()
        setTabScreen()

        press(Key.One)

        composeRule.waitUntilAtLeastOneExists(hasText("1 07:30 Daily", substring = true), timeoutMillis = 5_000)
        assertFalse(
            "digit 1 must reach alarm 1, not the unnumbered row above it",
            dao.rows.value.single { it.id == "morning" }.enabled,
        )
        composeRule.runOnIdle {
            assertFalse(
                "nor activate it",
                navigator.current == Screen.AlarmEdit(alarmId = null),
            )
        }
    }

    @Test
    fun `the Star hint follows the focused row`() {
        seed()
        setTabScreen()

        // On an alarm row: `*` opens More; OK is self-evident and omitted.
        assertHint("*", str(R.string.hint_more))
        composeRule.onNodeWithText("OK").assertDoesNotExist()

        press(Key.DirectionUp) // the New alarm row

        assertHint("*", str(R.string.hint_settings))
    }

    @Test
    fun `Star on the New alarm row falls through to Settings`() {
        seed()
        setTabScreen()

        press(Key.DirectionUp) // the New alarm row: no alarm to open More for

        assertHint("*", str(R.string.hint_settings))
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.runOnIdle { assertEquals(Screen.Settings, navigator.current) }
    }

    @Test
    fun seededTabAdvertisesStarAsMore() {
        seed()
        setTabScreen()

        assertHint("*", "More")
    }

    @Test
    fun emptyTabAdvertisesStarAsSettings() {
        setTabScreen()

        assertHint("*", str(R.string.hint_settings))
    }

    @Test
    fun `OK on the focused row toggles that alarm in the store`() {
        seed()
        setTabScreen()

        press(Key.DirectionCenter) // row 1 (07:30, enabled) → off

        composeRule.waitUntilAtLeastOneExists(hasText("1 07:30 Daily", substring = true), timeoutMillis = 5_000)
        val morning = dao.rows.value.single { it.id == "morning" }
        assertFalse("OK toggles the focused alarm off", morning.enabled)
        // The other row must not have moved with it.
        assertFalse(dao.rows.value.single { it.id == "night" }.enabled)
        composeRule.onNodeWithText("1 07:30 Daily ✓").assertDoesNotExist()
    }

    @Test
    fun `Call opens a new alarm instead of the controller's timer entry`() {
        seed()
        setTabScreen()

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }

        // The tab's override wins over Home's Call → timer entry default.
        composeRule.runOnIdle { assertEquals(Screen.AlarmEdit(alarmId = null), navigator.current) }
    }

    @Test
    fun `Star on the focused row opens that alarm's More menu`() {
        seed()
        setTabScreen()

        press(Key.DirectionDown) // focus the second row
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }

        composeRule.runOnIdle { assertEquals(Screen.AlarmMore(alarmId = "night"), navigator.current) }
    }

    @Test
    fun `Star on an empty tab falls through to the controller's Settings default`() {
        setTabScreen()

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }

        composeRule.runOnIdle { assertEquals(Screen.Settings, navigator.current) }
    }

    /**
     * Home hands this tab `Modifier.weight(1f)`, so the tab must pass it to
     * its root: that is what fills the slot above its own HintBar. Swallowing
     * the modifier leaves the parent Column without a weighted child,
     * squeezing the following composable to zero height and floating the bar
     * above dead space (the Settings 20eae2d defect class, Qin F22Pro
     * 2026-10-04). Rendering the empty tab keeps the content short, the case
     * where a floating bar is visible; `assertIsDisplayed` catches the
     * swallowed-weight mutation, because a zero-height marker still reports
     * `gap == 0`.
     */
    @Test
    fun theContentFillsItsWeightedSlotSoAFollowingBarPinsToTheBottom() {
        composeRule.setContent {
            ClockTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    AlarmTabScreen(
                        connection = connection,
                        navigator = navigator,
                        controller = controller,
                        modifier = Modifier.weight(1f),
                    )
                    Text("bar", modifier = Modifier.testTag("bar"))
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.alarm_new_row)), timeoutMillis = 5_000)

        composeRule.onNodeWithTag("bar").assertIsDisplayed()
        val gap = composeRule.onRoot().getBoundsInRoot().bottom -
            composeRule.onNodeWithTag("bar").getBoundsInRoot().bottom
        assertTrue("the bar must pin to the root bottom (gap=$gap)", gap < 8.dp)
    }
}
