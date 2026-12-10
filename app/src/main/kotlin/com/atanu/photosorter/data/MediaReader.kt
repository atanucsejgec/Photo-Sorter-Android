package com.atanu.photosorter.data

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.atanu.photosorter.core.Kind
import com.atanu.photosorter.job.MediaReaders
import com.atanu.photosorter.core.kind
import com.atanu.photosorter.core.mvhdCreation
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What a photo or video says about itself, read with the phone's own readers.
 *
 * Dates: photos from EXIF DateTimeOriginal, then DateTimeDigitized, then
 * DateTime (the first that parses); videos from the container's creation
 * time, which is UTC. Camera and place of photos come from EXIF; those of
 * videos are read in :core (mp4Tags).
 */
class MediaReader : MediaReaders {
    private val format = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    private val tags = listOf(
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_DATETIME,
    )

    override fun metadataDate(file: File): LocalDateTime? = when (kind(file.name)) {
        Kind.PHOTO -> {
            val exif = ExifInterface(file)
            tags.firstNotNullOfOrNull { tag ->
                exif.getAttribute(tag)?.trim('\u0000', ' ')?.let { text ->
                    try {
                        LocalDateTime.parse(text, format)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }
        Kind.VIDEO -> mvhdCreation(file)?.let { LocalDateTime.ofInstant(it, ZoneId.systemDefault()) }
        null -> null
    }

    override fun photoCamera(file: File): Pair<String?, String?>? {
        val exif = ExifInterface(file)
        return exif.getAttribute(ExifInterface.TAG_MAKE) to exif.getAttribute(ExifInterface.TAG_MODEL)
    }

    override fun photoGps(file: File): Pair<Double, Double>? =
        ExifInterface(file).latLong?.let { it[0] to it[1] }

    override fun readable(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }
}
