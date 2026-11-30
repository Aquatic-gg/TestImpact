package gg.aquatic.testimpact.recall

import java.io.StringReader
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

/**
 * Test classes of JUnit XML reports. A nested class `Outer$Inner` counts as `Outer`, the unit the selection works on.
 * [executed] holds classes with at least one test that was not skipped; [failing] those with a failed or errored test.
 */
internal data class TestResults(val executed: Set<String>, val failing: Set<String>) {
    operator fun plus(other: TestResults): TestResults = TestResults(executed + other.executed, failing + other.failing)

    companion object {
        val EMPTY = TestResults(emptySet(), emptySet())

        fun parse(xml: String): TestResults {
            val factory = DocumentBuilderFactory.newInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                isXIncludeAware = false
                isExpandEntityReferences = false
            }
            val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val cases = document.getElementsByTagName("testcase")
            val executed = linkedSetOf<String>()
            val failing = linkedSetOf<String>()
            for (i in 0 until cases.length) {
                val case = cases.item(i) as? Element ?: continue
                val owner = case.getAttribute("classname").substringBefore('$')
                if (owner.isEmpty()) continue
                val children = (0 until case.childNodes.length).mapNotNull { case.childNodes.item(it) as? Element }
                if (children.any { it.tagName == "skipped" }) continue
                executed += owner
                if (children.any { it.tagName == "failure" || it.tagName == "error" }) failing += owner
            }
            return TestResults(executed, failing)
        }

        /** Every `TEST-*.xml` directly in [directory]; a missing directory is no results. */
        fun read(directory: Path): TestResults {
            if (!Files.isDirectory(directory)) return EMPTY
            val files = Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().let { name -> name.startsWith("TEST-") && name.endsWith(".xml") } }
                    .sorted().toList()
            }
            return files.fold(EMPTY) { total, file ->
                total + try {
                    parse(Files.readString(file))
                } catch (e: SAXException) {
                    throw IllegalStateException("Unreadable test report $file", e)
                }
            }
        }
    }
}
