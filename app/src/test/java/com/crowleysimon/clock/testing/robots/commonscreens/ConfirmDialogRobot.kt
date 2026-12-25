package com.crowleysimon.clock.testing.robots.commonscreens

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.crowleysimon.clock.testing.robots.LegacyDialogHarness
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.family.ui.components.ConfirmDialog

/** The confirmation dialog's rendering, button actions, focus and keyboard contract. */
class ConfirmDialogRobot(
    driver: LegacyDialogHarness,
) : ScreenRobot<LegacyDialogHarness>(driver) {
    fun show(onConfirm: () -> Unit, onDismiss: () -> Unit) {
        driver.setContent {
            ConfirmDialog(
                title = TITLE,
                message = MESSAGE,
                confirmLabel = CONFIRM,
                cancelLabel = CANCEL,
                onConfirm = onConfirm,
                onDismiss = onDismiss,
            )
        }
        waitForIdle()
    }

    fun assertContentIsDisplayed() = driver.withCompose {
        onNodeWithText(TITLE).assertIsDisplayed()
        onNodeWithText(MESSAGE).assertIsDisplayed()
        onNodeWithText(CANCEL).assertIsDisplayed()
    }

    fun assertTitleIsDisplayed() = driver.withCompose {
        onNodeWithText(TITLE).assertIsDisplayed()
    }

    fun clickConfirm() = driver.withCompose {
        onNodeWithText(CONFIRM).performClick()
    }

    fun clickCancel() = driver.withCompose {
        onNodeWithText(CANCEL).performClick()
    }

    fun assertCancelIsFocused() = driver.withCompose {
        onNodeWithText(CANCEL).assertIsFocused()
    }

    fun assertConfirmIsFocused() = driver.withCompose {
        onNodeWithText(CONFIRM).assertIsFocused()
    }

    fun pressOnCancel(key: Key) = driver.withCompose {
        onNodeWithText(CANCEL).performKeyInput { pressKey(key) }
    }

    fun pressOnConfirm(key: Key) = driver.withCompose {
        onNodeWithText(CONFIRM).performKeyInput { pressKey(key) }
    }

    private companion object {
        const val TITLE = "Delete alarm"
        const val MESSAGE = "This cannot be undone."
        const val CONFIRM = "Delete"
        const val CANCEL = "Cancel"
    }
}
