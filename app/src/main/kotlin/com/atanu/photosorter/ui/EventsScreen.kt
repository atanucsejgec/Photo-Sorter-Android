package com.atanu.photosorter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.atanu.photosorter.core.Event
import com.atanu.photosorter.core.Kind
import com.atanu.photosorter.core.defaultEventNames
import com.atanu.photosorter.core.kind
import com.atanu.photosorter.core.mergeEvents
import com.atanu.photosorter.core.splitEvent
import com.atanu.photosorter.job.JobState
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val DAY_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private const val EVENT_THUMBS = 4

/** One event as the owner is shaping it. */
private data class Row(val event: Event, val name: String = "", val skipped: Boolean = false)

private fun span(start: LocalDateTime, end: LocalDateTime): String =
    if (start.toLocalDate() == end.toLocalDate()) "${start.format(DAY_TIME)} – ${end.format(TIME)}"
    else "${start.format(DAY_TIME)} – ${end.format(DAY_TIME)}"

/** Name, merge, split or skip each event; then on to the summary. */
@Composable
fun EventsScreen(state: JobState.Events, onContinue: (List<Event>, List<String>, Set<Int>) -> Unit,
                 onHome: () -> Unit) {
    var rows by remember(state) { mutableStateOf(state.events.map { Row(it) }) }
    var leaving by remember { mutableStateOf(false) }
    val defaults = defaultEventNames(rows.map { it.event })
    BackHandler { leaving = true }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("${rows.size} events found")
        Muted("Name each one, or leave the name as it is. ${state.leftOut} files are in no event and stay where they are.")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(rows) { i, row ->
                val e = row.event
                Panel {
                    Text("${e.files.size} files", fontWeight = FontWeight.SemiBold,
                        color = if (row.skipped) Colors.muted else Colors.text)
                    Muted(span(e.start, e.end))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val photos = e.files.filter { kind(it) == Kind.PHOTO }
                        val shown = if (photos.size <= EVENT_THUMBS) photos
                        else (0 until EVENT_THUMBS).map { photos[it * photos.size / EVENT_THUMBS] }
                        for (rel in shown) Box(Modifier.weight(1f)) { Thumb(File(state.root, rel)) }
                        repeat(EVENT_THUMBS - shown.size) { Box(Modifier.weight(1f)) {} }
                    }
                    if (row.skipped) {
                        Muted("Skipped: these files stay where they are.")
                    } else {
                        OutlinedTextField(
                            value = row.name,
                            onValueChange = { text -> rows = rows.toMutableList().also { it[i] = row.copy(name = text.take(60)) } },
                            placeholder = { Text(defaults[i]) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { rows = rows.toMutableList().also { it[i] = row.copy(skipped = !row.skipped) } }) {
                            Text(if (row.skipped) "Don't skip" else "Skip")
                        }
                        TextButton(enabled = i + 1 < rows.size, onClick = {
                            rows = rows.toMutableList().also {
                                val next = it.removeAt(i + 1)
                                it[i] = Row(mergeEvents(e, next.event), row.name.ifBlank { next.name })
                            }
                        }) { Text("Merge with next") }
                        TextButton(enabled = e.times.first() != e.times.last(), onClick = {
                            val (a, b) = splitEvent(e)
                            rows = rows.toMutableList().also {
                                it[i] = Row(a, row.name)
                                it.add(i + 1, Row(b))
                            }
                        }) { Text("Split") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Back", { leaving = true }, Modifier.weight(1f))
            PrimaryButton("Continue", {
                onContinue(rows.map { it.event }, rows.map { it.name },
                    rows.indices.filterTo(HashSet()) { rows[it].skipped })
            }, Modifier.weight(1.4f))
        }
    }
    if (leaving) {
        Ask("Leave the events?", "The names you typed are thrown away. Nothing has moved.", "Leave",
            onYes = { leaving = false; onHome() }, onNo = { leaving = false }, no = "Stay")
    }
}
