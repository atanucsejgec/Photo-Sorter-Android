package com.atanu.photosorter.ui

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

/** The places offered at the top of the picker: (name, folder), only those that exist. */
fun shortcuts(context: Context): List<Pair<String, File>> {
    val top = Environment.getExternalStorageDirectory()
    val wanted = mutableListOf(
        "Camera" to File(top, "DCIM/Camera"),
        "Pictures" to File(top, "Pictures"),
        "Screenshots" to File(top, "Pictures/Screenshots"),
        "Screenshots" to File(top, "DCIM/Screenshots"),
        "Download" to File(top, "Download"),
        "WhatsApp images" to File(top, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"),
        "WhatsApp video" to File(top, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video"),
        "Phone storage" to top,
    )
    val storage = context.getSystemService(StorageManager::class.java)
    for (volume in storage.storageVolumes) {
        val dir = volume.directory ?: continue
        if (dir != top) wanted.add((volume.getDescription(context) ?: "Card") to dir)
    }
    return wanted.filter { it.second.isDirectory }.distinctBy { it.first }
}

/** The folders in dir the picker lists: not hidden, and not the system's
 * Android folder (only Android/media can be read at all). */
private fun subfolders(dir: File): List<File> =
    (dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") } ?: emptyArray())
        .filter { !(it.name == "Android" && File(it, "data").exists()) }
        .sortedBy { it.name.lowercase() }

/**
 * Choose a folder: shortcuts, the path, the folders inside. Back goes up one
 * folder, and closes the picker from the folder it opened on.
 */
@Composable
fun FolderPicker(start: File, onPicked: (File) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val places = remember { shortcuts(context) }
    val first = remember { if (start.isDirectory) start else Environment.getExternalStorageDirectory() }
    var dir by remember { mutableStateOf(first) }
    val folders = remember(dir) { subfolders(dir) }
    val volumeTops = remember { places.map { it.second.path }.toSet() }

    BackHandler {
        val parent = dir.parentFile
        if (dir == first || parent == null || dir.path in volumeTops && dir != first && parent.listFiles() == null) onClose()
        else dir = parent
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Heading("Choose a folder")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((name, folder) in places) {
                AssistChip(onClick = { dir = folder }, label = { Text(name) })
            }
        }
        Text(dir.path, color = Colors.accent, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 6.dp))
        HorizontalDivider(color = Colors.borderSoft)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            dir.parentFile?.takeIf { it.listFiles() != null }?.let { parent ->
                item {
                    Text("‹  Up one folder", color = Colors.muted,
                        modifier = Modifier.fillMaxWidth().clickable { dir = parent }.padding(vertical = 14.dp))
                }
            }
            items(folders, key = { it.path }) { folder ->
                Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { dir = folder }.padding(vertical = 14.dp))
            }
            if (folders.isEmpty()) item { Muted("No folders in here.", Modifier.padding(vertical = 14.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Cancel", onClose, Modifier.weight(1f))
            PrimaryButton("Use this folder", { onPicked(dir) }, Modifier.weight(1.4f))
        }
    }
}
