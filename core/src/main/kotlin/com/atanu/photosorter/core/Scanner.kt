package com.atanu.photosorter.core

import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Folders never scanned (compared lower-cased): the ones the app itself creates. */
val SKIP_DIRS: Set<String> = setOf(
    ".photosort", "duplicates", "repeated shots", "bad photos",
    "originals before compress", "info removed",
)

/** Whether a folder called name is never scanned: hidden, or one of SKIP_DIRS. */
fun skippedFolder(name: String): Boolean = name.startsWith(".") || name.lowercase() in SKIP_DIRS

/** Whether root is the top of a storage volume: there the system's own
 * "Android" folder is never entered. */
private fun isVolumeTop(root: File): Boolean = File(root, "Android/data").isDirectory

/**
 * The media files under root as sorted POSIX paths relative to root.
 *
 * Hidden files and folders, symlinks and SKIP_DIRS are skipped; skipped
 * folders are never entered. A subfolder that cannot be listed is skipped
 * silently; an unreadable root throws IOException. cancel is checked before
 * each folder is listed; once it says true the walk stops early (so the list
 * is incomplete: the caller checks cancel again).
 */
fun scan(root: File, includeSubfolders: Boolean, cancel: () -> Boolean = { false }): List<String> {
    val found = ArrayList<String>()
    val skipAndroid = isVolumeTop(root)

    fun walk(directory: File, prefix: String) {
        if (cancel()) return
        val entries = directory.listFiles()
        if (entries == null) {
            if (prefix.isEmpty()) throw IOException("Can't read the folder: $directory")
            return
        }
        for (entry in entries) {
            val name = entry.name
            if (name.startsWith(".") || Files.isSymbolicLink(entry.toPath())) continue
            if (entry.isDirectory) {
                if (!includeSubfolders || skippedFolder(name)) continue
                if (prefix.isEmpty() && skipAndroid && name == "Android") continue
                walk(entry, "$prefix$name/")
            } else if (entry.isFile && kind(name) != null) {
                found.add(prefix + name)
            }
        }
    }

    walk(root, "")
    found.sort()
    return found
}

/** Unfinished downloads, by extension (lower-cased, with the dot). */
val PARTIAL_SUFFIXES: Set<String> = setOf(".part", ".crdownload", ".download", ".partial", ".!qb")

/** System clutter that belongs where it is, by lower-cased name. */
val CLUTTER_NAMES: Set<String> = setOf("desktop.ini", "thumbs.db", ".ds_store")

private fun clutter(name: String): Boolean {
    val folded = name.lowercase()
    val dot = folded.lastIndexOf('.')
    return folded in CLUTTER_NAMES || (dot > 0 && folded.substring(dot) in PARTIAL_SUFFIXES)
}

/**
 * Every file under root, of any type, as sorted POSIX paths relative to root.
 *
 * As scan, but for every file, not only media; unfinished downloads and
 * system clutter are left out too.
 */
fun scanAllFiles(root: File, includeSubfolders: Boolean, cancel: () -> Boolean = { false }): List<String> {
    val found = ArrayList<String>()
    val skipAndroid = isVolumeTop(root)

    fun walk(directory: File, prefix: String) {
        if (cancel()) return
        val entries = directory.listFiles()
        if (entries == null) {
            if (prefix.isEmpty()) throw IOException("Can't read the folder: $directory")
            return
        }
        for (entry in entries) {
            val name = entry.name
            if (name.startsWith(".") || Files.isSymbolicLink(entry.toPath())) continue
            if (entry.isDirectory) {
                if (!includeSubfolders || skippedFolder(name)) continue
                if (prefix.isEmpty() && skipAndroid && name == "Android") continue
                walk(entry, "$prefix$name/")
            } else if (entry.isFile && !clutter(name)) {
                found.add(prefix + name)
            }
        }
    }

    walk(root, "")
    found.sort()
    return found
}

/**
 * Scan root and read each media file found: the files (in scan order) and
 * what read gave for each. Null if cancelled. progress(i, total) is called
 * after each file.
 */
fun <T> readEach(root: File, includeSubfolders: Boolean, read: (File) -> T,
                 progress: (Int, Int) -> Unit = { _, _ -> },
                 cancel: () -> Boolean = { false }): Pair<List<String>, Map<String, T>>? {
    val files = scan(root, includeSubfolders, cancel)
    val values = HashMap<String, T>()
    for ((i, rel) in files.withIndex()) {
        if (cancel()) return null
        values[rel] = read(File(root, rel))
        progress(i + 1, files.size)
    }
    if (cancel()) return null
    return files to values
}
