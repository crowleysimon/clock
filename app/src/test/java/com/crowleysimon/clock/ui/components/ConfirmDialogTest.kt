package com.crowleysimon.clock.ui.components

import androidx.compose.ui.input.key.Key
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.crowleysimon.clock.testing.robots.LegacyDialogHarness
import com.crowleysimon.clock.testing.robots.commonscreens.ConfirmDialogRobot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * `ConfirmDialog` rendered on its own (guidelines §6 tier 3).
 *
 * Harness note. An earlier version of this test used
 * `androidx.compose.ui.test.junit4.v2.createComposeRule` + `RobolectricTestRunner`,
 * where an M3 `AlertDialog`'s window never takes focus (zero focused nodes, an
 * explicit `RequestFocus` did not stick) and the key path looked device-only.
 * That was a property of the rule, not of Robolectric: with
 * `androidx.compose.ui.test.junit4.createComposeRule` + `AndroidJUnit4` — the
 * harness Browser's `ConfirmDialogTest` uses — the dialog's
 * `onPreviewKeyEvent` receives `performKeyInput`. Verified by mutation: wiring
 * the modifier to call `onConfirm()` on Call turns the Call test below red.
 *
 * What this test proves: the dialog renders its strings and wires each button to
 * its callback; Cancel holds initial focus and the D-pad moves focus to the
 * confirm button, where OK runs `onConfirm`; Call does not confirm or dismiss the
 * dialog (the production swallow is the contract in guidelines §4; this host
 * cannot observe consumption itself, only its absence of effect). The one part a
 * tier-3 host cannot show — that Call does not fall
 * through to the screen's global Call action *behind* the modal — stays on
 * `docs/device-checklist.md`.
 */
// `createComposeRule` (non-v2) is deprecated in favour of
// `junit4.v2.createComposeRule`, but the v2 rule is the one that does not
// deliver key input to the dialog's `onPreviewKeyEvent` (see the harness note
// above), so the deprecation is knowingly accepted until v2 can route keys.
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34]) // Robolectric runs at the app's minSdk (34), the oldest supported platform.
class ConfirmDialogTest {
    @get:Rule
    val harness = LegacyDialogHarness()
    private val dialog = ConfirmDialogRobot(harness)

    private var confirmed = 0
    private var dismissed = 0

    @Test
    fun rendersItsTextAndWiresBothButtonsToTheirCallbacks() {
        dialog.show(onConfirm = { confirmed++ }, onDismiss = { dismissed++ })
        dialog.assertContentIsDisplayed()

        dialog.clickConfirm()
        assertEquals("the confirm button runs onConfirm", 1, confirmed)
        assertEquals("and not onDismiss", 0, dismissed)

        dialog.clickCancel()
        assertEquals("the dismiss button runs onDismiss", 1, dismissed)
        assertEquals("and did not run onConfirm again", 1, confirmed)
    }

    @Test
    fun dpadMovesFocusBetweenTheButtonsAndOkActivatesTheFocusedOne() {
        dialog.show(onConfirm = { confirmed++ }, onDismiss = { dismissed++ })

        // Cancel holds initial focus, so a stray OK dismisses rather than
        // confirms. Falsified by making Cancel a non-focus target: the dialog
        // then cannot focus it. (Merely dropping the `focusRequester` does not
        // change that — M3 already focuses the dismiss button by default.)
        dialog.assertCancelIsFocused()
        dialog.pressOnCancel(Key.DirectionCenter)
        assertEquals("OK on the focused Cancel dismisses", 1, dismissed)
        assertEquals("and does not confirm", 0, confirmed)

        // Right moves focus to the confirm button; OK then runs onConfirm.
        dialog.pressOnCancel(Key.DirectionRight)
        dialog.assertConfirmIsFocused()

        dialog.pressOnConfirm(Key.DirectionCenter)
        assertEquals("OK on the focused confirm button runs onConfirm", 1, confirmed)
        assertEquals("and does not dismiss a second time", 1, dismissed)
    }

    /**
     * Call reaches the dialog's `onPreviewKeyEvent` but neither confirms nor
     * dismisses it; tier 3 cannot observe consumed-versus-ignored, so the
     * fall-through half of the contract stays on `docs/device-checklist.md`.
     */
    @Test
    fun callDoesNotConfirmOrDismissTheDialog() {
        dialog.show(onConfirm = { confirmed++ }, onDismiss = { dismissed++ })
        dialog.assertCancelIsFocused()

        dialog.pressOnCancel(Key.Call)
        dialog.waitForIdle()

        assertEquals("Call must not confirm the dialog", 0, confirmed)
        assertEquals("nor dismiss it", 0, dismissed)
        dialog.assertTitleIsDisplayed()
    }
}
