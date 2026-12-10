package com.atanu.photosorter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.atanu.photosorter.core.RunInfo
import com.atanu.photosorter.core.STATUS_CANCELLED
import com.atanu.photosorter.core.STATUS_DONE
import com.atanu.photosorter.core.STATUS_FAILED
import com.atanu.photosorter.core.forgetRun
import com.atanu.photosorter.core.loadAllRuns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")

private fun statusText(run: RunInfo): String = when {
    run.undone -> "Undone"
    run.status == STATUS_DONE -> "Done"
    run.status == STATUS_CANCELLED -> "Cancelled"
    run.status == STATUS_FAILED -> "Stopped by a problem"
    else -> "Interrupted"
}

/** Every sort, newest first, with Undo and Forget. */
@Composable
fun HistoryScreen(runsDir: File, changes: Int, message: String, onUndo: (String) -> Unit) {
    var runs by remember { mutableStateOf<List<RunInfo>>(emptyList()) }
    var reload by remember { mutableStateOf(0) }
    var undoing by remember { mutableStateOf<RunInfo?>(null) }
    var forgetting by remember { mutableStateOf<RunInfo?>(null) }
    LaunchedEffect(changes, reload) {
        runs = withContext(Dispatchers.IO) { loadAllRuns(runsDir) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("History")
        if (message.isNotEmpty()) Panel { Text(message) }
        if (runs.isEmpty()) Muted("No sorts yet.")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(runs, key = { it.runId }) { run ->
                Panel {
                    Text("${run.mode.replaceFirstChar { it.uppercase() }} · ${run.moved} files",
                        fontWeight = FontWeight.SemiBold)
                    Muted(run.started.atZone(ZoneId.systemDefault()).format(WHEN) + " · " + statusText(run))
                    Muted(run.root.path)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!run.undone) QuietButton("Undo", { undoing = run })
                        QuietButton("Forget", { forgetting = run })
                    }
                }
            }
        }
    }
    undoing?.let { run ->
        Ask("Undo this sort?", "Put back the ${run.moved} files this sort moved?", "Undo",
            onYes = { undoing = null; onUndo(run.runId) }, onNo = { undoing = null })
    }
    forgetting?.let { run ->
        Ask("Forget this sort?",
            if (run.undone) "Remove it from this list?"
            else "The files stay where they are, but this sort can no longer be undone.",
            "Forget",
            onYes = { forgetRun(runsDir, run.runId); forgetting = null; reload += 1 },
            onNo = { forgetting = null })
    }
}
