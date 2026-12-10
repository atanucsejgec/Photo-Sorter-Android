package com.atanu.photosorter.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.atanu.photosorter.core.Kind
import com.atanu.photosorter.core.kind
import com.atanu.photosorter.job.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy")
private const val COLLAGE = 12
private const val THUMB_PX = 256

/** A small upright picture of a photo, or null if it can't be read. */
fun thumbnail(file: File, px: Int = THUMB_PX): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    val turn = ExifInterface(file).rotationDegrees
    if (bitmap == null || turn == 0) bitmap
    else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
        Matrix().apply { postRotate(turn.toFloat()) }, true)
} catch (e: Throwable) { // also a picture too large for memory
    null
}

@Composable
fun Thumb(file: File) {
    val bitmap by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { thumbnail(file) }
    }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(Colors.raised)) {
        bitmap?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** Spread up to n items evenly over the whole list. */
private fun <T> spread(items: List<T>, n: Int): List<T> =
    if (items.size <= n) items else (0 until n).map { items[it * items.size / n] }

/**
 * One busy day at a time: some of its photos and a field for its name.
 * Skip leaves the day unnamed. Back goes to the day before, then Home.
 */
@Composable
fun BusyDaysScreen(state: JobState.BusyDays, onDone: (Map<LocalDate, String>) -> Unit, onHome: () -> Unit) {
    val days = remember(state) { state.days.keys.toList() }
    var index by remember(state) { mutableStateOf(0) }
    val names = remember(state) { mutableStateMapOf<LocalDate, String>() }
    val day = days[index]
    val files = state.days.getValue(day)
    val photos = remember(day) { spread(files.filter { kind(it) == Kind.PHOTO }, COLLAGE) }

    fun next(keep: Boolean) {
        if (!keep) names.remove(day)
        if (index + 1 < days.size) index += 1 else onDone(names.filterValues { it.isNotBlank() })
    }
    BackHandler { if (index > 0) index -= 1 else onHome() }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("Name this day?")
        Text("${day.format(DAY)} · ${files.size} files")
        Muted("Day ${index + 1} of ${days.size}. A name makes the folder \"${"%02d-%02d-%04d".format(
            day.dayOfMonth, day.monthValue, day.year)} name\".")
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(photos, key = { it }) { rel -> Thumb(File(state.scan.root, rel)) }
        }
        OutlinedTextField(
            value = names[day] ?: "",
            onValueChange = { names[day] = it.take(60) },
            label = { Text("Name (trip, wedding…)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { next(true) }),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Skip", { next(false) }, Modifier.weight(1f))
            PrimaryButton(if (index + 1 < days.size) "Next" else "Done", { next(true) }, Modifier.weight(1.4f))
        }
    }
}
