package com.atanu.photosorter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import com.atanu.photosorter.core.EVENT_GAP_HOURS_RANGE
import com.atanu.photosorter.core.EVENT_MIN_FILES_RANGE
import com.atanu.photosorter.data.Settings
import java.io.File

@Composable
fun SettingsScreen(runsDir: File, version: String, settings: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("Settings")
        Panel {
            Text("Events")
            Stepper("A new event starts after a gap of", settings.eventGapHours, "hours", EVENT_GAP_HOURS_RANGE) { v ->
                onChange { it.copy(eventGapHours = v) }
            }
            Stepper("An event needs at least", settings.eventMinFiles, "files", EVENT_MIN_FILES_RANGE) { v ->
                onChange { it.copy(eventMinFiles = v) }
            }
        }
        Panel {
            Text("Undo records")
            Muted(runsDir.path)
            Muted("Kept on the phone's storage, so Undo still works after the app is reinstalled.")
        }
        Panel {
            Text("Privacy")
            Muted("The app has no internet access. Nothing leaves the phone.")
        }
        Panel {
            Text("About")
            Muted("City names: GeoNames (geonames.org), CC BY 4.0. Icons: Lucide, ISC licence.")
        }
        Muted("Photo Sorter $version")
    }
}

/** A number with − and + beside it, kept within range. */
@Composable
private fun Stepper(label: String, value: Int, unit: String, range: IntRange, onValue: (Int) -> Unit) {
    Muted(label)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { onValue((value - 1).coerceIn(range)) }, enabled = value > range.first) { Text("−") }
        Text("$value $unit")
        TextButton(onClick = { onValue((value + 1).coerceIn(range)) }, enabled = value < range.last) { Text("+") }
    }
}
