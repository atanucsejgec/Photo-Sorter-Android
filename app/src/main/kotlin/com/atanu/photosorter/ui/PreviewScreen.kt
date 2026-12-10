package com.atanu.photosorter.ui

import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.atanu.photosorter.R
import com.atanu.photosorter.core.FileKind
import com.atanu.photosorter.core.NOT_NEEDED
import com.atanu.photosorter.core.PREVIEW_SLOTS
import com.atanu.photosorter.core.fileKind
import com.atanu.photosorter.core.targetProblem
import com.atanu.photosorter.job.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val VIEW_PX = 1440

/** A picture, fitted; pinch to zoom, drag to move it, double tap to reset. */
@Composable
private fun Picture(file: File) {
    val bitmap by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { thumbnail(file, VIEW_PX) }
    }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().clipToBounds()
        .pointerInput(file) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 8f)
                offset = if (scale == 1f) Offset.Zero else offset + pan
            }
        }
        .pointerInput(file) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) },
        contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) {
            Image(b.asImageBitmap(), null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                })
        } else {
            Muted("Loading…")
        }
    }
}

@Composable
private fun Video(file: File) {
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
        VideoView(context).apply {
            setMediaController(MediaController(context).also { it.setAnchorView(this) })
        }
    }, update = { view ->
        if (view.tag != file.path) {
            view.tag = file.path
            view.setVideoPath(file.path)
            view.setOnPreparedListener { it.isLooping = false; view.seekTo(1) }
        }
    }, onRelease = { it.stopPlayback() })
}

/** A file with no viewer: its icon and what it is. */
@Composable
private fun Plain(icon: Int, text: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), null, Modifier.size(64.dp), tint = Colors.muted)
        Muted(text)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Target(name: String, onTap: () -> Unit, onLongPress: (() -> Unit)? = null, strong: Boolean = false) {
    Surface(shape = RoundedCornerShape(10.dp), color = if (strong) Colors.accent else Colors.raised,
        contentColor = if (strong) Colors.bg else Colors.text,
        modifier = Modifier.combinedClickable(onClick = onTap, onLongClick = onLongPress)) {
        Text(name, Modifier.padding(horizontal = 16.dp, vertical = 14.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * One file at a time, filling the screen; a tap on a folder moves it there
 * at once. Every move is recorded, so the whole Preview can be undone later.
 */
@Composable
fun PreviewScreen(state: JobState.Preview, runsDir: File, folders: List<String>,
                  onFolders: (List<String>) -> Unit, onDone: () -> Unit) {
    val session = state.session
    val root = session.root
    val scope = rememberCoroutineScope()
    var files by remember(state) { mutableStateOf(state.files) }
    var index by remember(state) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var moves by remember(state) { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    BackHandler { if (adding) adding = false else onDone() }

    if (adding) {
        FolderPicker(root, onPicked = { picked ->
            val problem = targetProblem(root, picked, runsDir)
            if (problem != null) note = problem
            else if (picked.path !in folders) onFolders(folders + picked.path)
            adding = false
        }, onClose = { adding = false })
        return
    }

    fun moveTo(folder: File) {
        val rel = files.getOrNull(index) ?: return
        if (busy) return
        busy = true
        note = ""
        scope.launch {
            try {
                val dst = withContext(Dispatchers.IO) { session.move(rel, folder) }
                if (dst == rel) {
                    note = "Already in that folder."
                    index += 1
                } else {
                    files = files.toMutableList().also { it.removeAt(index) }
                    moves = session.moved.size
                }
            } catch (e: Exception) {
                note = e.message ?: "Couldn't move the file."
            }
            busy = false
        }
    }

    fun undoLast() {
        if (busy) return
        busy = true
        note = ""
        scope.launch {
            try {
                val back = withContext(Dispatchers.IO) { session.putBack() }
                if (back != null) {
                    files = files.toMutableList().also { it.add(index.coerceAtMost(it.size), back) }
                    index = index.coerceAtMost(files.size - 1)
                    note = "Put back."
                }
            } catch (e: Exception) {
                note = e.message ?: "Couldn't put the file back."
            }
            moves = session.moved.size
            busy = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        val rel = files.getOrNull(index)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rel?.substringAfterLast('/') ?: "All looked at", maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Muted(if (rel == null) "$moves moved" else "${index + 1} of ${files.size} · $moves moved")
            }
            TextButton(onClick = onDone) { Text("Done") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Colors.deep), contentAlignment = Alignment.Center) {
            if (rel == null) {
                Muted("That was the last file. Tap Done.")
            } else {
                val file = File(root, rel)
                when (fileKind(rel)) {
                    FileKind.IMAGE -> Picture(file)
                    FileKind.VIDEO -> Video(file)
                    FileKind.AUDIO -> Plain(R.drawable.ic_music, "Sound file")
                    FileKind.PDF, FileKind.TEXT -> Plain(R.drawable.ic_file_text, "Document")
                    FileKind.OTHER -> Plain(R.drawable.ic_file_type, "No preview for this kind of file")
                }
            }
        }
        if (note.isNotEmpty()) {
            Text(note, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                color = Colors.muted, textAlign = TextAlign.Center)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Target(NOT_NEEDED, { moveTo(File(root, NOT_NEEDED)) }, strong = true)
            for (path in folders) {
                Target(File(path).name, { moveTo(File(path)) }, onLongPress = { removing = path })
            }
            if (folders.size < PREVIEW_SLOTS) Target("+ Folder", { adding = true })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("Previous", { index -= 1; note = "" }, Modifier.weight(1f), enabled = index > 0 && !busy)
            QuietButton("Undo", ::undoLast, Modifier.weight(1f), enabled = moves > 0 && !busy)
            QuietButton("Skip", { index += 1; note = "" }, Modifier.weight(1f), enabled = rel != null && !busy)
        }
    }
    removing?.let { path ->
        Ask("Remove this folder from the row?", "$path\n\nThe folder and its files stay as they are.", "Remove",
            onYes = { onFolders(folders - path); removing = null }, onNo = { removing = null })
    }
}
