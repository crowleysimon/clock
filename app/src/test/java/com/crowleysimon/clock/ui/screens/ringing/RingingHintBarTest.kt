package com.crowleysimon.clock.ui.screens.ringing

import android.content.Context
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The ringing face is a full-screen activity of its own (it never goes through
 * ClockRoot), so it has to repeat the root's edge-to-edge contract: the HintBar
 * owns the bottom of the screen and spans the full width, and its options are a
 * passive legend — tappable, but never D-pad focus targets.
 *
 * Falsified by putting the bar back inside the padded column (the option sits
 * 24dp in from the left and 24dp above the bottom) or by dropping
 * `focusProperties` from HintBar (the focus request then lands).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RingingHintBarTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    @Inject
    lateinit var machine: ClockStateMachine

    @Inject
    lateinit var dao: AlarmDao

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun bringUpRingingFace() {
        runBlocking {
            dao.upsert(AlarmEntity("morning", 7, 30, "DAILY", true, 0, 0))
        }
        machine.ring("morning")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value?.id == "morning"
        }
        Robolectric.buildActivity(RingingActivity::class.java).setup()
        composeRule.waitUntilAtLeastOneExists(
            hasText(str(R.string.ringing_action_snooze)),
            timeoutMillis = 5_000,
        )
    }

    @Test
    fun theHintBarFillsTheWidthAndReachesTheBottom() {
        bringUpRingingFace()

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val option = composeRule.onNodeWithText(str(R.string.ringing_action_snooze))
            .getUnclippedBoundsInRoot()

        // The bar's own padding is 8dp horizontal and 4dp vertical, so the
        // option sits at the bar's edges; 24dp of column padding around the
        // whole face would push it to 32dp / 28dp.
        assertTrue(
            "the hint bar must span the full width (option left=${option.left})",
            option.left < 16.dp,
        )
        assertTrue(
            "the hint bar must reach the bottom of the screen " +
                "(gap=${root.bottom - option.bottom})",
            root.bottom - option.bottom < 8.dp,
        )
    }

    @Test
    fun theHintBarOptionsDoNotTakeFocus() {
        bringUpRingingFace()

        val snooze = composeRule.onNodeWithText(str(R.string.ringing_action_snooze))
        snooze.requestFocus()
        snooze.assertIsNotFocused()
    }
}
