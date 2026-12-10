package com.atanu.photosorter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.nio.ByteBuffer

class DatesTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun `dates in file names`() {
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("IMG_20250220_101530.jpg", today))
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("IMG-20250220-WA0001.jpg", today))
        assertEquals(LocalDate.of(2024, 7, 17), dateFromFilename("IMG20240717213655.jpg", today))
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("Screenshot_2025-02-20-10-15-30.png", today))
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("2025.02.20 trip.jpg", today))
        assertNull(dateFromFilename("holiday.jpg", today))
        assertNull(dateFromFilename("IMG_20251340_000000.jpg", today)) // no such month or day
        assertNull(dateFromFilename("IMG_19990101.jpg", today)) // before 2000
        assertNull(dateFromFilename("IMG_20270101.jpg", today)) // after today
        assertEquals(today, dateFromFilename("IMG_20261208.jpg", today))
    }

    @Test
    fun `a later real date is found after a false start`() {
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("a20251399_20250220.jpg", today))
    }

    @Test
    fun `times in file names`() {
        assertEquals(LocalDateTime.of(2025, 2, 20, 10, 15, 30),
            dateTimeFromFilename("IMG_20250220_101530.jpg", today))
        assertEquals(LocalDateTime.of(2025, 2, 20, 10, 15, 30),
            dateTimeFromFilename("Screenshot_2025-02-20-10-15-30.png", today))
        assertNull(dateTimeFromFilename("IMG-20250220-WA0001.jpg", today))
        assertNull(dateTimeFromFilename("IMG_20250220_996060.jpg", today))
    }

    @Test
    fun `thirteen digits are milliseconds`() {
        val zone = ZoneId.of("UTC")
        val ms = Instant.parse("2025-02-20T10:15:30Z").toEpochMilli()
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("$ms.jpg", today, zone))
        assertEquals(LocalDateTime.of(2025, 2, 20, 10, 15, 30), dateTimeFromFilename("$ms.jpg", today, zone))
        assertNull(dateFromFilename("0000000000001.jpg", today, zone)) // 1970
        // Fourteen digits are not a millisecond time; they are read as a date.
        assertEquals(LocalDate.of(2025, 2, 20), dateFromFilename("20250220101530.jpg", today, zone))
    }

    @Test
    fun `metadata wins and is range checked`() {
        val file = File("IMG_20250220_101530.jpg")
        assertEquals(LocalDate.of(2024, 1, 2), findDate(file, { LocalDateTime.of(2024, 1, 2, 3, 4) }, today))
        assertEquals(LocalDate.of(2025, 2, 20), findDate(file, { null }, today))
        assertEquals(LocalDate.of(2025, 2, 20), findDate(file, { LocalDateTime.of(1980, 1, 1, 0, 0) }, today))
        assertEquals(LocalDate.of(2025, 2, 20), findDate(file, { LocalDateTime.of(2027, 1, 1, 0, 0) }, today))
        assertEquals(today.plusDays(1), findDate(file, { today.plusDays(1).atStartOfDay() }, today))
        assertEquals(LocalDate.of(2025, 2, 20), findDate(file, { throw IllegalStateException("bad") }, today))
        assertNull(findDate(File("holiday.jpg"), { null }, today))
    }

    private fun box(type: String, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size).put(type.toByteArray()).put(payload).array()

    @Test
    fun `mvhd creation time`() {
        val made = Instant.parse("2025-02-20T10:15:30Z")
        val seconds = made.epochSecond + 2_082_844_800L
        val mvhd0 = ByteBuffer.allocate(20).putInt(0).putInt(seconds.toInt()).array()
        val file = tempDir().touch("v.mp4", "")
        file.writeBytes(box("ftyp", ByteArray(8)) + box("mdat", ByteArray(100)) +
            box("moov", box("udta", ByteArray(4)) + box("mvhd", mvhd0)))
        assertEquals(made, mvhdCreation(file))

        val mvhd1 = ByteBuffer.allocate(28).putInt(1 shl 24).putLong(seconds).array()
        file.writeBytes(box("moov", box("mvhd", mvhd1)))
        assertEquals(made, mvhdCreation(file))

        file.writeBytes(box("moov", box("mvhd", ByteArray(20))))
        assertNull(mvhdCreation(file)) // a time of zero says nothing
        file.writeBytes("not a video at all".toByteArray())
        assertNull(mvhdCreation(file))
        file.writeBytes(box("moov", ByteArray(3)))
        assertNull(mvhdCreation(file))
    }
}
