package com.atanu.photosorter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.LocalDate

class DateModeTest {
    private val feb20 = LocalDate.of(2025, 2, 20)
    private val day = "2025/02-February/20-02-2025"

    private fun dsts(plan: Plan) = plan.moves.associate { it.src to it.dst }

    @Test
    fun `targets`() {
        assertEquals("No Date", dateTarget(null, 5))
        assertEquals("2025/02-February", dateTarget(feb20, 2))
        assertEquals(day, dateTarget(feb20, 3))
        assertEquals("2024/12-December/05-12-2024", dateTarget(LocalDate.of(2024, 12, 5), 9))
    }

    @Test
    fun `one or two files go loose in the month three get a day folder`() {
        val root = tempDir()
        val files = listOf("a.jpg", "b.jpg", "c.jpg", "d.mp4", "e.jpg", "f.jpg")
        val mar1 = LocalDate.of(2025, 3, 1)
        val dates = mapOf("a.jpg" to feb20, "b.jpg" to feb20, "c.jpg" to feb20, "d.mp4" to mar1,
            "e.jpg" to mar1, "f.jpg" to null)
        val plan = planDate(root, files, dates)
        assertEquals(mapOf("a.jpg" to "$day/a.jpg", "b.jpg" to "$day/b.jpg", "c.jpg" to "$day/c.jpg",
            "d.mp4" to "2025/03-March/d.mp4", "e.jpg" to "2025/03-March/e.jpg",
            "f.jpg" to "No Date/f.jpg"), dsts(plan))
        assertEquals(listOf("6 files → 2 month folders, 1 day folders, 1 No Date"), plan.summary)
        assertEquals("date", plan.mode)
    }

    @Test
    fun `files already in place stay`() {
        val root = tempDir()
        root.touch("2025/02-february/a.jpg"); root.touch("No Date/b.jpg"); root.touch("c.jpg")
        val files = listOf("2025/02-february/a.jpg", "No Date/b.jpg", "c.jpg")
        val plan = planDate(root, files, mapOf(files[0] to feb20, files[1] to null, files[2] to feb20))
        // The month folder is spelt as on disk.
        assertEquals(mapOf("c.jpg" to "2025/02-february/c.jpg"), dsts(plan))
        assertEquals(listOf("1 files → 1 month folders, 0 day folders, 0 No Date", "2 already in place"),
            plan.summary)
        assertEquals(2, plan.unchanged)
    }

    @Test
    fun `an existing day folder takes its day whatever the count`() {
        val root = tempDir()
        root.touch("2025/02-February/20-02-2025 Puri trip/old.jpg")
        root.touch("a.jpg")
        assertEquals("2025/02-February/20-02-2025 Puri trip", existingDayFolder(root, feb20))
        assertNull(existingDayFolder(root, LocalDate.of(2025, 2, 21)))
        val files = listOf("2025/02-February/20-02-2025 Puri trip/old.jpg", "a.jpg")
        val plan = planDate(root, files, files.associateWith { feb20 }, mapOf(feb20 to "Other name"))
        assertEquals(mapOf("a.jpg" to "2025/02-February/20-02-2025 Puri trip/a.jpg"), dsts(plan))
        assertEquals("1 files → 1 month folders, 1 day folders, 0 No Date", plan.summary[0])
        assertEquals("1 already in place", plan.summary[1])
    }

    @Test
    fun `a named busy day`() {
        val root = tempDir()
        val files = (1..3).map { "p$it.jpg" }
        val plan = planDate(root, files, files.associateWith { feb20 }, mapOf(feb20 to " Puri: trip. "))
        assertEquals("2025/02-February/20-02-2025 Puri_ trip/p1.jpg", plan.moves[0].dst)
        assertEquals(listOf("3 files → 1 month folders, 1 day folders, 0 No Date", "1 busy day named"),
            plan.summary)
        // A name that cleans to nothing leaves the day unnamed.
        assertEquals("$day/p1.jpg", planDate(root, files, files.associateWith { feb20 }, mapOf(feb20 to " . ")).moves[0].dst)
    }

    @Test
    fun `same names never clash`() {
        val root = tempDir()
        root.touch("No Date/x.jpg")
        val plan = planDate(root, listOf("a/x.jpg", "b/x.jpg"), mapOf("a/x.jpg" to null, "b/x.jpg" to null))
        assertEquals(mapOf("a/x.jpg" to "No Date/x (1).jpg", "b/x.jpg" to "No Date/x (2).jpg"), dsts(plan))
    }

    @Test
    fun `busy days need eleven photos and no folder yet`() {
        val root = tempDir()
        val busy = (1..11).map { "p%02d.jpg".format(it) } + "v.mp4"
        val mar1 = LocalDate.of(2025, 3, 1)
        val quiet = (1..10).map { "q%02d.jpg".format(it) } + listOf("q1.mp4", "q2.mp4")
        val files = (busy + quiet).sorted()
        val scan = DateScan(root, files, busy.associateWith { feb20 } + quiet.associateWith { mar1 })
        assertEquals(mapOf(feb20 to busy.sorted()), busyDays(scan))
        File(root, day).mkdirs()
        assertEquals(emptyMap<LocalDate, List<String>>(), busyDays(scan))
    }

    @Test
    fun `scan dates every file and can be cancelled`() {
        val root = tempDir()
        root.touch("IMG_20250220_101530.jpg"); root.touch("holiday.jpg"); root.touch("sub/x.jpg")
        val seen = ArrayList<Pair<Int, Int>>()
        val scan = prepareDateScan(root, false, { null }, { i, n -> seen.add(i to n) })!!
        assertEquals(listOf("IMG_20250220_101530.jpg", "holiday.jpg"), scan.files)
        assertEquals(feb20, scan.dates["IMG_20250220_101530.jpg"])
        assertNull(scan.dates["holiday.jpg"])
        assertEquals(listOf(1 to 2, 2 to 2), seen)
        assertNull(prepareDateScan(root, false, { null }) { true })
    }
}
