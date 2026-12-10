package com.atanu.photosorter.core

import java.io.File
import java.nio.file.Files

fun tempDir(): File = Files.createTempDirectory("photosorter").toFile()

fun File.touch(rel: String, text: String = "x"): File {
    val file = File(this, rel)
    file.parentFile.mkdirs()
    file.writeText(text)
    return file
}

/** Every file under this folder, as sorted relative POSIX paths. */
fun File.tree(): List<String> =
    walkTopDown().filter { it.isFile }.map { it.relativeTo(this).invariantSeparatorsPath }.sorted().toList()
