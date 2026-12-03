package com.crowleysimon.clock.ui.screens.licences

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.Licenses
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader

/**
 * Read-only licences list (podcasts read-only pattern): one DpadList moves
 * itself so Up/Down scrolls (wrapping at the ends like every other list);
 * OK does nothing; empty `HintBar(emptyList())` keeps the bottom inset without
 * dock chrome.
 */
@Composable
fun LicencesScreen() {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val entries = remember { Licenses.entries }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.licences_title))
        DpadList(
            items = entries,
            keyOf = { it.groupPrefix },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = {},
            modifier = Modifier.weight(1f),
        ) { entry, focused ->
            FocusableRow(focused = focused, onClick = {}) {
                Text(
                    text = stringResource(entry.name),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = entry.licence,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        HintBar(emptyList())
    }
}
