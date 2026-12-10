package com.atanu.photosorter.core

import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/*
 * Events mode: one folder per event, found from the gaps in time between files.
 *
 * Every photo and video is dated and put in time order; a gap of more than
 * gapHours hours starts a new run, and a run of at least minFiles files is an
 * event. The owner names, merges, splits or skips the events; each one then
 * goes to its own folder, by default "Event 20-02-2025". Undated files, files
 * in short runs and skipped events stay where they are.
 */

const val EVENT_GAP_HOURS = 6
val EVENT_GAP_HOURS_RANGE = 1..168
const val EVENT_MIN_FILES = 10
val EVENT_MIN_FILES_RANGE = 2..1000

/** Files taken close together: sorted by taken time, then by path. */
data class Event(val files: List<String>, val times: List<LocalDateTime>) {
    val start: LocalDateTime get() = times.first()
    val end: LocalDateTime get() = times.last()
}

private fun eventOf(pairs: List<Pair<LocalDateTime, String>>): Event {
    val sorted = pairs.sortedWith(compareBy({ it.first }, { it.second }))
    return Event(sorted.map { it.second }, sorted.map { it.first })
}

/** The events among files (dated by times) in time order, and how many files are in none. */
fun groupEvents(files: List<String>, times: Map<String, LocalDateTime?>, gapHours: Int, minFiles: Int): Pair<List<Event>, Int> {
    val dated = files.mapNotNull { rel -> times[rel]?.let { it to rel } }
        .sortedWith(compareBy({ it.first }, { it.second }))
    val gap = Duration.ofHours(gapHours.toLong())
    val runs = ArrayList<ArrayList<Pair<LocalDateTime, String>>>()
    for (pair in dated) {
        if (runs.isNotEmpty() && Duration.between(runs.last().last().first, pair.first) <= gap) runs.last().add(pair)
        else runs.add(arrayListOf(pair))
    }
    val events = runs.filter { it.size >= minFiles }.map(::eventOf)
    return events to files.size - events.sumOf { it.files.size }
}

/** Scan root and find its events. Null if cancelled. */
fun findEvents(root: File, includeSubfolders: Boolean, gapHours: Int, minFiles: Int, reader: DateReader,
               progress: (Int, Int) -> Unit = { _, _ -> }, cancel: () -> Boolean = { false }): Pair<List<Event>, Int>? {
    val today = java.time.LocalDate.now()
    val (files, times) = readEach(root, includeSubfolders, { findDateTime(it, reader, today) }, progress, cancel)
        ?: return null
    return groupEvents(files, times, gapHours, minFiles)
}

/** One event of a's and b's files, in time order. */
fun mergeEvents(a: Event, b: Event): Event = eventOf(a.times.zip(a.files) + b.times.zip(b.files))

/**
 * e cut in two at its largest gap between neighbouring files (the earliest
 * of equal ones). Throws IllegalArgumentException if e has fewer than 2
 * files or they were all taken at one moment.
 */
fun splitEvent(e: Event): Pair<Event, Event> {
    val gaps = e.times.zipWithNext { earlier, later -> Duration.between(earlier, later) }
    val largest = gaps.maxOrNull()
    require(largest != null && !largest.isZero) { "an event needs two files taken at different times to split" }
    val cut = gaps.indexOf(largest) + 1
    return Event(e.files.take(cut), e.times.take(cut)) to Event(e.files.drop(cut), e.times.drop(cut))
}

/** "Event <start day>" for each event; a later repeat of a name gets " (2)", " (3)" and so on. */
fun defaultEventNames(events: List<Event>): List<String> {
    val seen = HashMap<String, Int>()
    return events.map { e ->
        val name = "Event %02d-%02d-%04d".format(e.start.dayOfMonth, e.start.monthValue, e.start.year)
        val n = (seen[name] ?: 0) + 1
        seen[name] = n
        if (n == 1) name else "$name ($n)"
    }
}

/** The folder for an event the owner named name; a name with no letter or
 * digit (blank, "...") gives default instead. */
fun eventFolder(name: String, default: String): String =
    fitName((if (name.none { it.isLetterOrDigit() }) default else name).trim(), FOLDER_NAME_MAX, FOLDER_NAME_MAX_BYTES)

/**
 * Plan moving each event's files, flat, into its folder. names gives the
 * name typed for each event; the events whose index is in skipped stay where
 * they are, as do the leftOut files in no event. Events given the same name
 * share one folder.
 */
fun planEvents(root: File, events: List<Event>, names: List<String>, skipped: Set<Int>, leftOut: Int): Plan {
    val defaults = defaultEventNames(events)
    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val folders = HashSet<String>()
    var stay = leftOut
    var unchanged = 0
    for ((i, e) in events.withIndex()) {
        if (i in skipped) {
            stay += e.files.size
            continue
        }
        val folder = eventFolder(names[i], defaults[i])
        for (rel in e.files) {
            if (fold(rel.substringBeforeLast('/', "")) == fold(folder)) {
                unchanged += 1
                continue
            }
            val dst = allocator.allocate("$folder/${rel.substringAfterLast('/')}")
            moves.add(Move(rel, dst))
            folders.add(fold(dst.substringBeforeLast('/', "")))
        }
    }
    val summary = ArrayList<String>()
    if (moves.isNotEmpty()) summary.add("${moves.size} files → ${folders.size} event folders")
    if (stay > 0) summary.add("$stay files stay where they are")
    if (unchanged > 0) summary.add("$unchanged already in place")
    return Plan("events", moves, summary, unchanged)
}
