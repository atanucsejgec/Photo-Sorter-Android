package com.atanu.photosorter.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * The modes for every file, of any type: Extension and Date (all files).
 */

// ----- Extension -----------------------------------------------------------

const val NO_EXTENSION = "No extension"

// What counts as an extension: 1 to 10 ASCII letters, digits, "_", "+" or "-".
private val EXTENSION = Regex("[A-Za-z0-9_+-]{1,10}")

/**
 * The folder a file called name goes in: its last extension, upper-cased,
 * without the dot ("archive.tar.gz" → "GZ"), or NO_EXTENSION when it has
 * none or the part after the last dot is not a plain extension. A name the
 * scanner skips, or a reserved one, gets a "_" first.
 */
fun extensionFolder(name: String): String {
    val dot = name.lastIndexOf('.')
    if (dot <= 0) return NO_EXTENSION
    val suffix = name.substring(dot + 1)
    if (!EXTENSION.matches(suffix)) return NO_EXTENSION
    return fitName(suffix.uppercase(), FOLDER_NAME_MAX, FOLDER_NAME_MAX_BYTES)
}

private fun isLink(file: File) = Files.isSymbolicLink(file.toPath())

/**
 * The names (folded) that no folder of this mode can use in root: a link
 * takes its name; anything else that is not a folder takes its name too,
 * unless it is a file named in leaving (it moves away first) or a real
 * folder holds the name in another case.
 */
private fun takenNames(root: File, leaving: Set<String>): Set<String> {
    val entries = root.listFiles() ?: return emptySet()
    val found = entries.map { Triple(fold(it.name), it.name, if (isLink(it)) "link" else if (it.isDirectory) "dir" else "other") }
    val folders = found.filter { it.third == "dir" }.mapTo(HashSet()) { it.first }
    return found.filter { (key, name, kind) ->
        kind == "link" || (kind == "other" && name !in leaving && key !in folders)
    }.mapTo(HashSet()) { it.first }
}

private fun realFolder(root: File, folder: String): Boolean = realDir(File(root, resolveExistingDir(root, folder)))

/**
 * Plan the Extension moves for files (relative POSIX paths under root).
 *
 * A file already in its folder stays. The files with no extension move
 * first: a file called "PDF" must be gone before a PDF folder can be made.
 * When something that stays in root holds a folder's name, or a link does,
 * that folder can't be made or used: its files stay, so the run never stops
 * half-way and never moves anything through a link.
 */
fun planExtension(root: File, files: List<String>, progress: (Int, Int) -> Unit = { _, _ -> }): Plan {
    val allocator = TargetAllocator(root)
    val noExtensionBlocked = fold(NO_EXTENSION) in takenNames(root, emptySet()) && !realFolder(root, NO_EXTENSION)
    val leaving = if (noExtensionBlocked) emptySet() else
        files.filterTo(HashSet()) { '/' !in it && extensionFolder(it) == NO_EXTENSION }
    val taken = takenNames(root, leaving)
    val blockedFolders = HashMap<String, Boolean>()
    fun isBlocked(folder: String) = blockedFolders.getOrPut(folder) {
        if (folder == NO_EXTENSION) noExtensionBlocked else fold(folder) in taken && !realFolder(root, folder)
    }

    val moves = ArrayList<Move>()
    val folders = HashSet<String>()
    var unchanged = 0
    var stuck = 0
    val inOrder = files.sortedBy { extensionFolder(it.substringAfterLast('/')) != NO_EXTENSION } // stable
    for ((i, rel) in inOrder.withIndex()) {
        val name = rel.substringAfterLast('/')
        val folder = extensionFolder(name)
        if (fold(rel.substringBeforeLast('/', "")) == fold(folder)) {
            unchanged += 1
        } else if (isBlocked(folder)) {
            stuck += 1
        } else {
            moves.add(Move(rel, allocator.allocate("$folder/$name")))
            folders.add(fold(folder))
        }
        progress(i + 1, files.size)
    }
    val summary = ArrayList<String>()
    if (moves.isNotEmpty()) summary.add("${moves.size} files → ${folders.size} folders")
    if (unchanged > 0) summary.add("$unchanged already in place")
    if (stuck > 0) summary.add("$stuck files stay: a file or link with their folder's name is in the way")
    return Plan("extension", moves, summary, unchanged)
}

fun prepareExtensionPlan(root: File, includeSubfolders: Boolean, progress: (Int, Int) -> Unit = { _, _ -> },
                         cancel: () -> Boolean = { false }): Plan? {
    val files = scanAllFiles(root, includeSubfolders, cancel)
    if (cancel()) return null
    val plan = planExtension(root, files, progress)
    return if (cancel()) null else plan
}

// ----- Date (all files) ----------------------------------------------------

enum class DateSource { MODIFIED, CREATED }

/**
 * When the file was created, or null when the system can't say. Many phone
 * file systems report the modified time here; that can't be told apart.
 */
fun createdTime(file: File): Instant? = try {
    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    attrs.creationTime()?.toInstant()?.takeIf { it.toEpochMilli() > 0 }
} catch (e: Exception) {
    null
}

/**
 * The file's date by source, in local time, and whether it fell back to the
 * modified date (asked for CREATED, but the file has none). Throws if the
 * file can't be read.
 */
fun fileDate(file: File, source: DateSource, zone: ZoneId = ZoneId.systemDefault()): Pair<LocalDate, Boolean> {
    if (source == DateSource.CREATED) {
        createdTime(file)?.let { return it.atZone(zone).toLocalDate() to false }
    }
    val modified = file.lastModified()
    if (modified <= 0L && !file.exists()) throw java.io.IOException("Can't read $file")
    return Instant.ofEpochMilli(modified).atZone(zone).toLocalDate() to (source == DateSource.CREATED)
}

private fun prefixes(folder: String): List<String> {
    val parts = folder.split("/")
    return (1..parts.size).map { parts.take(it).joinToString("/") }
}

/**
 * Plan the moves for files (relative POSIX paths under root), dated by dates.
 *
 * The folders are Date mode's. When something that is not a folder holds the
 * name of a folder a file needs (a file called "2024", say), or a link does,
 * the file stays, counted apart. A file is never given the name of a folder
 * this plan makes there. noCreated, noTaken and unreadable are counts for
 * the summary.
 */
fun planAllDates(root: File, files: List<String>, dates: Map<String, LocalDate>, noCreated: Int = 0,
                 noTaken: Int = 0, unreadable: Int = 0): Plan {
    val dayFolderOf = dayFolderRule(root, files, dates)
    val targets = HashMap<String, Pair<String, Boolean>>()
    for (rel in files) {
        val d = dates.getValue(rel)
        val day = dayFolderOf(d)
        targets[rel] = (day ?: dateTarget(d, 0)) to (day != null)
    }
    val made = targets.values.flatMapTo(HashSet()) { prefixes(it.first).map(::fold) }
    val blocked = HashMap<String, Boolean>()
    fun isBlocked(target: String) = blocked.getOrPut(target) {
        prefixes(target).any { folder ->
            val path = File(root, resolveExistingDir(root, folder))
            Files.exists(path.toPath(), LinkOption.NOFOLLOW_LINKS) && !realDir(path)
        }
    }

    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val months = HashSet<String>()
    val days = HashSet<String>()
    var unchanged = 0
    var stuck = 0
    for (rel in files) {
        val (target, inDayFolder) = targets.getValue(rel)
        val d = dates.getValue(rel)
        val name = rel.substringAfterLast('/')
        if (fold(rel.substringBeforeLast('/', "")) == fold(target) || inDayFolderOf(rel, d)) {
            unchanged += 1
            continue
        }
        if (isBlocked(target)) {
            stuck += 1
            continue
        }
        var dst = allocator.allocate("$target/$name")
        while (fold(dst) in made) dst = allocator.allocate("$target/$name") // each call hands out the next free name
        moves.add(Move(rel, dst))
        months.add(dateTarget(d, 0))
        if (inDayFolder) days.add(target)
    }
    val summary = ArrayList<String>()
    summary.add("${moves.size} files → ${months.size} month folders, ${days.size} day folders")
    if (unchanged > 0) summary.add("$unchanged already in place")
    if (stuck > 0) summary.add("$stuck files stay: a file or link with their folder's name is in the way")
    if (unreadable > 0) summary.add("$unreadable files could not be read (they stay)")
    if (noCreated > 0) summary.add("$noCreated files had no created date: modified date used")
    if (noTaken > 0) summary.add("$noTaken photos and videos had no taken date: file date used")
    return Plan("all_dates", moves, summary, unchanged)
}

/**
 * Scan root for every file, date each one and plan the moves. Null if
 * cancelled. Photos and videos use the date they were taken; every other
 * file, and a photo or video with no taken date, uses source.
 */
fun prepareAllDatesPlan(root: File, includeSubfolders: Boolean, source: DateSource, reader: DateReader,
                        progress: (Int, Int) -> Unit = { _, _ -> }, cancel: () -> Boolean = { false }): Plan? {
    val files = scanAllFiles(root, includeSubfolders, cancel)
    if (cancel()) return null
    val today = LocalDate.now()
    val dates = HashMap<String, LocalDate>()
    var noCreated = 0
    var noTaken = 0
    var unreadable = 0
    for ((i, rel) in files.withIndex()) {
        if (cancel()) return null
        val file = File(root, rel)
        val media = kind(rel) != null
        val taken = if (media) findDate(file, reader, today) else null
        if (taken != null) {
            dates[rel] = taken
        } else {
            try {
                val (found, fellBack) = fileDate(file, source)
                dates[rel] = found
                if (fellBack) noCreated += 1
                if (media) noTaken += 1
            } catch (e: Exception) {
                unreadable += 1 // it stays where it is
            }
        }
        progress(i + 1, files.size)
    }
    if (cancel()) return null
    return planAllDates(root, files.filter { it in dates }, dates, noCreated, noTaken, unreadable)
}
