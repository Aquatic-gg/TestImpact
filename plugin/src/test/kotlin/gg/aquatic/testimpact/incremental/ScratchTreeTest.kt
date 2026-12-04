package gg.aquatic.testimpact.incremental

import org.junit.jupiter.api.io.TempDir
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScratchTreeTest {

    @TempDir
    lateinit var temp: Path

    private fun link(link: Path, target: Path) {
        if (System.getProperty("os.name").orEmpty().startsWith("Windows")) {
            val process = ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start()
            val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
            assertEquals(0, process.waitFor(), "mklink failed: $output")
        } else {
            Files.createSymbolicLink(link, target)
        }
    }

    @Test
    fun `a tree is deleted with everything in it`() {
        val root = temp.resolve("tree")
        Files.createDirectories(root.resolve("a/b"))
        Files.writeString(root.resolve("a/b/c.txt"), "x")
        Files.writeString(root.resolve("d.txt"), "x")

        ScratchTree.delete(root)

        assertFalse(Files.exists(root))
    }

    @Test
    fun `an interrupted delete does not throw and keeps the interrupt flag`() {
        val root = temp.resolve("tree")
        Files.createDirectories(root)
        val locked = root.resolve("locked.txt")
        Files.writeString(locked, "x")
        val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
        if (!windows) root.toFile().setWritable(false)
        try {
            val held = if (windows) RandomAccessFile(locked.toFile(), "r") else null
            try {
                Thread.currentThread().interrupt()
                ScratchTree.delete(root)
                assertTrue(Thread.currentThread().isInterrupted)
            } finally {
                Thread.interrupted()
                held?.close()
            }
        } finally {
            if (!windows) root.toFile().setWritable(true)
        }
    }

    @Test
    fun `a junction or symlink inside the tree is removed without touching the folder it points at`() {
        val outside = temp.resolve("outside")
        Files.createDirectories(outside.resolve("deep"))
        Files.writeString(outside.resolve("keep.txt"), "keep")
        Files.writeString(outside.resolve("deep/keep.txt"), "keep")
        val root = temp.resolve("tree")
        Files.createDirectories(root.resolve("sub"))
        Files.writeString(root.resolve("sub/own.txt"), "x")
        link(root.resolve("sub/exit"), outside)

        ScratchTree.delete(root)

        assertFalse(Files.exists(root))
        assertTrue(Files.isDirectory(outside))
        assertEquals("keep", Files.readString(outside.resolve("keep.txt")))
        assertEquals("keep", Files.readString(outside.resolve("deep/keep.txt")))
    }
}
