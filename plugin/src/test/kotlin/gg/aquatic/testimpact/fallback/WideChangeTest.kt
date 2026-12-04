package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WideChangeTest {

    @Test
    fun `a share above the percent is wide and the share at it is not`() {
        assertFalse(WideChange.exceeds(selected = 7, candidates = 12, percent = 60, minClasses = 12))
        assertTrue(WideChange.exceeds(selected = 8, candidates = 12, percent = 60, minClasses = 12))
    }

    @Test
    fun `fewer candidates than the minimum are never wide`() {
        assertFalse(WideChange.exceeds(selected = 11, candidates = 11, percent = 1, minClasses = 12))
    }

    @Test
    fun `percent 100 is never wide`() {
        assertFalse(WideChange.exceeds(selected = 50, candidates = 50, percent = 100, minClasses = 0))
    }

    @Test
    fun `no candidates are not wide even with a zero minimum`() {
        assertFalse(WideChange.exceeds(selected = 0, candidates = 0, percent = 0, minClasses = 0))
    }

    @Test
    fun `a change in one module is never wide`() {
        assertFalse(WideChange.exceeds(selected = 20, candidates = 20, percent = 60, minClasses = 12, changedModules = 1))
        assertFalse(WideChange.exceeds(selected = 20, candidates = 20, percent = 60, minClasses = 12, changedModules = 0))
        assertTrue(WideChange.exceeds(selected = 20, candidates = 20, percent = 60, minClasses = 12, changedModules = 2))
    }

    @Test
    fun `modules are counted by the path before src or the directory outside one`() {
        fun source(path: String) = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot(path, FileKind.SOURCE), FileSnapshot(path, FileKind.SOURCE))
        assertEquals(1, WideChange.modules(listOf(source("a/src/main/java/A.java"), source("a/src/test/java/B.java"))))
        assertEquals(2, WideChange.modules(listOf(source("a/src/main/java/A.java"), source("b/src/main/java/B.java"))))
        assertEquals(2, WideChange.modules(listOf(source("a/X.java"), source("b/Y.java"))))
        assertEquals(1, WideChange.modules(listOf(source("a/X.java"), source("a/Y.java"))))
        assertEquals(0, WideChange.modules(emptyList()))
    }

    @Test
    fun `a package or resource folder named src does not split its module`() {
        fun source(path: String, className: String) =
            ChangedFile(ChangeStatus.MODIFIED, null, FileSnapshot(path, FileKind.SOURCE, classes = listOf(className)))
        fun resource(path: String, resourcePath: String) =
            ChangedFile(ChangeStatus.MODIFIED, null, FileSnapshot(path, FileKind.RESOURCE, resourcePath = resourcePath))
        assertEquals(1, WideChange.modules(listOf(source("a/src/main/kotlin/src/util/X.kt", "src.util.X"), source("a/src/main/kotlin/Y.kt", "Y"))))
        assertEquals(1, WideChange.modules(listOf(source("a/src/main/java/src/A.java", "src.A"), source("a/src/test/java/a/B.java", "a.B"))))
        assertEquals(1, WideChange.modules(listOf(resource("a/src/main/resources/src/x/r.txt", "src/x/r.txt"), source("a/src/main/java/A.java", "A"))))
        assertEquals(2, WideChange.modules(listOf(source("a/src/main/kotlin/src/util/X.kt", "src.util.X"), source("b/src/main/kotlin/Y.kt", "Y"))))
    }

    @Test
    fun `a module nested under a src folder is its own module`() {
        fun source(path: String) = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot(path, FileKind.SOURCE), FileSnapshot(path, FileKind.SOURCE))
        assertEquals(2, WideChange.modules(listOf(source("a/src/main/java/A.java"), source("a/src/b/src/main/java/B.java"))))
        assertEquals(1, WideChange.modules(listOf(source("a/src/b/src/main/java/B.java"), source("a/src/b/src/test/java/C.java"))))
        assertEquals(1, WideChange.modules(listOf(source("a/src/main/java/A.java"), source("a/src/test/resources/r.txt"))))
        assertEquals(2, WideChange.modules(listOf(source("src/main/java/A.java"), source("b/src/main/java/B.java"))))
    }

    @Test
    fun `build logic and other files do not count as modules`() {
        val logic = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot("b/build.gradle", FileKind.BUILD_LOGIC), FileSnapshot("b/build.gradle", FileKind.BUILD_LOGIC))
        val source = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot("a/src/main/java/A.java", FileKind.SOURCE), null)
        assertEquals(1, WideChange.modules(listOf(logic, source)))
    }

    @Test
    fun `a million candidates do not overflow`() {
        assertTrue(WideChange.exceeds(selected = 20_000_000, candidates = 1_000_000, percent = 1, minClasses = 1))
        assertFalse(WideChange.exceeds(selected = 10_000, candidates = 1_000_000, percent = 1, minClasses = 1))
    }
}
