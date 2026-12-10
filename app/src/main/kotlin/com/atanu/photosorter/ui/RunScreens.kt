package com.atanu.photosorter.ui

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.atanu.photosorter.job.JobState
import java.io.File

const val SAFE = "Nothing is deleted · Undo is always there"

/** Yes or no, with the safe answer on the left. */
@Composable
fun Ask(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, no: String = "Cancel",
        onDismiss: () -> Unit = onNo) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text(yes) } },
        dismissButton = { if (no.isNotEmpty()) TextButton(onClick = onNo) { Text(no) } },
        containerColor = Colors.panel,
    )
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(shape = PanelShape, border = PanelBorder, color = Colors.panel, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** Slow work under way: what, how far, and Cancel. Back does nothing. */
@Composable
fun ProgressScreen(state: JobState.Working, onCancel: () -> Unit, canCancel: Boolean) {
    BackHandler {}
    Column(Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically)) {
        Heading(if (state.stopping) "Stopping…" else state.text)
        if (state.total > 0) {
            LinearProgressIndicator(progress = { state.done.toFloat() / state.total },
                modifier = Modifier.fillMaxWidth(), color = Colors.accent, trackColor = Colors.raised)
            Muted("${state.done} / ${state.total}")
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Colors.accent, trackColor = Colors.raised)
        }
        Muted("You can leave the app or turn the screen off: this keeps going.")
        if (canCancel) QuietButton("Cancel", onCancel, enabled = !state.stopping)
    }
}

/** What a sort will move, before anything moves. */
@Composable
fun SummaryScreen(state: JobState.Summary, onBack: () -> Unit, onGo: () -> Unit) {
    val canGo = state.plan.moves.isNotEmpty()
    var showMoves by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading(state.heading)
        Muted(state.root.path)
        Panel {
            for (line in state.lines) Text(line)
            if (canGo) Muted(SAFE)
        }
        if (canGo) {
            TextButton(onClick = { showMoves = !showMoves }) {
                Text(if (showMoves) "Hide the moves" else "Show all moves")
            }
        }
        if (showMoves) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(state.plan.moves) { move ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(move.src)
                        Text("→ ${move.dst}", color = Colors.accent)
                    }
                    HorizontalDivider(color = Colors.borderSoft)
                }
            }
        } else {
            Column(Modifier.weight(1f)) {}
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Back", onBack, Modifier.weight(1f))
            PrimaryButton("Go", onGo, Modifier.weight(1.4f), enabled = canGo)
        }
    }
}

/** Open folder in the phone's own Files app; false if it can't. */
fun openFolder(context: Context, folder: File): Boolean {
    val top = Environment.getExternalStorageDirectory().path
    if (!folder.path.startsWith(top)) return false
    val rel = folder.path.removePrefix(top).trimStart('/')
    val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }
}

/** What the sort did, with Undo, Open folder and Home. Home is the main
 * button, never Undo, and Undo asks first. */
@Composable
fun DoneScreen(state: JobState.Done, onUndo: () -> Unit, onHome: () -> Unit) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    BackHandler(onBack = onHome)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading("Done")
        Panel {
            for (line in state.lines) Text(line)
            if (state.undoText.isNotEmpty()) {
                HorizontalDivider(color = Colors.borderSoft)
                Text(state.undoText)
            }
            if (note.isNotEmpty()) Muted(note)
        }
        Column(Modifier.weight(1f)) {}
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Undo", { asking = true }, Modifier.weight(1f), enabled = state.canUndo)
            QuietButton("Open folder", {
                note = if (openFolder(context, state.root)) "" else "Couldn't open the folder."
            }, Modifier.weight(1.3f))
        }
        PrimaryButton("Home", onHome, Modifier.fillMaxWidth())
    }
    if (asking) {
        Ask("Undo this sort?", "Put back the files this sort moved?", "Undo",
            onYes = { asking = false; onUndo() }, onNo = { asking = false })
    }
}
