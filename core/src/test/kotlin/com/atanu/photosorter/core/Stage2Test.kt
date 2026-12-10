package com.atanu.photosorter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime

private fun box(type: String, payload: ByteArray): ByteArray =
    ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size)
        .put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()

private fun udtaText(type: String, text: String): ByteArray {
    val raw = text.toByteArray()
    return box(type, ByteBuffer.allocate(4 + raw.size).putShort(raw.size.toShort()).putShort(0x15c7).put(raw).array())
}

private fun key(name: String) = box("mdta", name.toByteArray())
private fun item(index: Int, text: String): ByteArray {
    val data = box("data", ByteBuffer.allocate(8 + text.toByteArray().size).putInt(1).putInt(0).put(text.toByteArray()).array())
    return ByteBuffer.allocate(8 + data.size).putInt(8 + data.size).putInt(index).put(data).array()
}

/** A fake reader: camera and GPS by file name. */
class FakeInfo(
    val cameras: Map<String, Pair<String?, String?>> = emptyMap(),
    val gps: Map<String, Pair<Double, Double>> = emptyMap(),
    val unreadable: Set<String> = emptySet(),
) : PhotoInfoReader {
    override fun photoCamera(file: File) = cameras[file.name]
    override fun photoGps(file: File) = gps[file.name]
    override fun readable(file: File) = file.name !in unreadable
}

class Stage2Test {
    // ----- video tags -------------------------------------------------------

    @Test
    fun `tags from user data and from keys`() {
        val file = tempDir().touch("v.mp4", "")
        val keys = box("keys", ByteBuffer.allocate(8).putInt(0).putInt(2).array() +
            key("com.apple.quicktime.make") + key("com.apple.quicktime.location.ISO6709"))
        val ilst = box("ilst", item(1, "Apple") + item(2, "+22.5726+088.3639+010.000/"))
        val meta = box("meta", box("hdlr", ByteArray(24)) + keys + ilst)
        file.writeBytes(box("ftyp", ByteArray(8)) + box("mdat", ByteArray(64)) +
            box("moov", box("mvhd", ByteArray(20)) + box("udta", udtaText("©mod", "CPH2581") + udtaText("©xyz", "+10.5000+020.2500/")) + meta))
        assertEquals(mapOf("©mod" to "CPH2581", "©xyz" to "+10.5000+020.2500/", "com.apple.quicktime.make" to "Apple",
            "com.apple.quicktime.location.ISO6709" to "+22.5726+088.3639+010.000/"), mp4Tags(file))
        val info = FakeInfo()
        assertEquals("Apple" to "", cameraOf(file, info))
        assertEquals(10.5 to 20.25, gpsOf(file, info)) // ©xyz is tried first
    }

    @Test
    fun `iso style meta and junk files`() {
        val file = tempDir().touch("v.mp4", "")
        val keys = box("keys", ByteBuffer.allocate(8).putInt(0).putInt(2).array() +
            key("com.android.manufacturer") + key("com.android.model"))
        val meta = box("meta", ByteArray(4) + box("hdlr", ByteArray(24)) + keys + box("ilst", item(1, "OPPO") + item(2, "CPH2581 ")))
        file.writeBytes(box("moov", box("udta", meta + udtaText("©xyz", "junk"))))
        assertEquals("OPPO" to "CPH2581", cameraOf(file, FakeInfo()))
        assertNull(gpsOf(file, FakeInfo()))
        file.writeBytes("not a video".toByteArray())
        assertEquals(emptyMap<String, String>(), mp4Tags(file))
        file.writeBytes(box("moov", ByteArray(5)))
        assertEquals(emptyMap<String, String>(), mp4Tags(file))
        assertEquals(emptyMap<String, String>(), mp4Tags(File("/no/such/file.mp4")))
    }

    @Test
    fun `gps rules`() {
        assertEquals(22.5726 to 88.3639, iso6709("+22.5726+088.3639/"))
        assertEquals(-33.86 to -151.2, iso6709("-33.86-151.2+12/"))
        assertNull(iso6709("22.5+88.3"))
        val f = File("a.jpg")
        assertNull(gpsOf(f, FakeInfo(gps = mapOf("a.jpg" to (0.0 to 0.0)))))
        assertNull(gpsOf(f, FakeInfo(gps = mapOf("a.jpg" to (91.0 to 10.0)))))
        assertNull(gpsOf(f, FakeInfo(gps = mapOf("a.jpg" to (Double.NaN to 10.0)))))
        assertEquals(22.5 to 88.3, gpsOf(f, FakeInfo(gps = mapOf("a.jpg" to (22.5 to 88.3)))))
        assertNull(gpsOf(File("notes.txt"), FakeInfo()))
    }

    @Test
    fun `camera folders`() {
        assertEquals("OPPO CPH2581", cameraFolder("OPPO", "CPH2581"))
        assertEquals("Apple iPhone 12", cameraFolder("Apple", "Apple iPhone 12"))
        assertEquals("iPhone 12", cameraFolder("", " iPhone 12\u0000"))
        assertEquals("Canon", cameraFolder("Canon", ""))
        assertEquals("", cameraFolder("", ""))
        assertEquals("", cameraFolder("...", "::"))
        assertEquals("A_B X", cameraFolder("A/B", "X"))
        assertEquals("_Duplicates", cameraFolder("Duplicates", ""))
    }

    // ----- Type, Camera, Location -------------------------------------------

    @Test
    fun `sources`() {
        val info = FakeInfo(cameras = mapOf("IMG_1.jpg" to ("OPPO" to "X"), "shot.png" to (null to "Pixel"),
            "IMG-20250315-WA0001.jpg" to ("OPPO" to "X")), unreadable = setOf("broken.png"))
        fun s(name: String) = sourceOf(File(name), info)
        assertEquals(WHATSAPP, s("IMG-20250315-WA0001.jpg"))
        assertEquals(WHATSAPP, s("vid-20250315-wa0001.mp4"))
        assertEquals(WHATSAPP, s("WhatsApp Image 2025-03-15 at 10.15.00.jpeg"))
        assertEquals(SCREENSHOTS, s("Screen_Shot-2025.jpg"))
        assertEquals(VIDEOS, s("Screenshot_recording.mp4"))
        assertEquals(CAMERA_PHOTOS, s("IMG_1.jpg"))
        assertEquals(CAMERA_PHOTOS, s("shot.png"))
        assertEquals(SCREENSHOTS, s("plain.png"))
        assertEquals(OTHER, s("broken.png"))
        assertEquals(OTHER, s("plain.jpg"))
        assertEquals(OTHER, s("notes.txt"))
    }

    @Test
    fun `type camera and location plans`() {
        val root = tempDir()
        root.touch("camera photos/in.jpg")
        val files = listOf("a.jpg", "b.mp4", "camera photos/in.jpg", "c.png")
        val type = planType(root, files, mapOf("a.jpg" to CAMERA_PHOTOS, "b.mp4" to VIDEOS,
            "camera photos/in.jpg" to CAMERA_PHOTOS, "c.png" to SCREENSHOTS))
        assertEquals(listOf(Move("a.jpg", "camera photos/a.jpg"), Move("b.mp4", "Videos/b.mp4"),
            Move("c.png", "Screenshots/c.png")), type.moves)
        assertEquals(listOf("3 files → Camera Photos 1, Screenshots 1, Videos 1", "1 already in place"), type.summary)

        val camera = planCamera(root, listOf("a.jpg", "b.jpg", "c.jpg", "OPPO X/d.jpg"),
            mapOf("a.jpg" to "OPPO X", "b.jpg" to "", "c.jpg" to "Canon", "OPPO X/d.jpg" to "OPPO X"))
        assertEquals(listOf(Move("a.jpg", "OPPO X/a.jpg"), Move("c.jpg", "Canon/c.jpg")), camera.moves)
        assertEquals(listOf("2 files → 2 camera folders", "1 files have no camera info and stay where they are",
            "1 already in place"), camera.summary)

        val location = planLocation(root, listOf("a.jpg", "b.jpg", "c.jpg", "d.jpg"),
            mapOf("a.jpg" to ("India" to "Kolkata"), "b.jpg" to ("India" to ""), "c.jpg" to null, "d.jpg" to ("India" to "Agra")))
        assertEquals(listOf(Move("a.jpg", "India/Kolkata/a.jpg"), Move("b.jpg", "India/b.jpg"),
            Move("d.jpg", "India/Agra/d.jpg")), location.moves)
        assertEquals(listOf("3 files → 1 countries, 2 cities", "1 files have no location and stay where they are"),
            location.summary)
        assertEquals("", placeFolder("", "Kolkata"))
        assertEquals("India", placeFolder("India", "..."))
    }

    @Test
    fun `cities match the desktop`() {
        val cities = Cities.bundled()
        val expected = listOf(
            Triple(22.5726, 88.3639, Pair("India", "Kolkata")),
            Triple(28.6139, 77.209, Pair("India", "New Delhi")),
            Triple(48.8584, 2.2945, Pair("France", "Vanves")),
            Triple(40.7128, -74.006, Pair("United States", "New York City")),
            Triple(-33.8688, 151.2093, Pair("Australia", "Sydney")),
            Triple(35.6762, 139.6503, Pair("Japan", "Eifuku")),
            Triple(19.076, 72.8777, Pair("India", "Mumbai")),
            Triple(27.1751, 78.0421, Pair("India", "Agra")),
            Triple(0.5, 0.5, null),
            Triple(-80.0, 10.0, null),
            Triple(64.1466, -21.9426, Pair("Iceland", "Kópavogur")),
            Triple(-17.7134, 178.065, Pair("Fiji", "Ba")),
            Triple(1.3521, 103.8198, Pair("Singapore", "Hillcrest Park")),
            Triple(51.5007, -0.1246, Pair("United Kingdom", "London")),
            Triple(13.0827, 80.2707, Pair("India", "Chennai")),
            Triple(26.9124, 75.7873, Pair("India", "Jaipur")),
            Triple(15.2993, 74.124, Pair("India", "Sanvordem")),
            Triple(71.2906, -156.7886, Pair("United States", "Utqiagvik")),
            Triple(30.0, -40.0, null),
            Triple(-54.8019, -68.303, Pair("Argentina", "Ushuaia")),
            Triple(21.4225, 39.8262, Pair("Saudi Arabia", "Makkah")),
            Triple(11.6234, 92.7265, Pair("India", "Prothrapur")),
            Triple(34.0837, 74.7973, Pair("India", "Srinagar")),
            Triple(-0.2, 179.9, null),
            Triple(66.5, -179.5, Pair("Russian Federation", "Egvekinot")),
        )
        for ((lat, lon, place) in expected) assertEquals("$lat, $lon", place, cities.placeOf(lat, lon))
    }

    // ----- Extension and Date (all files) -----------------------------------

    @Test
    fun `extension folders`() {
        assertEquals("GZ", extensionFolder("archive.tar.gz"))
        assertEquals("APK", extensionFolder("app.apk"))
        assertEquals(NO_EXTENSION, extensionFolder("README"))
        assertEquals(NO_EXTENSION, extensionFolder(".env"))
        assertEquals(NO_EXTENSION, extensionFolder("a.b c"))
        assertEquals(NO_EXTENSION, extensionFolder("a.verylongextension"))
        assertEquals("_AUX", extensionFolder("thesis.aux"))
        assertEquals("_DUPLICATES", extensionFolder("x.duplicates"))
    }

    @Test
    fun `extension plan moves a file out of a folder's way`() {
        val root = tempDir()
        root.touch("PDF"); root.touch("a.pdf"); root.touch("apk/x.apk"); root.touch("b.APK"); root.touch("sub/c.txt")
        val all = scanAllFiles(root, true)
        assertEquals(listOf("PDF", "a.pdf", "apk/x.apk", "b.APK", "sub/c.txt"), all)
        val plan = planExtension(root, all)
        assertEquals(listOf(Move("PDF", "No extension/PDF"), Move("a.pdf", "PDF/a.pdf"), Move("b.APK", "apk/b.APK"),
            Move("sub/c.txt", "TXT/c.txt")), plan.moves)
        assertEquals(listOf("4 files → 4 folders", "1 already in place"), plan.summary)
        val runs = tempDir()
        val result = execute(root, plan, RunJournal.create(runs, root, "extension", true, 4))
        assertEquals(listOf("No extension/PDF", "PDF/a.pdf", "TXT/c.txt", "apk/b.APK", "apk/x.apk"), root.tree())
        undoRun(runs, result.runId)
        assertEquals(all, root.tree())
        assertTrue(File(root, "PDF").isFile)
    }

    @Test
    fun `extension plan leaves files whose folder name is taken`() {
        val root = tempDir()
        root.touch("No extension"); root.touch("README"); root.touch("a.txt")
        Files.createSymbolicLink(File(root, "TXT").toPath(), tempDir().toPath())
        val plan = planExtension(root, listOf("No extension", "README", "a.txt"))
        assertEquals(emptyList<Move>(), plan.moves)
        assertEquals(listOf("3 files stay: a file or link with their folder's name is in the way"), plan.summary)
    }

    @Test
    fun `clutter and unfinished downloads are not scanned`() {
        val root = tempDir()
        root.touch("a.zip"); root.touch("b.zip.crdownload"); root.touch("Thumbs.db"); root.touch(".hidden"); root.touch("Info Removed/x.jpg")
        assertEquals(listOf("a.zip"), scanAllFiles(root, true))
    }

    @Test
    fun `all dates plan`() {
        val root = tempDir()
        root.touch("2024"); root.touch("2025/03-March/in.txt")
        val mar5 = LocalDate.of(2025, 3, 5)
        val files = listOf("2025/03-March/in.txt", "a.txt", "b.txt", "c.pdf", "old.doc")
        val dates = mapOf("2025/03-March/in.txt" to LocalDate.of(2025, 3, 9), "a.txt" to mar5, "b.txt" to mar5,
            "c.pdf" to mar5, "old.doc" to LocalDate.of(2024, 1, 1))
        val plan = planAllDates(root, files, dates, noCreated = 2, noTaken = 1, unreadable = 1)
        assertEquals(listOf(Move("a.txt", "2025/03-March/05-03-2025/a.txt"), Move("b.txt", "2025/03-March/05-03-2025/b.txt"),
            Move("c.pdf", "2025/03-March/05-03-2025/c.pdf")), plan.moves)
        assertEquals(listOf("3 files → 1 month folders, 1 day folders", "1 already in place",
            "1 files stay: a file or link with their folder's name is in the way",
            "1 files could not be read (they stay)", "2 files had no created date: modified date used",
            "1 photos and videos had no taken date: file date used"), plan.summary)
        assertEquals("all_dates", plan.mode)
    }

    @Test
    fun `all dates never names a file as a folder it makes`() {
        val root = tempDir()
        val mar5 = LocalDate.of(2025, 3, 5)
        val files = listOf("05-03-2025", "a.txt", "b.txt", "x/05-03-2025")
        val plan = planAllDates(root, files, files.associateWith { mar5 })
        assertEquals("2025/03-March/05-03-2025/05-03-2025", plan.moves[0].dst)
        val loose = planAllDates(root, listOf("05-03-2025", "z/a.txt", "z/b.txt", "z/c.txt"),
            mapOf("05-03-2025" to LocalDate.of(2025, 3, 6), "z/a.txt" to mar5, "z/b.txt" to mar5, "z/c.txt" to mar5))
        assertEquals("2025/03-March/05-03-2025 (1)", loose.moves[0].dst)
    }

    @Test
    fun `all dates scan uses taken dates then file dates`() {
        val root = tempDir()
        root.touch("IMG_20250220_101530.jpg")
        val note = root.touch("note.txt")
        note.setLastModified(java.time.ZonedDateTime.of(2024, 6, 1, 12, 0, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        val holiday = root.touch("holiday.jpg")
        holiday.setLastModified(note.lastModified())
        val plan = prepareAllDatesPlan(root, false, DateSource.MODIFIED, { null })!!
        assertEquals(mapOf("IMG_20250220_101530.jpg" to "2025/02-February/IMG_20250220_101530.jpg",
            "holiday.jpg" to "2024/06-June/holiday.jpg", "note.txt" to "2024/06-June/note.txt"),
            plan.moves.associate { it.src to it.dst })
        assertEquals("1 photos and videos had no taken date: file date used", plan.summary.last())
        assertEquals(LocalDate.of(2024, 6, 1) to false, fileDate(note, DateSource.MODIFIED))
        assertNotNull(prepareAllDatesPlan(root, false, DateSource.CREATED, { null }))
        assertNull(prepareAllDatesPlan(root, false, DateSource.MODIFIED, { null }) { true })
    }

    // ----- Events -----------------------------------------------------------

    private fun at(day: Int, hour: Int) = LocalDateTime.of(2025, 2, day, hour, 0)

    @Test
    fun `events are runs with no long gap`() {
        val times = mapOf("a.jpg" to at(20, 10), "b.jpg" to at(20, 15), "c.jpg" to at(20, 21), "d.jpg" to at(21, 4),
            "e.jpg" to at(22, 10), "f.jpg" to null, "g.jpg" to at(25, 1), "h.jpg" to at(25, 2))
        val (events, leftOut) = groupEvents(times.keys.toList(), times, 6, 2)
        assertEquals(listOf(listOf("a.jpg", "b.jpg", "c.jpg"), listOf("g.jpg", "h.jpg")), events.map { it.files })
        assertEquals(3, leftOut)
        assertEquals(at(20, 10), events[0].start); assertEquals(at(20, 21), events[0].end)
        assertEquals(listOf("Event 20-02-2025", "Event 25-02-2025"), defaultEventNames(events))
    }

    @Test
    fun `merge split and names`() {
        val a = Event(listOf("a", "b", "c"), listOf(at(1, 1), at(1, 2), at(1, 9)))
        val b = Event(listOf("d"), listOf(at(1, 5)))
        assertEquals(listOf("a", "b", "d", "c"), mergeEvents(a, b).files)
        val (first, second) = splitEvent(a)
        assertEquals(listOf("a", "b") to listOf("c"), first.files to second.files)
        assertThrows(IllegalArgumentException::class.java) { splitEvent(b) }
        assertThrows(IllegalArgumentException::class.java) { splitEvent(Event(listOf("x", "y"), listOf(at(1, 1), at(1, 1)))) }
        assertEquals(listOf("Event 01-02-2025", "Event 01-02-2025 (2)"), defaultEventNames(listOf(first, second)))
        assertEquals("Puri trip", eventFolder(" Puri trip ", "Event 1"))
        assertEquals("Event 1", eventFolder(" ... ", "Event 1"))
    }

    @Test
    fun `events plan`() {
        val root = tempDir()
        val events = listOf(Event(listOf("a.jpg", "Puri/b.jpg"), listOf(at(1, 1), at(1, 2))),
            Event(listOf("c.jpg"), listOf(at(5, 1))), Event(listOf("d.jpg", "e.jpg"), listOf(at(9, 1), at(9, 2))))
        val plan = planEvents(root, events, listOf("Puri", "", "x"), setOf(2), 4)
        assertEquals(listOf(Move("a.jpg", "Puri/a.jpg"), Move("c.jpg", "Event 05-02-2025/c.jpg")), plan.moves)
        assertEquals(listOf("2 files → 2 event folders", "6 files stay where they are", "1 already in place"), plan.summary)
    }

    // ----- Preview ----------------------------------------------------------

    @Test
    fun `preview lists files in natural order without dealt-with folders`() {
        val root = tempDir()
        for (rel in listOf("IMG_10.jpg", "IMG_2.jpg", "b/x.txt", "a/y.pdf", "Not needed/z.jpg", "Kept/k.jpg", "notes.md"))
            root.touch(rel)
        assertEquals(listOf("IMG_2.jpg", "IMG_10.jpg", "notes.md", "a/y.pdf", "b/x.txt"),
            previewFiles(root, true, listOf(File(root, "Kept"), null, root, tempDir())))
        assertEquals(listOf("IMG_2.jpg", "IMG_10.jpg", "notes.md"), previewFiles(root, false, emptyList()))
        assertEquals(listOf(FileKind.IMAGE, FileKind.PDF, FileKind.VIDEO, FileKind.AUDIO, FileKind.TEXT, FileKind.OTHER),
            listOf("a.JPG", "a.pdf", "a.mp4", "a.mp3", "a.txt", "a.apk").map(::fileKind))
    }

    @Test
    fun `preview moves put backs and undo`() {
        val root = tempDir()
        val runs = File(tempDir(), ".PhotoSorter/runs")
        val outside = tempDir()
        root.touch("a.jpg", "A"); root.touch("b.jpg", "B"); root.touch("c.jpg", "C"); root.touch("Kept/a.jpg", "old")
        val session = PreviewSession(root, runs, false)
        assertEquals("Kept/a (1).jpg", session.move("a.jpg", File(root, "Kept")))
        assertEquals("Not needed/b.jpg", session.move("b.jpg", File(root, NOT_NEEDED)))
        assertEquals(File(outside.canonicalFile, "c.jpg").path, session.move("c.jpg", outside))
        assertEquals("Kept/a (1).jpg", session.move("Kept/a (1).jpg", File(root, "Kept"))) // already there
        assertEquals(1 to 2, session.counts())
        assertEquals(listOf("c.jpg"), outside.tree())

        assertEquals("c.jpg", session.putBack()) // from outside, back in
        assertEquals("b.jpg", session.putBack())
        assertFalse(File(root, NOT_NEEDED).list()!!.isNotEmpty())
        assertEquals(0 to 1, session.counts())
        assertEquals("Not needed/c.jpg", session.move("c.jpg", File(root, NOT_NEEDED)))
        val runId = session.finish()!!
        assertEquals(runId, session.finish())
        assertThrows(IllegalStateException::class.java) { session.putBack() }
        assertEquals(listOf("Kept/a (1).jpg", "Kept/a.jpg", "Not needed/c.jpg", "b.jpg"), root.tree())
        val info = loadAllRuns(runs).single()
        assertEquals(listOf("preview", STATUS_DONE, 6), listOf(info.mode, info.status, info.moved))

        val undone = undoRun(runs, runId)
        assertTrue(undone.failed.isEmpty())
        assertEquals(listOf("Kept/a.jpg", "a.jpg", "b.jpg", "c.jpg"), root.tree())
        assertEquals("A", File(root, "a.jpg").readText())
        assertEquals(emptyList<String>(), outside.tree())
        assertFalse(File(root, NOT_NEEDED).exists())
    }

    @Test
    fun `undo of a file left outside brings it back`() {
        val root = tempDir()
        val runs = File(tempDir(), ".PhotoSorter/runs")
        val outside = tempDir()
        root.touch("a.jpg")
        val session = PreviewSession(root, runs, false)
        session.move("a.jpg", outside)
        val runId = session.finish()!!
        undoRun(runs, runId)
        assertEquals(listOf("a.jpg"), root.tree())
    }

    @Test
    fun `preview refuses bad targets and reports missing files`() {
        val root = tempDir()
        val runs = File(tempDir(), ".PhotoSorter/runs")
        root.touch("a.jpg")
        val session = PreviewSession(root, runs, false)
        assertThrows(IllegalArgumentException::class.java) { session.move("a.jpg", runs) }
        assertThrows(IllegalArgumentException::class.java) { session.move("a.jpg", File(root, ".photosort/x")) }
        assertThrows(java.io.FileNotFoundException::class.java) { session.move("a.jpg", File(tempDir(), "gone")) }
        assertThrows(java.io.FileNotFoundException::class.java) { session.move("nope.jpg", File(root, "x")) }
        assertEquals(APP_FOLDER, targetProblem(root, runs.parentFile, runs))
        assertEquals("Slot is empty", targetProblem(root, null, runs))
        assertNull(targetProblem(root, File(root, "new folder"), runs))
        assertNull(session.finish()) // nothing moved: no run
        assertEquals(emptyList<RunInfo>(), loadAllRuns(runs))

        session.let { }
        val second = PreviewSession(root, runs, false)
        second.move("a.jpg", File(root, "x"))
        File(root, "x/a.jpg").delete()
        assertThrows(java.io.FileNotFoundException::class.java) { second.putBack() }
        assertNull(second.putBack())
    }
}
