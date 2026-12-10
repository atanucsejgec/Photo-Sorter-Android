package com.atanu.photosorter.core

import java.io.File
import java.io.RandomAccessFile
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Work out the date a photo or video was taken.
 *
 * Order: the file's own metadata, then a date in its file name. The file's
 * modified date is never used: copying a file changes it.
 */

val METADATA_MIN: LocalDate = LocalDate.of(1990, 1, 1)
val FILENAME_MIN: LocalDate = LocalDate.of(2000, 1, 1)

private val MS_EPOCH = Regex("^(\\d{13})(?!\\d)")
// Lookahead so every start position is tried, not only non-overlapping ones.
private val YMD = Regex("(?<!\\d)(?=(\\d{4})[-_.]?(\\d{2})[-_.]?(\\d{2}))")
// HHMMSS straight after a date, with the same optional separators.
private val HMS = Regex("[-_.]?(\\d{2})[-_.]?(\\d{2})[-_.]?(\\d{2})")

private fun readFilename(name: String, today: LocalDate, zone: ZoneId): Pair<LocalDate, LocalDateTime?>? {
    MS_EPOCH.find(name)?.let { m ->
        val found = LocalDateTime.ofInstant(Instant.ofEpochMilli(m.groupValues[1].toLong()), zone)
        val day = found.toLocalDate()
        return if (day in FILENAME_MIN..today) day to found else null
    }
    for (m in YMD.findAll(name)) {
        val day = try {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        } catch (e: DateTimeException) {
            continue
        }
        if (day in FILENAME_MIN..today) {
            val time = HMS.matchAt(name, m.groups[3]!!.range.last + 1)?.let { t ->
                try {
                    day.atTime(t.groupValues[1].toInt(), t.groupValues[2].toInt(), t.groupValues[3].toInt())
                } catch (e: DateTimeException) {
                    null
                }
            }
            return day to time
        }
    }
    return null
}

/**
 * The date written in a file name, or null.
 *
 * A name starting with exactly 13 digits is milliseconds since 1970 (local
 * time); outside 2000-01-01..today it gives null. Otherwise the first
 * YYYY[-_.]?MM[-_.]?DD not preceded by a digit that is a real calendar date
 * within 2000-01-01..today is used.
 */
fun dateFromFilename(name: String, today: LocalDate = LocalDate.now(),
                     zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
    readFilename(name, today, zone)?.first

/** The date and time written in a file name, or null: the date
 * dateFromFilename finds needs a time (HHMMSS) straight after it. */
fun dateTimeFromFilename(name: String, today: LocalDate = LocalDate.now(),
                         zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? =
    readFilename(name, today, zone)?.second

/** Reads when a file was taken from its own metadata (EXIF, a video's
 * creation time), in local time; null if it says nothing readable. */
fun interface DateReader {
    fun metadataDate(file: File): LocalDateTime?
}

/** The metadata date if it is within 1990-01-01..tomorrow, else null. */
fun dateFromMetadata(file: File, reader: DateReader, today: LocalDate = LocalDate.now()): LocalDateTime? {
    val found = try {
        reader.metadataDate(file)
    } catch (e: Exception) {
        null
    } ?: return null
    return if (found.toLocalDate() in METADATA_MIN..today.plusDays(1)) found else null
}

/** When the file was taken, local: its metadata's, else the date and time in its name, else null. */
fun findDateTime(file: File, reader: DateReader, today: LocalDate = LocalDate.now()): LocalDateTime? =
    dateFromMetadata(file, reader, today) ?: dateTimeFromFilename(file.name, today)

/** The file's date: its metadata's, else the one in its name, else null. */
fun findDate(file: File, reader: DateReader, today: LocalDate = LocalDate.now()): LocalDate? =
    dateFromMetadata(file, reader, today)?.toLocalDate() ?: dateFromFilename(file.name, today)

// Seconds from 1904-01-01 (the MP4 epoch) to 1970-01-01.
private const val MP4_EPOCH_OFFSET = 2_082_844_800L

/**
 * When an MP4 or MOV video was made, from its moov/mvhd box, or null (not
 * such a file, no such box, or a time of zero). Only box headers are read,
 * by seeking; the video data is never touched.
 */
fun mvhdCreation(file: File): Instant? = try {
    RandomAccessFile(file, "r").use { f ->
        val moov = findBox(f, 0, f.length(), "moov") ?: return@use null
        val mvhd = findBox(f, moov.first, moov.second, "mvhd") ?: return@use null
        f.seek(mvhd.first)
        val version = f.readUnsignedByte()
        f.skipBytes(3)
        val seconds = if (version == 1) f.readLong() else f.readInt().toLong() and 0xFFFFFFFFL
        if (seconds <= 0) null else Instant.ofEpochSecond(seconds - MP4_EPOCH_OFFSET)
    }
} catch (e: Exception) {
    null
}

/** The payload (start, end) of the first box called name within start..end. */
private fun findBox(f: RandomAccessFile, start: Long, end: Long, name: String): Pair<Long, Long>? {
    var pos = start
    while (pos + 8 <= end) {
        f.seek(pos)
        var size = f.readInt().toLong() and 0xFFFFFFFFL
        val type = ByteArray(4).also { f.readFully(it) }.toString(Charsets.ISO_8859_1)
        var header = 8L
        if (size == 1L) {
            size = f.readLong()
            header = 16L
        } else if (size == 0L) {
            size = end - pos // runs to the end
        }
        if (size < header || pos + size > end) return null
        if (type == name) return (pos + header) to (pos + size)
        pos += size
    }
    return null
}
