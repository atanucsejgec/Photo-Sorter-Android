package com.atanu.photosorter.core

import java.io.File
import java.nio.file.Files
import java.text.Normalizer

/*
 * Names that are valid everywhere, and move targets that never clash.
 *
 * The phone's shared storage compares names without regard to case, so every
 * clash check here folds case. A folder is never created beside one whose
 * name differs only in case, or only in how its letters are encoded (fold):
 * the existing folder's spelling is used instead.
 */

private val BAD_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1f]")

val RESERVED_NAMES: Set<String> =
    setOf("con", "prn", "aux", "nul") + (1..9).map { "com$it" } + (1..9).map { "lpt$it" }

/**
 * name made valid as a file or folder name on any file system.
 *
 * Replaces \ / : * ? " < > | and control characters with "_", strips leading
 * spaces and trailing dots and spaces, and prefixes "_" when the stem (the
 * part before the first dot) is a reserved name such as CON. An empty result
 * becomes "_".
 */
fun safeName(name: String): String {
    var result = BAD_CHARS.replace(name, "_").trimStart(' ').trimEnd('.', ' ')
    if (result.isEmpty()) return "_"
    val stem = result.substringBefore('.').trimEnd(' ')
    if (stem.lowercase() in RESERVED_NAMES) result = "_$result"
    return result
}

/** The number of characters (code points) in name. */
private fun chars(name: String): Int = name.codePointCount(0, name.length)

/** Whether name is at most maxChars characters and maxBytes UTF-8 bytes. */
fun fits(name: String, maxChars: Int, maxBytes: Int): Boolean =
    chars(name) <= maxChars && name.toByteArray(Charsets.UTF_8).size <= maxBytes

private fun isMark(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
}

/** name made valid, and not one the scanner skips. */
private fun scannedSafeName(name: String): String {
    val safe = safeName(name)
    return if (skippedFolder(safe)) "_$safe" else safe
}

/** A cut-off part of a name as a folder name: no dangling dot, space,
 * joiner or combining mark, valid, and not one the scanner skips. */
private fun cleanCut(part: String): String {
    var cut = part
    while (cut.isNotEmpty()) {
        val last = cut.codePointBefore(cut.length)
        if (last == '.'.code || last == ' '.code || last == 0x200C || last == 0x200D || isMark(last)) {
            cut = cut.substring(0, cut.length - Character.charCount(last))
        } else {
            break
        }
    }
    return scannedSafeName(cut)
}

/**
 * name as a folder name of at most maxChars characters and maxBytes UTF-8
 * bytes, cut short if need be.
 *
 * The cut never splits a character, and leaves no dangling dot, space or
 * combining mark; a name that is not cut keeps its last mark. The result is
 * valid (safeName) and not a folder the scanner skips (such a name gets a
 * "_" prefix). Both limits must be at least 1.
 */
fun fitName(name: String, maxChars: Int, maxBytes: Int): String {
    require(maxChars >= 1 && maxBytes >= 1) { "fitName limits must be at least 1: $maxChars, $maxBytes" }
    val total = chars(name)
    var end = minOf(total, maxChars)
    while (true) {
        val part = name.substring(0, name.offsetByCodePoints(0, end))
        val folder = if (end < total) cleanCut(part) else scannedSafeName(part)
        if (fits(folder, maxChars, maxBytes)) return folder
        end -= 1
    }
}

/** name as names are matched: without regard to case, and in Unicode's NFC
 * form (Bengali, say, can type one letter as one character or as two). */
fun fold(name: String): String =
    Normalizer.normalize(Normalizer.normalize(name, Normalizer.Form.NFC).lowercase(), Normalizer.Form.NFC)

/** Whether path is a real folder: not a link to one, nor anything else. */
fun realDir(path: File): Boolean = path.isDirectory && !Files.isSymbolicLink(path.toPath())

/** part as spelt on disk in folder, if a folder by that name exists: an exact
 * match wins, otherwise the first (sorted) variant with the same fold; with
 * no match, part as given (it is yet to be created). */
private fun existingPart(folder: File, part: String): String {
    if (realDir(File(folder, part))) {
        // On a case-insensitive file system "part" may exist under another spelling.
        val exact = folder.list()?.firstOrNull { it == part }
        if (exact != null) return part
    }
    val matches = folder.listFiles()
        ?.filter { fold(it.name) == fold(part) && it.isDirectory }
        ?.map { it.name }
        ?.sorted()
        ?: emptyList()
    return matches.firstOrNull() ?: part
}

/**
 * Folder relDir (POSIX, under root) with each existing part spelt as on disk.
 *
 * Matching ignores case: with "no date" on disk, "No Date" resolves to
 * "no date". Parts with no match keep the requested spelling.
 */
fun resolveExistingDir(root: File, relDir: String): String {
    if (relDir.isEmpty()) return relDir
    val resolved = ArrayList<String>()
    var current = root
    for (part in relDir.split("/")) {
        val spelt = existingPart(current, part)
        resolved.add(spelt)
        current = File(current, spelt)
    }
    return resolved.joinToString("/")
}

/**
 * Hands out move targets under root that clash with nothing.
 *
 * A result never clashes (ignoring case) with an entry already on disk or
 * with an earlier result from this allocator. Paths in and out are POSIX
 * strings relative to root. A result's folder is spelt as on disk where a
 * case variant exists, and otherwise as first requested, so one allocator
 * never gives out two spellings of a folder. Each target folder is resolved
 * and listed once and cached; a folder that does not exist yet counts as
 * empty. Nothing is created.
 */
class TargetAllocator(private val root: File) {
    private val resolved = HashMap<String, String>() // folded dir -> spelling to use
    private val taken = HashMap<String, MutableSet<String>>() // lower-cased dir -> lower-cased names

    /** dst, or "stem (n).ext" with the smallest free n >= 1. The folder part
     * may come back spelt differently (as on disk). */
    fun allocate(dst: String): String {
        val slash = dst.lastIndexOf('/')
        val directory = resolve(if (slash < 0) "" else dst.substring(0, slash))
        val name = dst.substring(slash + 1)
        val names = namesIn(directory)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var candidate = name
        var n = 0
        while (candidate.lowercase() in names) {
            n += 1
            candidate = "$stem ($n)$ext"
        }
        names.add(candidate.lowercase())
        return if (directory.isEmpty()) candidate else "$directory/$candidate"
    }

    private fun resolve(directory: String): String {
        if (directory.isEmpty()) return directory
        return resolved.getOrPut(fold(directory)) {
            val slash = directory.lastIndexOf('/')
            val parent = resolve(if (slash < 0) "" else directory.substring(0, slash))
            val part = existingPart(File(root, parent), directory.substring(slash + 1))
            if (parent.isEmpty()) part else "$parent/$part"
        }
    }

    private fun namesIn(directory: String): MutableSet<String> =
        taken.getOrPut(directory.lowercase()) {
            (File(root, directory).list() ?: emptyArray()).mapTo(HashSet()) { it.lowercase() }
        }
}
