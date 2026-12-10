package com.atanu.photosorter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ScannerTest {
    @Test
    fun `kind goes by extension in any case`() {
        assertEquals(Kind.PHOTO, kind("a/b/IMG.JPG"))
        assertEquals(Kind.PHOTO, kind("x.heic"))
        assertEquals(Kind.VIDEO, kind("clip.Mp4"))
        assertNull(kind("notes.txt"))
        assertNull(kind(".jpg"))
        assertNull(kind("noext"))
    }

    @Test
    fun `top level only`() {
        val root = tempDir()
        root.touch("b.jpg"); root.touch("a.mp4"); root.touch("notes.txt"); root.touch("sub/c.jpg")
        assertEquals(listOf("a.mp4", "b.jpg"), scan(root, false))
    }

    @Test
    fun `with subfolders`() {
        val root = tempDir()
        root.touch("b.jpg"); root.touch("sub/c.jpg"); root.touch("sub/deep/d.png")
        assertEquals(listOf("b.jpg", "sub/c.jpg", "sub/deep/d.png"), scan(root, true))
    }

    @Test
    fun `skips app folders hidden folders and Android`() {
        val root = tempDir()
        root.touch("keep.jpg")
        for (folder in listOf("Duplicates", "repeated SHOTS", "Bad Photos", "Originals Before Compress",
            "Info Removed", ".photosort", ".hidden")) {
            root.touch("$folder/x.jpg")
            root.touch("sub/$folder/x.jpg")
        }
        root.touch(".hidden.jpg")
        root.touch("Android/data/app/x.jpg")
        root.touch("Android/media/com.whatsapp/x.jpg")
        root.touch("sub/Android/y.jpg")
        assertEquals(listOf("keep.jpg", "sub/Android/y.jpg"), scan(root, true))
        // A folder picked inside Android/media is scanned.
        assertEquals(listOf("x.jpg"), scan(File(root, "Android/media/com.whatsapp"), true))
    }

    @Test
    fun `skips symlinks`() {
        val root = tempDir()
        val real = root.touch("real.jpg")
        Files.createSymbolicLink(File(root, "link.jpg").toPath(), real.toPath())
        val other = tempDir().also { it.touch("in.jpg") }
        Files.createSymbolicLink(File(root, "linkdir").toPath(), other.toPath())
        assertEquals(listOf("real.jpg"), scan(root, true))
    }

    @Test
    fun `stops when cancelled`() {
        val root = tempDir()
        root.touch("a.jpg")
        assertEquals(emptyList<String>(), scan(root, true) { true })
    }
}
