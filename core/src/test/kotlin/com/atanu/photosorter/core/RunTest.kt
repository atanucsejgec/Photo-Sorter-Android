package com.atanu.photosorter.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The journal, the executor and undo, together as a run uses them. */
class RunTest {
    private val runs = tempDir()
    private val root = tempDir()
    private val realRename = rename

    @After
    fun restore() {
        rename = realRename
    }

    private fun run(vararg moves: Pair<String, String>, mode: String = "date", at: File = root,
                    cancel: () -> Boolean = { false }): ExecResult {
        val plan = Plan(mode, moves.map { Move(it.first, it.second) }, emptyList())
        return execute(at, plan, RunJournal.create(runs, at, mode, false, moves.size), cancel = cancel)
    }

    // ----- journal --------------------------------------------------------

    @Test
    fun `a run is recorded`() {
        root.touch("a.jpg"); root.touch("b.jpg")
        val result = run("a.jpg" to "2025/a.jpg", "b.jpg" to "No Date/b.jpg")
        assertEquals(2, result.moved)
        assertEquals(listOf("2025/a.jpg", "No Date/b.jpg"), root.tree())
        assertEquals(listOf(JournalMove("a.jpg", "2025/a.jpg", true), JournalMove("b.jpg", "No Date/b.jpg", true)),
            loadMoves(runs, result.runId))
        assertEquals(listOf("2025", "No Date") to emptyList<String>(), loadDirs(runs, result.runId))
        val info = loadRuns(runs, root).single()
        assertEquals(listOf(result.runId, "date", STATUS_DONE, 2, false),
            listOf(info.runId, info.mode, info.status, info.moved, info.undone))
        assertEquals(root.absoluteFile, info.root)
        assertTrue(result.runId.matches(Regex("\\d{8}-\\d{6}-date")))
    }

    @Test
    fun `run ids never clash and runs are listed newest first`() {
        val a = RunJournal.create(runs, root, "date", false, 0)
        val b = RunJournal.create(runs, root, "date", false, 0)
        val other = RunJournal.create(runs, tempDir(), "date", false, 0)
        assertEquals(3, setOf(a.runId, b.runId, other.runId).size)
        assertEquals(listOf(b.runId, a.runId), loadRuns(runs, root).map { it.runId })
        assertEquals(3, loadAllRuns(runs).size)
        assertEquals(STATUS_RUNNING, loadRuns(runs, root)[0].status)
    }

    @Test
    fun `a broken last line is dropped and an unreadable record skipped`() {
        val j = RunJournal.create(runs, root, "date", false, 2)
        j.recordDone(j.recordIntent("a.jpg", "x/a.jpg"))
        j.recordMade("x/new.jpg", 12)
        File(runs, "${j.runId}.jsonl").appendText("{\"op\": \"mov")
        assertEquals(listOf(JournalMove("a.jpg", "x/a.jpg", true)), loadMoves(runs, j.runId))
        assertEquals(listOf("x/new.jpg" to 12L), loadMade(runs, j.runId))
        File(runs, "junk.json").writeText("not json")
        assertEquals(listOf(j.runId), loadAllRuns(runs).map { it.runId })
        forgetRun(runs, j.runId)
        assertEquals(emptyList<RunInfo>(), loadAllRuns(runs))
    }

    // ----- executor -------------------------------------------------------

    @Test
    fun `move file never overwrites`() {
        val a = root.touch("a.jpg", "one")
        val b = root.touch("b.jpg", "two")
        assertThrows(FileAlreadyExistsException::class.java) { moveFile(a, b) }
        assertEquals("one", a.readText()); assertEquals("two", b.readText())
    }

    @Test
    fun `a move across volumes copies checks and removes the source`() {
        rename = { _, _ -> throw AtomicMoveNotSupportedException("a", "b", "other volume") }
        val a = root.touch("a.jpg", "photo")
        File(root, "x").mkdirs()
        moveFile(a, File(root, "x/a.jpg"))
        assertEquals(listOf("x/a.jpg"), root.tree())
        assertEquals("photo", File(root, "x/a.jpg").readText())
    }

    @Test
    fun `a missing source is skipped`() {
        root.touch("a.jpg")
        val result = run("gone.jpg" to "x/gone.jpg", "a.jpg" to "x/a.jpg")
        assertEquals(1, result.moved)
        assertEquals(listOf("gone.jpg"), result.skipped)
        assertEquals(listOf("x/a.jpg"), root.tree())
    }

    @Test
    fun `a taken target gets a new name`() {
        root.touch("a.jpg", "new"); root.touch("x/A.JPG", "old")
        run("a.jpg" to "x/a.jpg")
        assertEquals(listOf("x/A.JPG", "x/a (1).jpg"), root.tree())
        assertEquals("old", File(root, "x/A.JPG").readText())
    }

    @Test
    fun `emptied folders go and others stay`() {
        root.touch("in/deep/a.jpg"); root.touch("in/keep/note.txt"); root.touch("solo/b.jpg")
        val result = run("in/deep/a.jpg" to "out/a.jpg", "solo/b.jpg" to "solo/day/b.jpg")
        assertFalse(File(root, "in/deep").exists())
        assertTrue(File(root, "in/keep").isDirectory)
        assertTrue(File(root, "solo/day").isDirectory) // a parent of a target is never removed
        assertEquals(listOf("in/deep"), loadDirs(runs, result.runId).second)
    }

    @Test
    fun `cancel stops before the next move`() {
        root.touch("a.jpg"); root.touch("b.jpg")
        var calls = 0
        val result = run("a.jpg" to "x/a.jpg", "b.jpg" to "x/b.jpg", cancel = { calls++ >= 1 })
        assertTrue(result.cancelled)
        assertEquals(1, result.moved)
        assertEquals(STATUS_CANCELLED, loadRuns(runs, root).single().status)
        assertEquals(listOf("b.jpg", "x/a.jpg"), root.tree())
    }

    @Test
    fun `a failing move marks the run failed and keeps what was done undoable`() {
        root.touch("a.jpg"); root.touch("b.jpg")
        var n = 0
        rename = { s, d -> if (n++ == 1) throw java.io.IOException("disk error") else realRename(s, d) }
        assertThrows(java.io.IOException::class.java) { run("a.jpg" to "x/a.jpg", "b.jpg" to "x/b.jpg") }
        rename = realRename
        val info = loadRuns(runs, root).single()
        assertEquals(STATUS_FAILED, info.status)
        undoRun(runs, info.runId)
        assertEquals(listOf("a.jpg", "b.jpg"), root.tree())
    }

    // ----- undo -----------------------------------------------------------

    @Test
    fun `undo puts everything back`() {
        root.touch("a.jpg", "A"); root.touch("sub/b.jpg", "B")
        val result = run("a.jpg" to "2025/02-February/a.jpg", "sub/b.jpg" to "No Date/b.jpg")
        val seen = ArrayList<Pair<Int, Int>>()
        val undone = undoRun(runs, result.runId) { i, n -> seen.add(i to n) }
        assertEquals(2, undone.restored)
        assertTrue(undone.missing.isEmpty() && undone.renamed.isEmpty() && undone.failed.isEmpty())
        assertEquals(listOf("a.jpg", "sub/b.jpg"), root.tree())
        assertFalse(File(root, "2025").exists())
        assertFalse(File(root, "No Date").exists())
        assertTrue(File(root, "sub").isDirectory) // removed by the run, made again
        assertTrue(loadRuns(runs, root).single().undone)
        assertEquals(listOf(1 to 2, 2 to 2), seen)
    }

    @Test
    fun `undoes a run that never finished`() {
        // The app was killed after one move and one intent: no finish, no done mark for the second.
        root.touch("a.jpg"); root.touch("b.jpg")
        val j = RunJournal.create(runs, root, "date", false, 2)
        makeParents(root, "x/a.jpg", j)
        j.recordDone(j.recordIntent("a.jpg", "x/a.jpg").also { moveFile(File(root, "a.jpg"), File(root, "x/a.jpg")) })
        j.recordIntent("b.jpg", "x/b.jpg")
        moveFile(File(root, "b.jpg"), File(root, "x/b.jpg")) // moved, never marked done
        assertEquals(STATUS_RUNNING, loadRuns(runs, root).single().status)
        assertEquals(2, undoRun(runs, j.runId).restored)
        assertEquals(listOf("a.jpg", "b.jpg"), root.tree())
        assertFalse(File(root, "x").exists())
    }

    @Test
    fun `undo trusts the disk over the done mark`() {
        root.touch("a.jpg")
        val j = RunJournal.create(runs, root, "date", false, 1)
        j.recordDone(j.recordIntent("a.jpg", "x/a.jpg")) // marked done, never moved
        j.finish(STATUS_DONE)
        val undone = undoRun(runs, j.runId)
        assertEquals(0, undone.restored)
        assertTrue(undone.missing.isEmpty())
        assertEquals(listOf("a.jpg"), root.tree())
    }

    @Test
    fun `a taken name gets a new name`() {
        root.touch("a.jpg", "mine")
        val result = run("a.jpg" to "x/a.jpg")
        root.touch("A.JPG", "a stranger's")
        val undone = undoRun(runs, result.runId)
        assertEquals(listOf("a.jpg" to "a (1).jpg"), undone.renamed)
        assertEquals("mine", File(root, "a (1).jpg").readText())
        assertEquals("a stranger's", File(root, "A.JPG").readText())
    }

    @Test
    fun `files moved or deleted since are reported and the rest go back`() {
        root.touch("a.jpg"); root.touch("b.jpg"); root.touch("c.jpg")
        val result = run("a.jpg" to "x/a.jpg", "b.jpg" to "x/b.jpg", "c.jpg" to "x/c.jpg")
        File(root, "x/a.jpg").delete()
        root.touch("x/stranger.txt")
        val undone = undoRun(runs, result.runId)
        assertEquals(2, undone.restored)
        assertEquals(listOf("a.jpg"), undone.missing)
        assertEquals(listOf("b.jpg", "c.jpg", "x/stranger.txt"), root.tree()) // x holds a stranger: it stays
    }

    @Test
    fun `a newer run that moved the same file blocks`() {
        root.touch("a.jpg")
        val first = run("a.jpg" to "x/a.jpg")
        Thread.sleep(5)
        val second = run("x/a.jpg" to "y/a.jpg", mode = "type")
        val blocked = assertThrows(UndoBlocked::class.java) { undoRun(runs, first.runId) }
        assertEquals(listOf(second.runId), blocked.blocking.map { it.runId })
        assertEquals(emptyList<RunInfo>(), blockingRuns(runs, second.runId)) // an older run blocks nothing
        undoRun(runs, second.runId)
        undoRun(runs, first.runId)
        assertEquals(listOf("a.jpg"), root.tree())
    }

    @Test
    fun `a newer run in a folder inside blocks too`() {
        root.touch("a.jpg")
        val first = run("a.jpg" to "x/a.jpg")
        Thread.sleep(5)
        val inner = run("a.jpg" to "deep/a.jpg", at = File(root, "x"))
        assertEquals(listOf(inner.runId), blockingRuns(runs, first.runId).map { it.runId })
        undoRun(runs, inner.runId)
        assertEquals(emptyList<RunInfo>(), blockingRuns(runs, first.runId))
    }

    @Test
    fun `undo twice or of an unknown run is refused`() {
        root.touch("a.jpg")
        val result = run("a.jpg" to "x/a.jpg")
        undoRun(runs, result.runId)
        assertThrows(IllegalArgumentException::class.java) { undoRun(runs, result.runId) }
        assertThrows(IllegalArgumentException::class.java) { undoRun(runs, "nope") }
    }

    @Test
    fun `a missing folder is refused and the run stays undoable`() {
        root.touch("a.jpg")
        val result = run("a.jpg" to "x/a.jpg")
        val away = File(root.parentFile, root.name + "-away")
        Files.move(root.toPath(), away.toPath())
        assertThrows(FolderMissing::class.java) { undoRun(runs, result.runId) }
        root.mkdirs() // an empty folder in its place (an empty mount point)
        assertThrows(FolderMissing::class.java) { undoRun(runs, result.runId) }
        assertEquals(emptyList<String>(), root.tree())
        root.delete()
        Files.move(away.toPath(), root.toPath(), StandardCopyOption.ATOMIC_MOVE)
        assertEquals(1, undoRun(runs, result.runId).restored)
    }

    @Test
    fun `a file that can't go back is left for a retry`() {
        root.touch("a.jpg"); root.touch("b.jpg")
        val result = run("a.jpg" to "x/a.jpg", "b.jpg" to "x/b.jpg")
        rename = { s, d -> if (s.name == "a.jpg") throw java.io.IOException("in use") else realRename(s, d) }
        val first = undoRun(runs, result.runId)
        assertEquals(1, first.restored)
        assertEquals(listOf("a.jpg"), first.failed.map { it.first })
        assertFalse(loadRuns(runs, root).single().undone)
        rename = realRename
        assertEquals(1, undoRun(runs, result.runId).restored)
        assertEquals(listOf("a.jpg", "b.jpg"), root.tree())
        assertTrue(loadRuns(runs, root).single().undone)
    }

    @Test
    fun `files the run made are removed only if unchanged`() {
        root.touch("a.jpg", "original")
        val j = RunJournal.create(runs, root, "compress", false, 1)
        makeParents(root, "Originals Before Compress/a.jpg", j)
        j.recordDone(j.recordIntent("a.jpg", "Originals Before Compress/a.jpg").also {
            moveFile(File(root, "a.jpg"), File(root, "Originals Before Compress/a.jpg"))
        })
        j.recordMade("a.jpg", 5)
        root.touch("a.jpg", "small")
        j.finish(STATUS_DONE)
        assertEquals(1, loadRuns(runs, root).single().moved)
        val undone = undoRun(runs, j.runId)
        assertEquals(listOf(1, 1), listOf(undone.removed, undone.restored))
        assertEquals("original", File(root, "a.jpg").readText())
        assertEquals(listOf("a.jpg"), root.tree())
    }

    @Test
    fun `a made file the owner changed stays and the original comes back beside it`() {
        root.touch("a.jpg", "original")
        val j = RunJournal.create(runs, root, "compress", false, 1)
        makeParents(root, "o/a.jpg", j)
        j.recordDone(j.recordIntent("a.jpg", "o/a.jpg").also { moveFile(File(root, "a.jpg"), File(root, "o/a.jpg")) })
        j.recordMade("a.jpg", 5)
        root.touch("a.jpg", "edited by the owner")
        j.finish(STATUS_DONE)
        val undone = undoRun(runs, j.runId)
        assertEquals(0, undone.removed)
        assertEquals(listOf("a.jpg" to "a (1).jpg"), undone.renamed)
        assertEquals("edited by the owner", File(root, "a.jpg").readText())
        assertEquals("original", File(root, "a (1).jpg").readText())
    }
}
