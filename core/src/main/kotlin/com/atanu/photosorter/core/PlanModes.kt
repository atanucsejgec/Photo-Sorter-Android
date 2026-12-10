package com.atanu.photosorter.core

import java.io.File

/*
 * The plan modes that sort by what each file says about itself: Type /
 * source, Camera and Location.
 */

// ----- Type / source -------------------------------------------------------

const val CAMERA_PHOTOS = "Camera Photos"
const val SCREENSHOTS = "Screenshots"
const val WHATSAPP = "WhatsApp"
const val VIDEOS = "Videos"
const val OTHER = "Other"
val TYPE_FOLDERS: List<String> = listOf(CAMERA_PHOTOS, SCREENSHOTS, WHATSAPP, VIDEOS, OTHER)

// WhatsApp's own names: IMG-20250315-WA0036.jpg, or "WhatsApp Image 2025-03-15 at 10.15.00.jpeg".
private val WHATSAPP_NAME = Regex("^(IMG|VID|AUD|PTT|STK|DOC)-\\d{8}-WA\\d+", RegexOption.IGNORE_CASE)
private val NAME_GAPS = Regex("[\\s_-]")

/**
 * The folder (one of TYPE_FOLDERS) a photo or video belongs in. The first
 * rule that matches wins:
 * 1. a name in WhatsApp's style, or starting "WhatsApp" (any case): WhatsApp;
 * 2. a photo whose name says "screenshot" (any case; spaces, "_", "-" ignored),
 *    or a readable .png with no camera make or model: Screenshots;
 * 3. any other video: Videos;
 * 4. a photo with a camera make or model: Camera Photos;
 * 5. anything else, including photos that can't be read: Other.
 */
fun sourceOf(file: File, reader: PhotoInfoReader): String {
    val name = file.name
    val media = kind(name)
    if (WHATSAPP_NAME.containsMatchIn(name) || name.lowercase().startsWith("whatsapp")) return WHATSAPP
    if (media == Kind.PHOTO && "screenshot" in NAME_GAPS.replace(name.lowercase(), "")) return SCREENSHOTS
    if (media == Kind.VIDEO) return VIDEOS
    if (media != Kind.PHOTO) return OTHER
    if (cameraOf(file, reader) != null) return CAMERA_PHOTOS
    val readable = try {
        reader.readable(file)
    } catch (e: Exception) {
        false
    }
    if (extensionOf(name) == ".png" && readable) return SCREENSHOTS
    return OTHER
}

private fun parentOf(rel: String) = rel.substringBeforeLast('/', "")
private fun nameOf(rel: String) = rel.substringAfterLast('/')

fun planType(root: File, files: List<String>, sources: Map<String, String>): Plan {
    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val counts = HashMap<String, Int>()
    var unchanged = 0
    for (rel in files) {
        val folder = sources.getValue(rel)
        if (fold(parentOf(rel)) == fold(folder)) {
            unchanged += 1
            continue
        }
        moves.add(Move(rel, allocator.allocate("$folder/${nameOf(rel)}")))
        counts[folder] = (counts[folder] ?: 0) + 1
    }
    val summary = ArrayList<String>()
    if (moves.isNotEmpty()) {
        summary.add("${moves.size} files → " +
            TYPE_FOLDERS.filter { it in counts }.joinToString(", ") { "$it ${counts[it]}" })
    }
    if (unchanged > 0) summary.add("$unchanged already in place")
    return Plan("type", moves, summary, unchanged)
}

fun prepareTypePlan(root: File, includeSubfolders: Boolean, reader: PhotoInfoReader,
                    progress: (Int, Int) -> Unit = { _, _ -> }, cancel: () -> Boolean = { false }): Plan? {
    val (files, sources) = readEach(root, includeSubfolders, { sourceOf(it, reader) }, progress, cancel)
        ?: return null
    return planType(root, files, sources)
}

// ----- Camera --------------------------------------------------------------

/** folders gives each file's camera folder, "" for a file with no camera info. */
fun planCamera(root: File, files: List<String>, folders: Map<String, String>): Plan {
    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val used = HashSet<String>()
    var noCamera = 0
    var unchanged = 0
    for (rel in files) {
        val folder = folders.getValue(rel)
        if (folder.isEmpty()) {
            noCamera += 1
            continue
        }
        if (fold(parentOf(rel)) == fold(folder)) {
            unchanged += 1
            continue
        }
        val dst = allocator.allocate("$folder/${nameOf(rel)}")
        moves.add(Move(rel, dst))
        used.add(fold(parentOf(dst)))
    }
    val summary = ArrayList<String>()
    if (moves.isNotEmpty()) summary.add("${moves.size} files → ${used.size} camera folders")
    if (noCamera > 0) summary.add("$noCamera files have no camera info and stay where they are")
    if (unchanged > 0) summary.add("$unchanged already in place")
    return Plan("camera", moves, summary, unchanged)
}

fun prepareCameraPlan(root: File, includeSubfolders: Boolean, reader: PhotoInfoReader,
                      progress: (Int, Int) -> Unit = { _, _ -> }, cancel: () -> Boolean = { false }): Plan? {
    val (files, folders) = readEach(root, includeSubfolders,
        { cameraOf(it, reader)?.let { c -> cameraFolder(c.first, c.second) } ?: "" }, progress, cancel)
        ?: return null
    return planCamera(root, files, folders)
}

// ----- Location ------------------------------------------------------------

private fun placePart(name: String): String {
    if (name.none { it.isLetterOrDigit() }) return ""
    return fitName(name.trim(), FOLDER_NAME_MAX, FOLDER_NAME_MAX_BYTES)
}

/** The folder for a place: "<country>/<city>", the country alone with no
 * city; "" with no country. */
fun placeFolder(country: String, city: String): String {
    val c = placePart(country)
    val t = placePart(city)
    if (c.isEmpty()) return ""
    return if (t.isEmpty()) c else "$c/$t"
}

/** places gives each file's (country, city), null for a file with no location. */
fun planLocation(root: File, files: List<String>, places: Map<String, Pair<String, String>?>): Plan {
    val allocator = TargetAllocator(root)
    val moves = ArrayList<Move>()
    val countries = HashSet<String>()
    val cities = HashSet<String>()
    var noLocation = 0
    var unchanged = 0
    for (rel in files) {
        val folder = places[rel]?.let { placeFolder(it.first, it.second) } ?: ""
        if (folder.isEmpty()) {
            noLocation += 1
            continue
        }
        if (fold(parentOf(rel)) == fold(folder)) {
            unchanged += 1
            continue
        }
        val dst = allocator.allocate("$folder/${nameOf(rel)}")
        moves.add(Move(rel, dst))
        val target = fold(parentOf(dst))
        countries.add(target.substringBefore('/'))
        if ('/' in target) cities.add(target)
    }
    val summary = ArrayList<String>()
    if (moves.isNotEmpty()) summary.add("${moves.size} files → ${countries.size} countries, ${cities.size} cities")
    if (noLocation > 0) summary.add("$noLocation files have no location and stay where they are")
    if (unchanged > 0) summary.add("$unchanged already in place")
    return Plan("location", moves, summary, unchanged)
}

fun prepareLocationPlan(root: File, includeSubfolders: Boolean, reader: PhotoInfoReader, cities: Cities,
                        progress: (Int, Int) -> Unit = { _, _ -> }, cancel: () -> Boolean = { false }): Plan? {
    val (files, places) = readEach(root, includeSubfolders,
        { gpsOf(it, reader)?.let { p -> cities.placeOf(p.first, p.second) } }, progress, cancel)
        ?: return null
    return planLocation(root, files, places)
}
