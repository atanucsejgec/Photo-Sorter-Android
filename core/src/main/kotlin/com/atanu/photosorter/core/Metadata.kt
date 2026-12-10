package com.atanu.photosorter.core

import java.io.File

/*
 * What a photo or video says about where it was taken, and with which camera.
 *
 * Videos are read here (mp4Tags); photos need the platform's EXIF reader,
 * which sits behind PhotoInfoReader. Anything unreadable, junk or out of
 * range gives null.
 */

/** Reads a photo's own info. Each may throw or give null for "nothing". */
interface PhotoInfoReader {
    /** EXIF Make and Model, raw; either may be null. */
    fun photoCamera(file: File): Pair<String?, String?>?

    /** EXIF GPS as signed degrees (latitude, longitude). */
    fun photoGps(file: File): Pair<Double, Double>?

    /** Whether the picture can be read at all (its size, at least). */
    fun readable(file: File): Boolean
}

// Video tags naming the camera, (make, model), in the order they are tried.
private val VIDEO_CAMERA_TAGS = listOf(
    "com.apple.quicktime.make" to "com.apple.quicktime.model",
    "com.android.manufacturer" to "com.android.model",
    "©mak" to "©mod",
)
private val VIDEO_LOCATION_TAGS = listOf("©xyz", "com.apple.quicktime.location.ISO6709")

// ISO 6709 in decimal degrees: ±DD.DDDD±DDD.DDDD, then altitude and/or "/".
private val ISO6709 = Regex("^([-+]\\d{2}(?:\\.\\d+)?)([-+]\\d{3}(?:\\.\\d+)?)(?=[-+/]|$)")

private fun strip(text: String?): String = text?.trim { it.isWhitespace() || it == '\u0000' } ?: ""

internal fun iso6709(text: String): Pair<Double, Double>? =
    ISO6709.find(strip(text))?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }

/**
 * (make, model) of the camera that took the file, or null. Each part is
 * stripped of whitespace and NULs and may be empty, but not both.
 */
fun cameraOf(file: File, reader: PhotoInfoReader): Pair<String, String>? = try {
    val found = when (kind(file.name)) {
        Kind.PHOTO -> reader.photoCamera(file)?.let { strip(it.first) to strip(it.second) }
        Kind.VIDEO -> {
            val tags = mp4Tags(file)
            VIDEO_CAMERA_TAGS.map { strip(tags[it.first]) to strip(tags[it.second]) }
                .firstOrNull { it.first.isNotEmpty() || it.second.isNotEmpty() }
        }
        null -> null
    }
    found?.takeIf { it.first.isNotEmpty() || it.second.isNotEmpty() }
} catch (e: Exception) {
    null
}

/**
 * (latitude, longitude) where the file was taken, in degrees, or null. Out
 * of range values, and exactly (0, 0) (what some phones store when they have
 * no fix), give null.
 */
fun gpsOf(file: File, reader: PhotoInfoReader): Pair<Double, Double>? {
    val found = try {
        when (kind(file.name)) {
            Kind.PHOTO -> reader.photoGps(file)
            Kind.VIDEO -> {
                val tags = mp4Tags(file)
                // The first tag that parses: a junk ©xyz doesn't hide Apple's key.
                VIDEO_LOCATION_TAGS.firstNotNullOfOrNull { tags[it]?.let(::iso6709) }
            }
            null -> null
        }
    } catch (e: Exception) {
        null
    } ?: return null
    val (lat, lon) = found
    if (!lat.isFinite() || !lon.isFinite()) return null
    if (Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat == 0.0 && lon == 0.0)) return null
    return found
}

/**
 * The folder for a camera's files: "<make> <model>", or the model alone when
 * it starts with the make ("Apple iPhone 12"), or whichever is given. With
 * neither, or no letter or digit in them, it is "" (no folder).
 */
fun cameraFolder(make: String, model: String): String {
    val mk = strip(make)
    val md = strip(model)
    val name = if (mk.isNotEmpty() && fold(md).startsWith(fold(mk))) md
    else listOf(mk, md).filter { it.isNotEmpty() }.joinToString(" ")
    if (name.none { it.isLetterOrDigit() }) return ""
    return fitName(safeName(name), FOLDER_NAME_MAX, FOLDER_NAME_MAX_BYTES)
}
