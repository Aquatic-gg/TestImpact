package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.seed.ResourceFacts
import kotlin.test.Test
import kotlin.test.assertEquals

class OtherResourcesTest {

    private val entries = listOf("api/quota.properties", "api/limits.properties", "top.txt", "x/y/z.yml")
        .map { ResourceFacts(it, emptyList(), false) }

    private fun seeds(vararg paths: String, onRoot: List<ResourceFacts> = entries): List<List<String>> =
        OtherResources.seeds(listOf(OtherChange("change", paths.toList())), onRoot).map { it.resources }

    @Test
    fun `a path ending with an entry seeds that entry`() {
        assertEquals(listOf(listOf("api/quota.properties")), seeds("config/api/quota.properties"))
    }

    @Test
    fun `a rename seeds the side that is gone so that the missing entry forces a full run`() {
        assertEquals(
            listOf(listOf("api/limits.properties", "api/quota.properties")),
            seeds("config/api/limits.properties", "config/api/quota.properties", onRoot = entries.filter { it.path != "api/limits.properties" }),
        )
        assertEquals(
            listOf(listOf("api/gone.properties", "api/quota.properties")),
            seeds("config/api/gone.properties", "config/api/quota.properties"),
        )
    }

    @Test
    fun `a rename into another directory seeds the old side by its whole path`() {
        assertEquals(
            listOf(listOf("old/place.txt", "top.txt")),
            seeds("old/place.txt", "new/top.txt"),
        )
    }

    @Test
    fun `a delete of a file in the directory of an entry seeds its tail from that directory`() {
        assertEquals(listOf(listOf("api/gone.properties")), seeds("config/api/gone.properties"))
        assertEquals(listOf(listOf("x/y/old.yml")), seeds("conf/x/y/old.yml"))
    }

    @Test
    fun `a path with no entry and no entry directory seeds nothing`() {
        assertEquals(emptyList(), seeds("docs/readme.md", "README.md"))
        assertEquals(emptyList(), seeds("config/xapi/other.properties"))
    }

    @Test
    fun `backslashes and a leading slash are normalised`() {
        assertEquals(listOf(listOf("api/quota.properties")), seeds("\\config\\api\\quota.properties"))
    }

    @Test
    fun `an entry that only a source folder holds counts for nothing`() {
        assertEquals(emptyList(), seeds("config/api/quota.properties", "config/api/gone.properties", onRoot = entries.map { it.copy(onClassRoot = false) }))
    }
}
