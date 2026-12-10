package com.atanu.photosorter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NamingTest {
    @Test
    fun `safe names`() {
        assertEquals("a_b_.jpg", safeName("a:b?.jpg"))
        assertEquals("Rahul", safeName("Rahul. "))
        assertEquals("_con", safeName("con"))
        assertEquals("_CON.txt", safeName("CON.txt"))
        assertEquals("_", safeName("  "))
        assertEquals("Atanu & Rahul", safeName("Atanu & Rahul"))
        assertEquals("_________", safeName("\\/:*?\"<>|"))
        assertEquals("a_b_c", safeName("a\u0000b\u001fc"))
        for (name in listOf("PRN", "aux", "Nul.jpg", "com1", "LPT9.tar.gz")) assertEquals("_$name", safeName(name))
        assertEquals("_CON .txt", safeName("CON .txt"))
        assertEquals("console", safeName("console"))
        assertEquals("com10", safeName("com10"))
        assertEquals("Rahul", safeName("  Rahul"))
        assertEquals("_", safeName("..."))
        assertEquals("_", safeName(""))
    }

    @Test
    fun `a free name is given as asked`() {
        assertEquals("2025/x.jpg", TargetAllocator(tempDir()).allocate("2025/x.jpg"))
    }

    @Test
    fun `a case twin counts as taken`() {
        val root = tempDir()
        root.touch("2025/IMG.jpg")
        assertEquals("2025/img (1).JPG", TargetAllocator(root).allocate("2025/img.JPG"))
    }

    @Test
    fun `earlier results count as taken`() {
        val alloc = TargetAllocator(tempDir())
        assertEquals("d/a.jpg", alloc.allocate("d/a.jpg"))
        assertEquals("d/a (1).jpg", alloc.allocate("d/a.jpg"))
        assertEquals("d/a (2).jpg", alloc.allocate("d/a.jpg"))
    }

    @Test
    fun `a name with no extension and a dot file`() {
        val root = tempDir()
        root.touch("d/README"); root.touch("d/.env")
        val alloc = TargetAllocator(root)
        assertEquals("d/README (1)", alloc.allocate("d/README"))
        assertEquals("d/.env (1)", alloc.allocate("d/.env"))
    }

    @Test
    fun `an existing folder keeps its spelling`() {
        val root = tempDir()
        root.touch("no date/a.jpg")
        assertEquals("no date", resolveExistingDir(root, "No Date"))
        assertEquals("no date/New", resolveExistingDir(root, "No Date/New"))
        assertEquals("no date/b.jpg", TargetAllocator(root).allocate("No Date/b.jpg"))
        assertEquals("no date/a (1).jpg", TargetAllocator(root).allocate("NO DATE/a.jpg"))
    }

    @Test
    fun `fold matches case and letter encoding`() {
        assertEquals(fold("KOLKATA"), fold("kolkata"))
        assertEquals(fold("é"), fold("é"))
    }

    @Test
    fun `fit name cuts cleanly`() {
        assertEquals("abc", fitName("abc", 10, 20))
        assertEquals("abcde", fitName("abcde. fgh", 6, 100)) // no dangling dot
        val bengali = "কলকাতা"
        assertEquals(bengali, fitName(bengali, 100, 200))
        val cut = fitName(bengali, 100, 10) // 3 bytes a character
        assertTrue(cut.toByteArray().size <= 10)
        assertTrue(bengali.startsWith(cut))
        assertEquals("_Duplicates", fitName("Duplicates", 100, 200)) // not a folder the scanner skips
    }
}
