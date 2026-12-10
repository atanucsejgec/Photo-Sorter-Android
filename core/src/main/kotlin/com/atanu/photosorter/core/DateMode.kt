package com.atanu.photosorter.core

import java.io.File
import java.time.LocalDate

/*
 * Date mode: sort files into year/month folders, with a day folder for busy days.
 *
 * A file goes to "YYYY/MM-Month"; when 3 or more files (photos and videos
 * together) share its date it goes to "YYYY/MM-Month/DD-MM-YYYY" instead. A
 * day folder that already exists for its date ("DD-MM-YYYY", or a named one,
 * "DD-MM-YYYY <name>") takes it whatever the count. A busy day (at least
 * BUSY_DAY_MIN_PHOTOS photos) the owner names goes to "DD-MM-YYYY <name>".
 * Files with no date go to "No Date".
 */

val MONTH_NAMES: List<String> = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

const val NO_DATE = "No Date"
const val DAY_FOLDER_MIN = 3
const val BUSY_DAY_MIN_PHOTOS = 11
const val FOLDER_NAME_MAX = 100
const val FOLDER_NAME_MAX_BYTES = 200

private fun dayName(d: LocalDate): String = "%02d-%02d-%04d".format(d.dayOfMonth, d.monthValue, d.year)

/** The folder (POSIX, relative to root) a file dated d belongs in. */
fun dateTarget(d: LocalDate?, dayCount: Int): String {
    if (d == null) return NO_DATE
    val month = "%04d/%02d-%s".format(d.year, d.monthValue, MONTH_NAMES[d.monthValue - 1])
    return if (dayCount >= DAY_FOLDER_MIN) "$month/${dayName(d)}" else month
}

/** Whether name is d's day folder's: "DD-MM-YYYY" or "DD-MM-YYYY <anything>", any case. */
private fun isDayFolderName(name: String, d: LocalDate): Boolean {
    val day = fold(dayName(d))
    return fold(name) == day || fold(name).startsWith("$day ")
}

/**
 * The day folder for d already under root (relative POSIX), if any: a folder
 * in d's month folder (found without regard to case) named "DD-MM-YYYY" or
 * "DD-MM-YYYY <anything>"; of several, the first by name. Null if none.
 */
fun existingDayFolder(root: File, d: LocalDate): String? {
    val month = resolveExistingDir(root, dateTarget(d, 0))
    val names = File(root, month).listFiles()
        ?.filter { isDayFolderName(it.name, d) && it.isDirectory }
        ?.map { it.name }
        ?.sortedWith(compareBy({ fold(it) }, { it }))
        ?: return null
    return names.firstOrNull()?.let { "$month/$it" }
}

/** Whether the file rel sits in a day folder of its own date d, named or
 * not, in d's month folder: it is in place there, never moved to another. */
internal fun inDayFolderOf(rel: String, d: LocalDate?): Boolean {
    if (d == null) return false
    val parent = rel.substringBeforeLast('/', "")
    val month = parent.substringBeforeLast('/', "")
    val folder = parent.substringAfterLast('/')
    return fold(month) == fold(dateTarget(d, 0)) && isDayFolderName(folder, d)
}

/** d's day folder named name ("YYYY/MM-Month/DD-MM-YYYY name"), the name
 * cleaned as folder names are; null if it cleans to nothing. */
private fun namedDayFolder(d: LocalDate, name: String): String? {
    val trimmed = name.trim()
    if (trimmed.trimEnd('.', ' ').isEmpty()) return null
    val folder = fitName("${dayName(d)} ${safeName(trimmed)}", FOLDER_NAME_MAX, FOLDER_NAME_MAX_BYTES)
    return "${dateTarget(d, 0)}/$folder"
}

/**
 * The day-folder rule for files dated by dates: for a date d, the day folder
 * (relative POSIX) the files dated d go in, or null if they go loose in the
 * month folder. A day folder of d already under root takes them, whatever
 * their count; otherwise they go in "DD-MM-YYYY" when 3 or more share d.
 */
fun dayFolderRule(root: File, files: List<String>, dates: Map<String, LocalDate?>): (LocalDate) -> String? {
    val dayCounts = files.mapNotNull { dates[it] }.groupingBy { it }.eachCount()
    val dayFolders = HashMap<LocalDate, String?>()
    return { d ->
        dayFolders.getOrPut(d) {
            existingDayFolder(root, d)
                ?: if ((dayCounts[d] ?: 0) >= DAY_FOLDER_MIN) dateTarget(d, DAY_FOLDER_MIN) else null
        }
    }
}

/**
 * Plan the date-mode moves for files (relative POSIX paths under root).
 *
 * names gives busy days their names: such a day's files go to
 * "YYYY/MM-Month/DD-MM-YYYY <name>", unless a day folder of that date already
 * exists (it takes them, as for any day). A name that cleans to nothing
 * leaves the day unnamed.
 */
fun planDate(root: File, files: List<String>, dates: Map<String, LocalDate?>,
             names: Map<LocalDate, String> = emptyMap()): Plan {
    val dayFolderOf = dayFolderRule(root, files, dates)
    val named = HashMap<LocalDate, String>()
    for ((d, name) in names) {
        val folder = namedDayFolder(d, name)
        if (folder != null && existingDayFolder(root, d) == null) named[d] = folder
    }
    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val months = HashSet<String>()
    val days = HashSet<String>()
    val namedDays = HashSet<LocalDate>()
    var noDate = 0
    var unchanged = 0

    for (rel in files) {
        val d = dates[rel]
        val day = if (d == null) null else named[d] ?: dayFolderOf(d)
        val target = day ?: dateTarget(d, 0)
        val parent = rel.substringBeforeLast('/', "")
        val name = rel.substringAfterLast('/')
        if (parent.lowercase() == target.lowercase() || inDayFolderOf(rel, d)) {
            unchanged += 1
            continue
        }
        moves.add(Move(rel, allocator.allocate("$target/$name")))
        if (d == null) {
            noDate += 1
        } else {
            months.add(dateTarget(d, 0))
            if (day != null) days.add(fold(day))
            if (d in named) namedDays.add(d)
        }
    }

    val summary = ArrayList<String>()
    summary.add("${moves.size} files → ${months.size} month folders, ${days.size} day folders, $noDate No Date")
    if (namedDays.isNotEmpty()) {
        summary.add("${namedDays.size} busy day${if (namedDays.size == 1) "" else "s"} named")
    }
    if (unchanged > 0) summary.add("$unchanged already in place")
    return Plan("date", moves, summary, unchanged)
}

/** A Date run's scan: the files (relative POSIX paths under root) and each
 * one's date (null if it has none). */
data class DateScan(val root: File, val files: List<String>, val dates: Map<String, LocalDate?>)

/**
 * The busy days of scan, oldest first, each with all its files (photos and
 * videos, in scan order): days with at least BUSY_DAY_MIN_PHOTOS photos
 * (videos don't count) and no day folder under root yet (that day's files
 * join it, unasked).
 */
fun busyDays(scan: DateScan): Map<LocalDate, List<String>> {
    val photos = scan.files.filter { kind(it) == Kind.PHOTO }.mapNotNull { scan.dates[it] }
        .groupingBy { it }.eachCount()
    val days = LinkedHashMap<LocalDate, List<String>>()
    for (d in photos.filter { it.value >= BUSY_DAY_MIN_PHOTOS }.keys.sorted()) {
        if (existingDayFolder(scan.root, d) == null) {
            days[d] = scan.files.filter { scan.dates[it] == d }
        }
    }
    return days
}

/** Scan root and date every file. Null if cancelled. progress(i, total) is
 * called after each file is dated. */
fun prepareDateScan(root: File, includeSubfolders: Boolean, reader: DateReader,
                    progress: (Int, Int) -> Unit = { _, _ -> },
                    cancel: () -> Boolean = { false }): DateScan? {
    val files = scan(root, includeSubfolders, cancel)
    val today = LocalDate.now()
    val dates = HashMap<String, LocalDate?>()
    for ((i, rel) in files.withIndex()) {
        if (cancel()) return null
        dates[rel] = findDate(File(root, rel), reader, today)
        progress(i + 1, files.size)
    }
    if (cancel()) return null
    return DateScan(root, files, dates)
}
