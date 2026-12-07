package gg.aquatic.testimpact.change

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataFilesTest {

    @Test
    fun `an API dump is narrowed in an api folder or one below it`() {
        for (path in listOf("core/api/core.api", "api/x.api", "lib/api/jvm/lib.api", "lib/api/lib.klib.api", "CORE/API/CORE.API")) {
            assertTrue(DataFiles.isNarrowed(path), path)
        }
        assertTrue(DataFiles.isNarrowed("core\\api\\core.api"))
    }

    @Test
    fun `a file named like a dump elsewhere is not narrowed`() {
        for (path in listOf("api.api", "core/src/main/api/x.api", "core/Src/test/api/x.api", "core/docs/x.api", "core/api/deep/er/x.api", "core/api/x.json")) {
            assertFalse(DataFiles.isNarrowed(path), path)
        }
    }

    @Test
    fun `a dump under a configured source folder is not narrowed`() {
        assertFalse(DataFiles.isNarrowed(FileSnapshot("core/api/core.api", FileKind.OTHER, inSourceRoot = true)))
        assertTrue(DataFiles.isNarrowed(FileSnapshot("core/api/core.api", FileKind.OTHER)))
    }

    @Test
    fun `json of the jmh set is narrowed unless a code folder or the main set holds it`() {
        assertTrue(DataFiles.isNarrowed("core/src/jmh/budgets.json"))
        assertFalse(DataFiles.isNarrowed("core/src/jmh/kotlin/budgets.json"))
        assertFalse(DataFiles.isNarrowed("core/src/main/budgets.json"))
    }
}
