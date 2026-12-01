package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.seed.ResourceFacts
import kotlin.test.Test
import kotlin.test.assertEquals

class OtherResourcesTest {

    private val entries = listOf("api/quota.properties", "api/limits.properties", "top.txt", "x/y/z.yml")
        .map { ResourceFacts(it, emptyList(), false) }

    private fun seeds(vararg paths: String, onRoot: List<ResourceFacts> = entries): List<List<String>> =
        OtherResources.seeds(listOf(OtherChange("change", paths.toList(), emptyList())), onRoot).map { it.resources }

    private fun moved(from: String, to: String?, onRoot: List<ResourceFacts> = entries): List<List<String>> =
        OtherResources.seeds(listOf(OtherChange("change", listOfNotNull(from, to).sorted(), listOf(from))), onRoot)
            .map { it.resources }

    private val packageOnly = listOf(ResourceFacts("META-INF/MANIFEST.MF", emptyList(), false))

    @Test
    fun `a path ending with an entry seeds that entry`() {
        assertEquals(listOf(listOf("api/quota.properties")), seeds("config/api/quota.properties"))
    }

    @Test
    fun `an existing path that ends with no entry seeds nothing`() {
        assertEquals(emptyList(), seeds("docs/readme.md", "README.md"))
        assertEquals(emptyList(), seeds("config/xapi/other.properties"))
        assertEquals(emptyList(), seeds("config/api/new.properties"))
    }

    @Test
    fun `a rename seeds every tail of the side that is gone`() {
        assertEquals(
            listOf(listOf("api/limits.properties", "api/quota.properties", "config/api/limits.properties", "limits.properties")),
            moved("config/api/limits.properties", "config/api/quota.properties"),
        )
    }

    @Test
    fun `a move across directories seeds every tail of the old side`() {
        assertEquals(
            listOf(listOf("old/place.txt", "place.txt", "top.txt")),
            moved("old/place.txt", "new/top.txt"),
        )
        assertEquals(
            listOf(listOf("a/x.properties", "config/a/x.properties", "x.properties")),
            moved("config/a/x.properties", "config/b/x.properties"),
        )
    }

    @Test
    fun `a root level delete seeds the bare name`() {
        assertEquals(listOf(listOf("banner.txt", "config/banner.txt")), moved("config/banner.txt", null))
    }

    @Test
    fun `a delete of the only file of a directory seeds it although the roots hold no other entry`() {
        assertEquals(
            listOf(listOf("api/config/api/limits.properties", "api/limits.properties", "config/api/limits.properties", "limits.properties")),
            moved("api/config/api/limits.properties", null, onRoot = emptyList()),
        )
    }

    @Test
    fun `a delete in a directory that only classes use is seeded`() {
        assertEquals(
            listOf(listOf("api/limits.properties", "config/api/limits.properties", "limits.properties")),
            moved("config/api/limits.properties", null, onRoot = packageOnly),
        )
    }

    @Test
    fun `a deleted docs file is seeded because nothing proves the build did not copy it`() {
        assertEquals(listOf(listOf("docs/guide.md", "guide.md")), moved("docs/guide.md", null))
    }

    @Test
    fun `backslashes and a leading slash are normalised`() {
        assertEquals(listOf(listOf("api/quota.properties")), seeds("\\config\\api\\quota.properties"))
        assertEquals(listOf(listOf("banner.txt", "config/banner.txt")), moved("\\config\\banner.txt", null))
    }

    @Test
    fun `an entry that only a source folder holds counts for nothing`() {
        assertEquals(emptyList(), seeds("config/api/quota.properties", onRoot = entries.map { it.copy(onClassRoot = false) }))
    }
}
