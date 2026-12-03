package gg.aquatic.testimpact.gradle.internal

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectPlacesTest {
    private val directories = mapOf(
        ":" to File("repo"), ":a" to File("repo/a"), ":a:child" to File("repo/a/child"), ":a:moved" to File("repo/elsewhere/moved"),
        ":b" to File("repo/b"), ":flat" to File("repo/a/flat"), ":out" to File("outside/out"),
    )
    private val scripts = directories.mapValues { (path, directory) -> File(directory, if (path == ":b") "b.gradle.kts" else "build.gradle.kts") }
    private val places = ProjectPlaces(directories, scripts)
    private val relativize = { file: File -> file.invariantSeparatorsPath.takeIf { it.startsWith("repo") }?.removePrefix("repo")?.removePrefix("/") }

    @Test
    fun `the scripts below a directory are those of the projects in it and of the projects below them by path`() {
        val below = places.scriptsBelow("a", relativize)
        assertEquals(listOf("a/build.gradle.kts", "a/child/build.gradle.kts", "elsewhere/moved/build.gradle.kts", "a/flat/build.gradle.kts"), below)
        assertEquals(listOf("b/b.gradle.kts"), places.scriptsBelow("b", relativize))
        assertEquals(listOf("elsewhere/moved/build.gradle.kts"), places.scriptsBelow("elsewhere", relativize))
        assertEquals(emptyList(), places.scriptsBelow("c", relativize))
    }

    @Test
    fun `a script outside the repository is listed as unknown`() {
        val outside = ProjectPlaces(mapOf(":a" to File("repo/a")), mapOf(":a" to File("outside/a.gradle.kts")))
        assertEquals(listOf<String?>(null), outside.scriptsBelow("a", relativize))
    }

    @Test
    fun `the modules are the directories of every project but the root, the ones outside the repository left out`() {
        assertEquals(listOf("a", "a/child", "elsewhere/moved", "b", "a/flat"), places.modules(relativize))
        assertEquals(scripts.values.toList(), places.buildFiles)
    }
}
