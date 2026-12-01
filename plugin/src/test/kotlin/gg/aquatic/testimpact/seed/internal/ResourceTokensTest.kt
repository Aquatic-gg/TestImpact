package gg.aquatic.testimpact.seed.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResourceTokensTest {

    private fun scan(text: String): List<String> = ResourceTokens.scan(text.toByteArray(Charsets.ISO_8859_1))

    @Test
    fun `UTF-16 text is told by its byte order mark or its NULs and decoded for both scans, other content is not`() {
        val text = "k=com.acme.A\nf=core/x.yml\n"
        val encodings = listOf(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE),
            byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE),
            text.toByteArray(Charsets.UTF_16LE),
            text.toByteArray(Charsets.UTF_16BE),
            "k=com.acme.A é €\nf=core/x.yml\n".toByteArray(Charsets.UTF_16LE),
        )
        for (bytes in encodings) {
            assertTrue(ResourceTokens.isUtf16(bytes))
            val decoded = assertNotNull(ResourceTokens.fromUtf16(bytes))
            assertEquals(listOf("com.acme.A", "x.yml"), ResourceTokens.scan(decoded))
            assertEquals(listOf("core/x.yml"), ResourceTokens.paths(decoded))
        }
        assertEquals(emptyList(), ResourceTokens.scan(text.toByteArray(Charsets.UTF_16LE)), "the byte scan alone finds nothing")
        assertFalse(ResourceTokens.isUtf16(text.toByteArray()))
        assertFalse(ResourceTokens.isUtf16(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0, 'a'.code.toByte(), '/'.code.toByte())))
        assertFalse(ResourceTokens.isUtf16("core/x.yml".toByteArray(Charsets.UTF_32LE)))
        assertNull(ResourceTokens.fromUtf16(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0, 1, 0)), "a NUL or a control character is no text")
        assertNull(ResourceTokens.fromUtf16(text.toByteArray()))
    }

    @Test
    fun `finds nested names with dollars and tokens at the file start and end`() {
        assertEquals(
            listOf("a.b.Outer\$Inner", "p.q.End", "p.q.Start"),
            scan("p.q.Start: x\nclass: a.b.Outer\$Inner\nlast=p.q.End"),
        )
    }

    @Test
    fun `a name without a dot is not a token and a trailing dot is not part of it`() {
        assertEquals(emptyList(), scan("main: Plain\nname"))
        assertEquals(listOf("a.b"), scan("end of a.b."))
    }

    @Test
    fun `tokens are sorted and distinct`() {
        assertEquals(listOf("a.b", "c.d"), scan("c.d a.b c.d a.b"))
    }

    @Test
    fun `a scan with a limit stops once it found more than the limit`() {
        val bytes = (0 until 1_000).joinToString(" ") { "$it.5 dir/f$it.yml" }.toByteArray()
        assertEquals(3, ResourceTokens.scan(bytes, limit = 2).size)
        assertEquals(3, ResourceTokens.paths(bytes, limit = 2).size)
        assertEquals(2_000, ResourceTokens.scan(bytes).size, "numbers and file names")
    }

    @Test
    fun `a token over 512 characters is dropped and 512 is kept`() {
        val kept = "a." + "b".repeat(510)
        val dropped = "a." + "b".repeat(511)

        assertEquals(listOf(kept), scan("$kept $dropped"))
    }

    @Test
    fun `non-ascii and binary bytes end a token and are never decoded`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0, 'a'.code.toByte(), '.'.code.toByte(), 'b'.code.toByte(), 0xC3.toByte(), 0xA9.toByte(), 'c'.code.toByte(), '.'.code.toByte(), 'd'.code.toByte())

        assertEquals(listOf("a.b", "c.d"), ResourceTokens.scan(bytes))
    }

    @Test
    fun `empty input has no tokens`() {
        assertEquals(emptyList(), ResourceTokens.scan(ByteArray(0)))
    }

    private fun paths(text: String): List<String> = ResourceTokens.paths(text.toByteArray(Charsets.ISO_8859_1))

    @Test
    fun `paths are the runs with a slash in any notation, sorted and distinct`() {
        assertEquals(
            listOf("C:\\work\\conf\\a.yml", "classpath:core/limits.yml", "conf/app-*.xml", "https://acme.com/a"),
            paths("config: classpath:core/limits.yml\nlog=conf/app-*.xml other\nconf/app-*.xml C:\\work\\conf\\a.yml https://acme.com/a"),
        )
        assertEquals(listOf("\${base}/x", "dir/%s.json"), paths("path=dir/%s.json, other=\${base}/x"))
    }

    @Test
    fun `a name with a dot is a path only beside a character a token cannot hold`() {
        assertEquals(listOf("rate-limits.yml"), paths("file: rate-limits.yml"))
        assertEquals(listOf("*.yml", "app-%s.properties"), paths("include: *.yml, app-%s.properties"))
        assertEquals(emptyList(), paths("main: a.b.C\nother: p.Outer\$Inner plain-word name"))
    }

    @Test
    fun `a closing tag is no path and trailing punctuation is not part of one`() {
        assertEquals(listOf("conf/a.xml"), paths("<path>conf/a.xml</path>"))
        assertEquals(listOf("com/acme/OrderMapper.xml"), paths("<mapper resource=\"com/acme/OrderMapper.xml\"/>"))
        assertEquals(listOf("conf/a.xml", "dir/sub"), paths("see conf/a.xml. and dir/sub: x"))
    }

    @Test
    fun `a path under 2 or over 512 characters is dropped and non-ascii bytes end one`() {
        val kept = "a/" + "b".repeat(510)
        val dropped = "c/" + "d".repeat(511)
        assertEquals(listOf(kept), paths("$kept $dropped / ."))
        val bytes = byteArrayOf('a'.code.toByte(), '/'.code.toByte(), 'b'.code.toByte(), 0xC3.toByte(), 0xA9.toByte(), 'c'.code.toByte(), '/'.code.toByte(), 'd'.code.toByte())
        assertEquals(listOf("a/b", "c/d"), ResourceTokens.paths(bytes))
        assertEquals(emptyList(), ResourceTokens.paths(ByteArray(0)))
    }

    @Test
    fun `descriptors are files under META-INF or with a text extension`() {
        assertTrue(ResourceTokens.isDescriptor("META-INF/services/p.Api"))
        assertTrue(ResourceTokens.isDescriptor("META-INF/anything.bin"))
        for (name in listOf("plugin.yml", "a/b/app.YAML", "x.properties", "c.json", "d.xml", "e.conf", "f.toml", "g.txt", "h.MF")) {
            assertTrue(ResourceTokens.isDescriptor(name), name)
        }
        for (name in listOf("META-INF/app.kotlin_module", "META-INF/CERT.SF", "META-INF/CERT.RSA", "META-INF/CERT.dsa", "META-INF/CERT.EC")) {
            assertFalse(ResourceTokens.isDescriptor(name), name)
        }
        for (name in listOf("img.png", "data.bin", "dir.txt/blob", "noextension", "a/b.class")) {
            assertFalse(ResourceTokens.isDescriptor(name), name)
        }
    }
}
