package gg.aquatic.testimpact.docs

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocsLinksTest {

    @TempDir
    lateinit var scratch: Path

    @Test
    fun `every link and anchor of the readme, the changelog and the wiki resolves`() {
        val problems = DocsLinkChecker(docsRoot()).problems()

        assertEquals(emptyList(), problems, "broken documentation links:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `the sidebar and the readme link every wiki page`() {
        val checker = DocsLinkChecker(docsRoot())
        val pages = checker.wikiPages().map { it.fileName.toString().removeSuffix(".md") }.filterNot { it.startsWith("_") }
        assertTrue(pages.containsAll(listOf("Home", "Getting-started", "Known-gaps")), "wiki pages: $pages")

        val sidebar = checker.linksOf(docsRoot().resolve("docs/wiki/_Sidebar.md")).map { it.second.substringBefore('#').removeSuffix(".md") }
        assertEquals(pages.sorted(), sidebar.filter { it in pages }.distinct().sorted(), "pages the sidebar does not link")

        val readme = checker.linksOf(docsRoot().resolve("README.md")).map { it.second.substringBefore('#').substringAfterLast('/') }
        assertEquals(emptyList(), (pages - "Home").filterNot { it in readme }, "pages the README does not link")
    }

    @Test
    fun `a broken file, anchor or wiki page is reported`() {
        write("README.md", "# T\n\n[a](gone.md) [b](docs/wiki/Home.md#nope) [c](https://github.com/Aquatic-gg/TestImpact/wiki/Missing) [d](#t)\n")
        write("docs/wiki/Home.md", "# Home\n\n## Same\n\n## Same\n\n[ok](Home.md#same-1) [bad](Home.md#same-2)\n")

        val problems = DocsLinkChecker(scratch).problems()

        assertEquals(4, problems.size, problems.joinToString("\n"))
        assertTrue(problems.any { it.startsWith("README.md:3  gone.md  no such file") }, problems.toString())
        assertTrue(problems.any { it.startsWith("README.md:3  docs/wiki/Home.md#nope  no heading") }, problems.toString())
        assertTrue(problems.any { it.contains("wiki/Missing  no wiki page Missing.md") }, problems.toString())
        assertTrue(problems.any { it.startsWith("docs/wiki/Home.md:7  Home.md#same-2") }, problems.toString())
    }

    @Test
    fun `links in code are not checked and headings follow the github rules`() {
        write("README.md", "# T\n\n`[x](none.md)`\n\n```\n[y](none.md)\n# Not a heading\n```\n\n## JSON schema, version 1\n\n[z](#json-schema-version-1)\n")

        assertEquals(emptyList(), DocsLinkChecker(scratch).problems())
    }

    private fun write(name: String, text: String) {
        val file = scratch.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun docsRoot(): Path =
        Path.of(requireNotNull(System.getProperty("testimpact.docsRoot")) { "testimpact.docsRoot is not set" })
}
