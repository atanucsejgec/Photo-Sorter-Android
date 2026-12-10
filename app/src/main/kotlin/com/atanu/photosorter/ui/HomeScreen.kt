package com.atanu.photosorter.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.atanu.photosorter.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.atanu.photosorter.core.scan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A way of sorting on Home: its key, name, one-line hint and icon. */
data class ModeTile(val key: String, val name: String, val hint: String, val icon: Int)

val TILES = listOf(
    ModeTile("date", "Date", "Year / month", R.drawable.ic_calendar),
    ModeTile("preview", "Preview", "Look at each file, move it", R.drawable.ic_eye),
    ModeTile("events", "Events", "Trips and days", R.drawable.ic_party_popper),
    ModeTile("location", "Location", "Country / city", R.drawable.ic_map_pin),
    ModeTile("camera", "Camera", "Per phone", R.drawable.ic_camera),
    ModeTile("type", "Type / source", "WhatsApp, screenshots", R.drawable.ic_message_circle),
    ModeTile("extension", "Extension", "APK, EXE, PDF…", R.drawable.ic_file_type),
    ModeTile("all_dates", "Date (all files)", "Any file, year / month", R.drawable.ic_calendar_clock),
)

private fun filesText(n: Int): String = if (n == 1) "1 photo or video" else "$n photos and videos"

/** Home: the folder, the subfolders switch, the count and the mode tiles. */
@Composable
fun HomeScreen(folder: File?, includeSubfolders: Boolean, onChooseFolder: () -> Unit,
               onSubfolders: (Boolean) -> Unit, onStart: (String) -> Unit) {
    var count by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(folder, includeSubfolders) {
        count = null
        if (folder != null && folder.isDirectory) {
            count = withContext(Dispatchers.IO) {
                try {
                    scan(folder, includeSubfolders).size
                } catch (e: Exception) {
                    null
                }
            }
        }
    }
    val ready = folder != null && folder.isDirectory

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading("Sort a folder")
        Surface(shape = PanelShape, border = PanelBorder, color = Colors.panel,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onChooseFolder)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (folder == null) {
                    Text("Choose a folder", fontWeight = FontWeight.SemiBold)
                    Muted("Tap to pick the folder with your photos")
                } else {
                    Text(folder.name, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Muted(folder.path)
                    Muted(when {
                        !folder.isDirectory -> "No such folder"
                        count == null -> "Counting…"
                        else -> filesText(count!!)
                    })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = includeSubfolders, onCheckedChange = onSubfolders)
            Text("Include subfolders")
        }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(TILES, key = { it.key }) { tile ->
                Surface(shape = PanelShape, border = PanelBorder, color = Colors.panel,
                    modifier = Modifier.fillMaxWidth().clickable(enabled = ready) { onStart(tile.key) }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(tile.icon), null, Modifier.size(24.dp),
                            tint = if (ready) Colors.accent else Colors.muted)
                        Text(tile.name, fontWeight = FontWeight.SemiBold,
                            color = if (ready) Colors.text else Colors.muted)
                        Muted(tile.hint)
                    }
                }
            }
        }
    }
}
