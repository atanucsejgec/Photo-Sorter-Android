package com.atanu.photosorter.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/*
 * Read the text tags of MP4 and MOV videos: camera make and model, and place.
 *
 * A video is a tree of boxes. Only box headers are read, by seeking, plus the
 * payloads of the few boxes that hold tags; the video data is never touched.
 * The tags come from:
 *
 * - moov/udta: the text boxes ©xyz (ISO 6709 location), ©mak and ©mod;
 * - moov/meta and moov/udta/meta: a keys box naming the tags (such as
 *   "com.apple.quicktime.make") and an ilst box with their values. An ilst
 *   item's type is the 1-based number of its key; without a keys box the
 *   item's own four-character type is its name.
 *
 * Only UTF-8 values become tags. Anything malformed ends the reading.
 */

const val MP4_META_MAX = 4 * 1024 * 1024

private val UDTA_TEXT = setOf("©xyz", "©mak", "©mod")
private val META_CHILDREN = setOf("hdlr", "keys", "ilst")
private const val UTF8_TYPE = 1L

private class Malformed : Exception()

private data class Box(val type: String, val start: Long, val end: Long)

private class Reader(private val file: RandomAccessFile, private var left: Long) {
    /** Each box from at up to end. Fewer than 8 bytes left over end the list. */
    fun boxes(from: Long, end: Long): List<Box> {
        val found = ArrayList<Box>()
        var at = from
        while (end - at >= 8) {
            file.seek(at)
            val head = read(8)
            var size = ByteBuffer.wrap(head).int.toLong() and 0xFFFFFFFFL
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var start = at + 8
            if (size == 1L) { // a 64-bit size follows the type
                size = ByteBuffer.wrap(read(8)).long
                start = at + 16
                if (size < 16) throw Malformed()
            } else if (size == 0L) { // runs to the end of its parent
                size = end - at
            } else if (size < 8) {
                throw Malformed()
            }
            if (at + size > end) throw Malformed()
            found.add(Box(type, start, at + size))
            at += size
        }
        return found
    }

    fun peek(at: Long, n: Int): ByteArray {
        file.seek(at)
        return read(n)
    }

    /** The bytes from start to end, or null when that would pass the budget. */
    fun payload(start: Long, end: Long): ByteArray? {
        if (end - start > left) return null
        left -= end - start
        file.seek(start)
        return read((end - start).toInt())
    }

    private fun read(n: Int): ByteArray {
        val raw = ByteArray(n)
        try {
            file.readFully(raw)
        } catch (e: java.io.EOFException) {
            throw Malformed()
        }
        return raw
    }
}

/**
 * The video's text tags, by name ("©xyz", "com.apple.quicktime.make", ...).
 *
 * Reads at most MP4_META_MAX bytes of payload. A malformed file gives the
 * tags read before the fault (often none); an unreadable one gives none.
 * Never throws.
 */
fun mp4Tags(path: File): Map<String, String> {
    val tags = LinkedHashMap<String, String>()
    try {
        RandomAccessFile(path, "r").use { file ->
            val reader = Reader(file, MP4_META_MAX.toLong())
            val moov = reader.boxes(0, file.length()).firstOrNull { it.type == "moov" } ?: return tags
            for (box in reader.boxes(moov.start, moov.end)) {
                if (box.type == "udta") readUdta(reader, box, tags)
                else if (box.type == "meta") readMeta(reader, box, tags)
            }
        }
    } catch (e: Exception) {
        // malformed or unreadable: whatever was read so far
    }
    return tags
}

private fun readUdta(reader: Reader, udta: Box, tags: MutableMap<String, String>) {
    for (box in reader.boxes(udta.start, udta.end)) {
        if (box.type in UDTA_TEXT) {
            reader.payload(box.start, box.end)?.let(::udtaText)?.let { tags.putIfAbsent(box.type, it) }
        } else if (box.type == "meta") {
            readMeta(reader, box, tags)
        }
    }
}

/** A user-data text box's text: 16-bit length, 16-bit language, text. */
private fun udtaText(raw: ByteArray): String? {
    if (raw.size < 4) return null
    val length = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
    if (raw.size < 4 + length) return null
    return utf8(raw, 4, 4 + length)
}

/** A meta box: QuickTime style (children straight away) or ISO style (4
 * bytes of version and flags first), told apart by its first child. */
private fun readMeta(reader: Reader, meta: Box, tags: MutableMap<String, String>) {
    var start = meta.start
    if (meta.end - start >= 8 &&
        String(reader.peek(start, 8), 4, 4, Charsets.ISO_8859_1) !in META_CHILDREN) start += 4
    var names: List<String?>? = null
    var ilst: ByteArray? = null
    for (box in reader.boxes(start, meta.end)) {
        if (box.type == "keys") {
            names = reader.payload(box.start, box.end)?.let(::keyNames) ?: emptyList()
        } else if (box.type == "ilst") {
            ilst = reader.payload(box.start, box.end)
        }
    }
    if (ilst != null) readIlst(ilst, names, tags)
}

private fun u32(raw: ByteArray, at: Int): Long = ByteBuffer.wrap(raw, at, 4).int.toLong() and 0xFFFFFFFFL

/** A keys box's names, in order (null for one that is not UTF-8). */
private fun keyNames(raw: ByteArray): List<String?> {
    val names = ArrayList<String?>()
    if (raw.size < 8) return names
    val count = u32(raw, 4)
    var pos = 8
    while (names.size < count && pos + 8 <= raw.size) {
        val size = u32(raw, pos)
        if (size < 8 || pos + size > raw.size) break
        names.add(utf8(raw, pos + 8, pos + size.toInt())) // after size and namespace
        pos += size.toInt()
    }
    return names
}

/** (type bytes, payload start, payload end) of the boxes laid end to end in
 * raw[from, to); stops at a bad size. */
private fun innerBoxes(raw: ByteArray, from: Int, to: Int): List<Triple<Int, Int, Int>> {
    val found = ArrayList<Triple<Int, Int, Int>>()
    var pos = from
    while (pos + 8 <= to) {
        val size = u32(raw, pos)
        if (size < 8 || pos + size > to) break
        found.add(Triple(pos + 4, pos + 8, pos + size.toInt()))
        pos += size.toInt()
    }
    return found
}

/** Each item's first UTF-8 value, named by its key (or by its own type). */
private fun readIlst(raw: ByteArray, names: List<String?>?, tags: MutableMap<String, String>) {
    for ((typeAt, start, end) in innerBoxes(raw, 0, raw.size)) {
        val name = if (names == null) {
            String(raw, typeAt, 4, Charsets.ISO_8859_1)
        } else {
            val index = u32(raw, typeAt)
            if (index in 1..names.size) names[index.toInt() - 1] else null
        }
        val text = firstUtf8(raw, start, end)
        if (name != null && text != null) tags.putIfAbsent(name, text)
    }
}

/** An ilst item's first data box holding UTF-8: type indicator, locale, value. */
private fun firstUtf8(raw: ByteArray, from: Int, to: Int): String? {
    for ((typeAt, start, end) in innerBoxes(raw, from, to)) {
        if (String(raw, typeAt, 4, Charsets.ISO_8859_1) == "data" && end - start >= 8 &&
            u32(raw, start) == UTF8_TYPE) {
            utf8(raw, start + 8, end)?.let { return it }
        }
    }
    return null
}

private fun utf8(raw: ByteArray, from: Int, to: Int): String? = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(raw, from, to - from)).toString()
} catch (e: CharacterCodingException) {
    null
}
