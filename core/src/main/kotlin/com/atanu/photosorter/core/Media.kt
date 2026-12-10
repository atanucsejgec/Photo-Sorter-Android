package com.atanu.photosorter.core

/** Media file kinds, decided by file extension. */
enum class Kind { PHOTO, VIDEO }

val PHOTO_EXTS: Set<String> = setOf(".jpg", ".jpeg", ".png", ".heic", ".heif", ".webp")
val VIDEO_EXTS: Set<String> = setOf(".mp4", ".mov", ".3gp", ".mkv")

/** The extension of a file name, lower-cased, with its dot; "" if it has none
 * (a name that only starts with a dot has none). */
fun extensionOf(path: String): String {
    val name = path.substringAfterLast('/')
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(dot).lowercase() else ""
}

/** PHOTO or VIDEO for a media file, or null for anything else. */
fun kind(path: String): Kind? = when (extensionOf(path)) {
    in PHOTO_EXTS -> Kind.PHOTO
    in VIDEO_EXTS -> Kind.VIDEO
    else -> null
}
