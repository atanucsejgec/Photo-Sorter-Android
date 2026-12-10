package com.atanu.photosorter.core

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/*
 * Carry out a plan: move the owner's files, journalled so every run can be undone.
 *
 * Safety rules: a file is never overwritten and never deleted. A move across
 * storage volumes copies, checks the copy (size and SHA-256), and only then
 * removes the source. Each move is journalled before it happens.
 */

const val PHOTOSORT_DIR = ".photosort"
private const val TEMP_MARK = ".photosort-tmp"

/** True if anything (even a broken symlink) is at path. */
fun exists(path: File): Boolean = Files.exists(path.toPath(), LinkOption.NOFOLLOW_LINKS)

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Seam for the tests: rename src to dst, or throw
 * AtomicMoveNotSupportedException when they are on different volumes. */
internal var rename: (File, File) -> Unit = { src, dst ->
    Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE)
}

/**
 * Move src to dst. Throws FileAlreadyExistsException if dst exists; never
 * overwrites. (An atomic rename would replace dst, so it is checked first;
 * the phone's storage has one writer here, the app's single job.)
 */
fun moveFile(src: File, dst: File) {
    if (exists(dst)) throw FileAlreadyExistsException(dst.path)
    try {
        rename(src, dst)
    } catch (e: AtomicMoveNotSupportedException) {
        copyVerifyMove(src, dst)
    }
}

/** A move across volumes: copy to a temp name beside dst, verify, rename,
 * remove src. The source is removed only once a verified copy sits at dst. */
private fun copyVerifyMove(src: File, dst: File) {
    val tmp = File.createTempFile(".${dst.name}.", TEMP_MARK, dst.parentFile)
    try {
        Files.copy(src.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.COPY_ATTRIBUTES)
        java.io.RandomAccessFile(tmp, "rw").use { it.fd.sync() }
        if (tmp.length() != src.length() || sha256(tmp) != sha256(src)) {
            throw IOException("Copy of $src does not match the original")
        }
        if (exists(dst)) throw FileAlreadyExistsException(dst.path)
        Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } catch (e: Throwable) {
        tmp.delete()
        throw e
    }
    Files.delete(src.toPath())
}

data class ExecResult(
    var moved: Int,
    val skipped: MutableList<String>,
    var cancelled: Boolean,
    val runId: String,
)

/**
 * Create dst's missing parent folders top-down, journalling each one first.
 * Returns the folders made (POSIX, relative to root), parents first.
 *
 * Journal first: a record for a folder that then is not made is harmless, as
 * undo only removes folders that are empty; a folder made with no record
 * would be left behind by undo.
 */
fun makeParents(root: File, dst: String, journal: RunJournal): List<String> {
    val made = ArrayList<String>()
    val parts = dst.split("/").dropLast(1)
    for (depth in 1..parts.size) {
        val rel = parts.take(depth).joinToString("/")
        val path = File(root, rel)
        if (path.isDirectory) continue
        journal.recordDirCreated(rel)
        if (path.mkdir()) made.add(rel)
        else if (!path.isDirectory) throw IOException("Can't make the folder $path")
    }
    return made
}

private fun isEmptyDir(path: File): Boolean = path.list()?.isEmpty() ?: false

/**
 * Remove source folders the moves left empty, walking up towards root. Never
 * removes root, anything in a .photosort folder, or a parent of any planned
 * or actual dst.
 */
private fun removeEmptyDirs(root: File, moved: List<Pair<String, String>>,
                            plannedDsts: List<String>, journal: RunJournal) {
    val keep = HashSet<String>()
    keep.add("")
    for (dst in plannedDsts + moved.map { it.second }) {
        val parts = dst.split("/").dropLast(1)
        for (d in 1..parts.size) keep.add(parts.take(d).joinToString("/").lowercase())
    }
    val candidates = moved.mapTo(HashSet()) { it.first.substringBeforeLast('/', "") }
    // Deepest first, so a parent is tried after its children.
    for (start in candidates.sortedByDescending { it.count { c -> c == '/' } }) {
        var rel = start
        while (rel.isNotEmpty() && rel.lowercase() !in keep) {
            if (rel.split("/")[0].lowercase() == PHOTOSORT_DIR) break
            val path = File(root, rel)
            if (!isEmptyDir(path)) break
            // Journal first: a record for a folder that then stays is harmless
            // (undo's mkdir does nothing), a removed folder with no record is lost.
            journal.recordDirRemoved(rel)
            if (!path.delete()) break // only an empty folder goes
            rel = rel.substringBeforeLast('/', "")
        }
    }
}

/**
 * Carry out plan's moves under root, journalling each one.
 *
 * progress(processed, total) is called after each planned move is handled
 * (moved or skipped). cancel is checked before every move.
 */
fun execute(
    root: File,
    plan: Plan,
    journal: RunJournal,
    progress: (Int, Int) -> Unit = { _, _ -> },
    cancel: () -> Boolean = { false },
): ExecResult {
    val total = plan.moves.size
    val result = ExecResult(0, ArrayList(), false, journal.runId)
    val moved = ArrayList<Pair<String, String>>()
    // One allocator for the run: it lists each target folder once and
    // remembers the names it gave out. moveFile still refuses a target that
    // appeared meanwhile.
    val allocator = TargetAllocator(root)
    try {
        for ((n, move) in plan.moves.withIndex()) {
            if (cancel()) {
                result.cancelled = true
                break
            }
            val src = File(root, move.src)
            if (!exists(src)) {
                result.skipped.add(move.src)
            } else {
                val dst = allocator.allocate(move.dst)
                makeParents(root, dst, journal)
                val i = journal.recordIntent(move.src, dst)
                moveFile(src, File(root, dst))
                journal.recordDone(i)
                moved.add(move.src to dst)
                result.moved += 1
            }
            progress(n + 1, total)
        }
        removeEmptyDirs(root, moved, plan.moves.map { it.dst }, journal)
    } catch (e: Throwable) {
        try {
            journal.finish(STATUS_FAILED)
        } catch (ignored: Exception) {
            // keep the original error; the .jsonl still allows undo
        }
        throw e
    }
    journal.finish(if (result.cancelled) STATUS_CANCELLED else STATUS_DONE)
    return result
}
