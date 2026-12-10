package com.atanu.photosorter.core

import java.io.File
import java.io.IOException

/*
 * Undo a run: put every file it moved back where it was.
 *
 * Undo trusts the disk, never the done marks: a done mark can exist while the
 * file never left its source (the phone died), and a move with no done mark
 * can have its file at the source, the target, or both (a copy across volumes
 * whose source could not be removed). Every recorded move is therefore
 * checked against the disk. Nothing is ever overwritten or deleted; when the
 * original place is taken, even by a name differing only in case, the file
 * comes back as "name (1).ext" beside it.
 *
 * The one file undo removes is a file the run itself made (a compressed
 * photo, a copy without info), and only while it still has the size the run
 * recorded: one the owner has changed since stays.
 */

/** A newer run, not yet undone, moved files this run put in place. */
class UndoBlocked(val blocking: List<RunInfo>) :
    Exception("Undo these runs first: ${blocking.joinToString { it.runId }}")

/** The sorted folder is not there (an SD card taken out), or holds none of
 * the run's files. Nothing was undone; the run stays undoable. */
class FolderMissing(val root: File) : Exception("The folder is not there: $root")

data class UndoResult(
    var restored: Int = 0,
    val missing: MutableList<String> = ArrayList(), // srcs whose file is gone
    val renamed: MutableList<Pair<String, String>> = ArrayList(), // (src, put back as)
    // (src, why) of files that could not be moved back this time; when any,
    // the run is left not undone so undo can be tried again.
    val failed: MutableList<Pair<String, String>> = ArrayList(),
    var removed: Int = 0, // files the run made, removed again
)

/** path as places are compared: absolute, without regard to case. */
private fun key(path: File): String = path.absoluteFile.normalize().path.lowercase()

private fun isOurs(rel: String): Boolean = rel.split("/")[0].lowercase() == PHOTOSORT_DIR

private fun find(runsDir: File, runId: String): RunInfo =
    loadAllRuns(runsDir).firstOrNull { it.runId == runId }
        ?: throw IllegalArgumentException("No such run: $runId")

/**
 * The newer, not undone runs (of any folder) that moved a file this run
 * placed, newest first. Every recorded move counts, done or not, and places
 * are compared by absolute path, without regard to case.
 */
fun blockingRuns(runsDir: File, runId: String): List<RunInfo> {
    val all = loadAllRuns(runsDir)
    val run = all.firstOrNull { it.runId == runId } ?: throw IllegalArgumentException("No such run: $runId")
    val placed = HashSet<String>()
    loadMoves(runsDir, runId).mapTo(placed) { key(absPath(run.root, it.dst)) }
    loadMade(runsDir, runId).mapTo(placed) { key(absPath(run.root, it.first)) }
    if (placed.isEmpty()) return emptyList()
    return all.filter { other ->
        !other.undone
            && compareValuesBy(other, run, { it.started }, { it.runId }) > 0
            && try {
                loadMoves(runsDir, other.runId).any { key(absPath(other.root, it.src)) in placed }
            } catch (e: IOException) {
                false // a record that can't be read blocks nothing
            }
    }
}

/**
 * Move the run's files back, restore its removed folders, remove its new ones.
 *
 * Throws IllegalArgumentException if the run is unknown or already undone,
 * UndoBlocked if a newer run must be undone first, and FolderMissing (nothing
 * done, the run still undoable) if the folder is gone or not one of the run's
 * files is in it. progress(processed, total) is called after each recorded move.
 *
 * A file that can't be moved back is recorded in result.failed and the others
 * still go back. The run is then not marked undone, so undoing it again
 * retries just what is left (undo trusts the disk, so files already back are
 * left alone).
 */
fun undoRun(runsDir: File, runId: String, progress: (Int, Int) -> Unit = { _, _ -> }): UndoResult {
    val run = find(runsDir, runId)
    require(!run.undone) { "Run $runId is already undone" }
    val root = run.root
    val blocking = blockingRuns(runsDir, runId)
    if (blocking.isNotEmpty()) throw UndoBlocked(blocking)
    val moves = loadMoves(runsDir, runId)
    val made = loadMade(runsDir, runId)
    if ((moves.isNotEmpty() || made.isNotEmpty()) && !root.isDirectory) throw FolderMissing(root)

    val result = UndoResult()
    // First the files the run made: a compressed file sits where its original
    // goes back to. Only a file that still has the recorded size is removed.
    for ((rel, size) in made.asReversed()) {
        val path = File(root, rel)
        if (isOurs(rel) || rel.startsWith("/")) continue
        if (path.isFile && !java.nio.file.Files.isSymbolicLink(path.toPath()) && path.length() == size) {
            if (path.delete()) result.removed += 1
            else result.failed.add(rel to "can't be removed")
        }
    }

    val total = moves.size
    val (created, removed) = loadDirs(runsDir, runId)
    val ours = created.filter { !isOurs(it) && !it.startsWith("/") }.associateBy { it.lowercase() }
    val cleared = HashSet<String>() // lower-cased: the run's folders removed to make room
    // One allocator lists each folder once and remembers the names it gave
    // out. Its listing can be stale only by still holding names undo has
    // since moved away, so a clash is re-checked against the disk.
    var allocator = TargetAllocator(root)
    for ((n, move) in moves.asReversed().withIndex()) {
        val src = absPath(root, move.src)
        val dst = absPath(root, move.dst)
        if (exists(dst)) {
            try {
                if (move.src.startsWith("/")) {
                    // The file came from outside root (a Preview put-back): it goes
                    // back there, and no folder is ever made outside root.
                    val outside = src.parentFile
                    if (outside == null || !outside.isDirectory) throw IOException("The folder is not there: $outside")
                    val back = File(outside, TargetAllocator(outside).allocate(src.name))
                    moveFile(dst, back)
                    if (back.path != move.src) result.renamed.add(move.src to back.path)
                    result.restored += 1
                    progress(n + 1, total)
                    continue
                }
                val folder = resolveExistingDir(root, move.src.substringBeforeLast('/', ""))
                val name = move.src.substringAfterLast('/')
                val wanted = if (folder.isEmpty()) name else "$folder/$name"
                // An empty folder the run itself made where the file was (a file
                // "PDF" moved away, then a PDF folder made): it goes first.
                ours[wanted.lowercase()]?.let { rel ->
                    val path = File(root, rel)
                    if (realDir(path) && path.delete()) cleared.add(wanted.lowercase())
                }
                var target = allocator.allocate(wanted)
                if (target != wanted) {
                    allocator = TargetAllocator(root)
                    target = allocator.allocate(wanted)
                }
                File(root, target).parentFile?.mkdirs()
                moveFile(dst, File(root, target))
                if (target != move.src) {
                    // The original place is taken (a new file, a case twin, both
                    // copies of a half-finished move across volumes): keep both.
                    result.renamed.add(move.src to target)
                }
                result.restored += 1
            } catch (e: IOException) {
                // Carry on with the rest; the run stays undoable for a retry.
                result.failed.add(move.src to (e.message ?: e.javaClass.simpleName))
                allocator = TargetAllocator(root) // release the name it reserved
            }
        } else if (!exists(src)) {
            result.missing.add(move.src)
        }
        // else: the file never left (or is already back); nothing to do.
        progress(n + 1, total)
    }

    if (moves.any { it.done } && result.restored == 0 && result.failed.isEmpty()
        && result.missing.size == total) {
        // Not one file is there, not even back home: this is not the folder
        // that was sorted. Undo nothing, make nothing, keep the run undoable.
        throw FolderMissing(root)
    }

    for (rel in removed.sortedBy { it.count { c -> c == '/' } }) { // parents first
        if (isOurs(rel) || rel.startsWith("/")) continue
        File(root, resolveExistingDir(root, rel)).mkdirs() // a file there now: left as it is
    }
    for (rel in created.sortedByDescending { it.count { c -> c == '/' } }) {
        if (isOurs(rel) || rel.startsWith("/") || rel.lowercase() in cleared) continue
        val path = File(root, rel)
        if (realDir(path)) path.delete() // only an empty folder goes
    }
    if (result.failed.isEmpty()) markUndone(runsDir, runId)
    return result
}
