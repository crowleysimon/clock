package com.crowleysimon.clock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

/**
 * A digit face with each colon-separated group's unit label centred beneath
 * that group: `1:23` reads its `m` under the `1` and its `s` under the `23`.
 * The digits stay one [Text] so the face keeps its end alignment, tabular
 * numerals and auto-sizing; the labels are placed against the measured group
 * spans instead of a single spaced row that drifts under the right-hand digits.
 */
@Composable
internal fun UnitLabelledDigits(
    display: String,
    units: List<String>,
    digitStyle: TextStyle,
    digitColor: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    autoSize: TextAutoSize? = null,
    softWrap: Boolean = true,
) {
    var geometry by remember { mutableStateOf<LabelGeometry?>(null) }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = display,
            style = digitStyle,
            textAlign = textAlign,
            color = digitColor,
            autoSize = autoSize,
            softWrap = softWrap,
            maxLines = 1,
            onTextLayout = { layout ->
                val next = labelGeometry(display, layout)
                if (next != geometry) geometry = next
            },
        )
        geometry?.takeIf { it.display == display }?.let { measured ->
            val width = with(LocalDensity.current) { measured.width.toDp() }
            Layout(
                modifier = Modifier.width(width),
                content = {
                    units.forEach { unit ->
                        Text(
                            text = unit,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            ) { measurables, constraints ->
                val placeables = measurables.map { it.measure(Constraints()) }
                val height = placeables.maxOfOrNull { it.height } ?: 0
                layout(constraints.maxWidth, height) {
                    placeables.forEachIndexed { index, placeable ->
                        val center = measured.centers[index]
                        placeable.placeRelative(
                            x = (center - placeable.width / 2f).roundToInt(),
                            y = 0,
                        )
                    }
                }
            }
        }
    }
}

private data class LabelGeometry(
    val display: String,
    val width: Int,
    val centers: List<Float>,
)

/** The horizontal centre of each colon-separated group in the laid-out digits. */
private fun labelGeometry(display: String, layout: TextLayoutResult): LabelGeometry {
    var start = 0
    val centers = display.split(':').map { group ->
        val left = layout.getHorizontalPosition(start, usePrimaryDirection = true)
        val right = layout.getHorizontalPosition(start + group.length, usePrimaryDirection = true)
        start += group.length + 1
        (left + right) / 2f
    }
    return LabelGeometry(display = display, width = layout.size.width, centers = centers)
}
