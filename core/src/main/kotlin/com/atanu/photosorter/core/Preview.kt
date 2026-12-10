package com.atanu.photosorter.core

import java.io.File
import java.io.FileNotFoundException

/*
 * Preview: every file of a folder, one at a time, each moved at once by the owner.
 *
 * A file may go to any folder: inside the root (journalled relative to it, a
 * missing folder made again) or outside it (journalled absolute). A folder
 * outside the root that is missing is never made. The app's own folders are
 * refused. A file is never overwritten (a taken name gets " (n)") and never
 * deleted. A put-back is journalled as a reverse move in the same run; undo
 * goes through a run's moves in reverse, so undoing the run afterwards is
 * still right.
 */

const val PREVIEW_MODE = "preview"
const val NOT_NEEDED = "Not needed"
const val PREVIEW_SLOTS = 10
const val APP_FOLDER = "Photo Sorter keeps its own records there. Pick another folder."

enum class FileKind { IMAGE, PDF, VIDEO, AUDIO, TEXT, OTHER }

val AUDIO_EXTS: Set<String> = setOf(".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg", ".opus", ".wma", ".amr")
val TEXT_EXTS: Set<String> = setOf(".txt", ".md", ".csv", ".tsv", ".json", ".log", ".xml", ".ini", ".yaml", ".yml", ".srt")
private val MORE_IMAGE_EXTS: Set<String> = setOf(".gif", ".bmp")

/** Which viewer shows a file, by its extension alone. */
fun fileKind(name: String): FileKind {
    val ext = extensionOf(name)
    return when {
        ext == ".pdf" -> FileKind.PDF
        kind(name) == Kind.VIDEO -> FileKind.VIDEO
        ext in AUDIO_EXTS -> FileKind.AUDIO
        ext in TEXT_EXTS -> FileKind.TEXT
        kind(name) == Kind.PHOTO || ext in MORE_IMAGE_EXTS -> FileKind.IMAGE
        else -> FileKind.OTHER
    }
}

private fun norm(file: File): File = try {
    file.canonicalFile
} catch (e: Exception) {
    file.absoluteFile.normalize()
}

/** Whether folder is root or inside it, links resolved. */
fun insideRoot(root: File, folder: File): Boolean {
    val r = norm(root).path
    val f = norm(folder).path
    return f == r || f.startsWith(if (r.endsWith("/")) r else "$r/")
}

/** folder (inside root) as a POSIX path relative to root; "" for root. */
private fun relIn(root: File, folder: File): String =
    norm(folder).path.removePrefix(norm(root).path).trim('/')

private val DIGITS = Regex("\\d+")

/** Order names as people do: case-folded, runs of digits as numbers. */
val NATURAL: Comparator<String> = Comparator { a, b ->
    val x = a.lowercase()
    val y = b.lowercase()
    var i = 0
    var j = 0
    while (i < x.length && j < y.length) {
        if (x[i].isDigit() && y[j].isDigit()) {
            val m = DIGITS.matchAt(x, i)!!.value
            val n = DIGITS.matchAt(y, j)!!.value
            val c = m.trimStart('0').let { p -> n.trimStart('0').let { q ->
                if (p.length != q.length) p.length - q.length else p.compareTo(q) } }
            if (c != 0) return@Comparator c
            i += m.length
            j += n.length
        } else {
            if (x[i] != y[j]) return@Comparator x[i] - y[j]
            i += 1
            j += 1
        }
    }
    (x.length - i) - (y.length - j)
}

private val ORDER: Comparator<String> = Comparator { a, b ->
    val fa = a.substringBeforeLast('/', "").split("/").filter { it.isNotEmpty() }
    val fb = b.substringBeforeLast('/', "").split("/").filter { it.isNotEmpty() }
    for (k in 0 until minOf(fa.size, fb.size)) {
        val c = NATURAL.compare(fa[k], fb[k])
        if (c != 0) return@Comparator c
    }
    if (fa.size != fb.size) return@Comparator fa.size - fb.size
    val c = NATURAL.compare(a.substringAfterLast('/'), b.substringAfterLast('/'))
    if (c != 0) c else a.compareTo(b)
}

/**
 * Every file under root to preview, sorted by folder and then by natural
 * name (IMG_2 before IMG_10). The folders the app always skips are left out;
 * so are Not needed and the slot folders inside root (other than root
 * itself): what is in them has been dealt with.
 */
fun previewFiles(root: File, includeSubfolders: Boolean, slots: List<File?>,
                 cancel: () -> Boolean = { false }): List<String> {
    val skip = HashSet<String>()
    skip.add(NOT_NEEDED.lowercase())
    for (folder in slots) {
        if (folder != null && insideRoot(root, folder)) {
            relIn(root, folder).takeIf { it.isNotEmpty() }?.let { skip.add(it.lowercase()) }
        }
    }
    fun kept(rel: String): Boolean {
        val parts = rel.lowercase().split("/").dropLast(1)
        return (1..parts.size).none { parts.take(it).joinToString("/") in skip }
    }
    return scanAllFiles(root, includeSubfolders, cancel).filter(::kept).sortedWith(ORDER)
}

/** Whether folder is in one of the app's own folders (its undo records). */
fun inAppFolder(folder: File, runsDir: File): Boolean {
    val f = norm(folder)
    if (generateSequence(f) { it.parentFile }.any { it.name.lowercase() == PHOTOSORT_DIR }) return true
    val data = norm(runsDir).parentFile ?: norm(runsDir)
    return f.path == data.path || f.path.startsWith(data.path + "/")
}

/** Why folder can't take a file from root, for the owner; null if it can. */
fun targetProblem(root: File, folder: File?, runsDir: File): String? {
    if (folder == null) return "Slot is empty"
    if (inAppFolder(folder, runsDir)) return APP_FOLDER
    if (!insideRoot(root, folder) && !folder.isDirectory) return "The folder is not there: $folder"
    return null
}

/**
 * One Preview of root: its moves, journalled as one run (mode "preview").
 * The run is made at the first move. Calls are taken one at a time.
 */
class PreviewSession(val root: File, private val runsDir: File, private val includeSubfolders: Boolean) {
    private val live = ArrayList<Pair<String, String>>() // the live moves (src, dst), in order
    private var journal: RunJournal? = null
    private val made = ArrayList<String>() // the folders the session made
    private var finished = false

    /** The live moves (src, dst), in order. */
    val moved: List<Pair<String, String>> @Synchronized get() = live.toList()

    /**
     * Move the file rel into targetFolder; return where it went (a taken
     * name gets " (n)"): relative to root inside it, an absolute path outside
     * it. A file already in targetFolder stays where it is (rel is returned,
     * nothing recorded).
     *
     * Throws IllegalArgumentException if targetFolder is an app folder, and
     * FileNotFoundException if the file is gone or targetFolder is outside
     * root and missing; nothing is moved then.
     */
    @Synchronized
    fun move(rel: String, targetFolder: File): String {
        checkOpen()
        require(!inAppFolder(targetFolder, runsDir)) { APP_FOLDER }
        val inside = insideRoot(root, targetFolder)
        val src = File(root, rel)
        require(insideRoot(root, src.parentFile)) { "$rel isn't inside ${root.name}" }
        if (!inside && !targetFolder.isDirectory) throw FileNotFoundException("The folder is not there: $targetFolder")
        if (!exists(src)) throw FileNotFoundException("The file is not there: $src")
        val name = rel.substringAfterLast('/')
        val dst: String
        if (inside) {
            val folder = relIn(root, targetFolder)
            if (norm(src.parentFile) == norm(File(root, folder))) return rel
            dst = TargetAllocator(root).allocate(if (folder.isEmpty()) name else "$folder/$name")
        } else {
            val outside = norm(targetFolder)
            if (norm(src.parentFile) == outside) return rel
            dst = File(outside, TargetAllocator(outside).allocate(name)).path
        }
        moveOne(rel, dst)
        live.add(rel to dst)
        return dst
    }

    /**
     * Move the last file moved back where it was; return where it is now (a
     * new name if its place is taken meanwhile), or null if nothing is left
     * to put back. If the file is no longer where it was moved to, it is
     * dropped from the moves and FileNotFoundException is thrown.
     */
    @Synchronized
    fun putBack(): String? {
        checkOpen()
        if (live.isEmpty()) return null
        val (src, dst) = live.removeAt(live.size - 1)
        if (!exists(absPath(root, dst))) throw FileNotFoundException("The file is not there: ${absPath(root, dst)}")
        val back = TargetAllocator(root).allocate(src)
        try {
            moveOne(dst, back)
        } catch (e: Throwable) {
            live.add(src to dst)
            throw e
        }
        return back
    }

    /** (to Not needed, to other folders), counting the live moves. */
    @Synchronized
    fun counts(): Pair<Int, Int> {
        val notNeeded = live.count { it.second.substringBeforeLast('/', "").lowercase() == NOT_NEEDED.lowercase() }
        return notNeeded to live.size - notNeeded
    }

    /**
     * End the session: remove the folders it made that are empty now
     * (journalled), finish the run as done, and return its run id; null if
     * nothing was ever moved. Safe to call again.
     */
    @Synchronized
    fun finish(): String? {
        val j = journal
        if (!finished) {
            finished = true
            if (j != null) {
                try {
                    for (rel in made.distinct().sortedByDescending { it.count { c -> c == '/' } }) {
                        val path = File(root, rel)
                        if (path.list()?.isEmpty() == true) {
                            j.recordDirRemoved(rel)
                            path.delete()
                        }
                    }
                } finally {
                    j.finish(STATUS_DONE)
                }
            }
        }
        return j?.runId
    }

    private fun checkOpen() = check(!finished) { "This Preview has ended" }

    /** Move src to dst (each relative to root, or absolute outside it),
     * journalled as in a sort. No folder is ever made outside root. */
    private fun moveOne(src: String, dst: String) {
        val j = journal ?: RunJournal.create(runsDir, root, PREVIEW_MODE, includeSubfolders, 0).also { journal = it }
        if (!dst.startsWith("/")) made += makeParents(root, dst, j)
        val i = j.recordIntent(src, dst)
        moveFile(absPath(root, src), absPath(root, dst))
        j.recordDone(i)
    }
}
