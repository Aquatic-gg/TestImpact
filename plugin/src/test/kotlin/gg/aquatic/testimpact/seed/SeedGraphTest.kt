package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import gg.aquatic.testimpact.seed.internal.SeedFactsReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class SeedGraphTest {

    private fun cls(
        name: String,
        literals: List<String> = emptyList(),
        dynamic: Boolean = false,
        loads: Boolean = false,
        provides: List<ServiceProvision> = emptyList(),
        words: List<String> = emptyList(),
        mentions: List<String> = emptyList(),
    ) = SeedFacts(name, literals.sorted(), dynamic, loads, provides, words.sorted(), mentions.sorted())

    private fun res(
        path: String,
        tokens: List<String> = emptyList(),
        descriptor: Boolean = tokens.isNotEmpty(),
        paths: List<String> = emptyList(),
    ) = ResourceFacts(path, tokens.sorted(), descriptor || paths.isNotEmpty(), paths = paths.sorted())

    private fun graph(
        classes: List<SeedFacts> = emptyList(),
        resources: List<ResourceFacts> = emptyList(),
        rules: SeedRules = SeedRules.NONE,
    ) = SeedGraph.of(classes, resources, rules)

    private fun SeedGraph.pairs(node: String): List<Pair<String, SeedKind>> = dependents(node).map { it.from to it.kind }

    @Test
    fun `resource nodes are normalised`() {
        assertEquals("/a/b.txt", SeedGraph.resourceNode("a\\b.txt"))
        assertEquals("/a/b.txt", SeedGraph.resourceNode("/a/b.txt"))
        assertEquals("/a/b.txt", SeedGraph.resourceNode("a/b.txt"))
    }

    @Test
    fun `service kind from a module descriptor provides`() {
        val module = cls("module-info", provides = listOf(ServiceProvision("p.Api", listOf("q.Impl"))))
        assertEquals(listOf("p.Api" to SeedKind.SERVICE), graph(listOf(module)).pairs("q.Impl"))
    }

    @Test
    fun `service kind from a services file links the interface to the file`() {
        val g = graph(resources = listOf(res("META-INF/services/p.Api", listOf("q.Impl"))))
        assertEquals(listOf("p.Api" to SeedKind.SERVICE), g.pairs("/META-INF/services/p.Api"))
        assertEquals(listOf("/META-INF/services/p.Api" to SeedKind.DESCRIPTOR), g.pairs("q.Impl"))
    }

    @Test
    fun `class name kind from a literal`() {
        val g = graph(listOf(cls("h.Holder", listOf("t.Target")), cls("t.Target")))
        assertEquals(listOf("h.Holder" to SeedKind.CLASS_NAME), g.pairs("t.Target"))
    }

    @Test
    fun `class name kind from the element of an array descriptor literal`() {
        val bytes = ClassBytes()
        val self = bytes.classRef("h/Holder")
        bytes.string("[Lt.Target;")
        val facts = SeedFactsReader.read(bytes.classFile(self))
        val g = graph(listOf(facts, cls("t.Target")))
        assertEquals(listOf("h.Holder" to SeedKind.CLASS_NAME), g.pairs("t.Target"))
    }

    @Test
    fun `literals are normalised by one leading slash and a trailing dot`() {
        val g = graph(listOf(cls("h.Holder", listOf("/t.Target.")), cls("h.Other", listOf("x/t.Target"))))
        assertEquals(listOf("h.Holder" to SeedKind.CLASS_NAME), g.pairs("t.Target"))
    }

    @Test
    fun `package name kind reaches every class below the package`() {
        val g = graph(listOf(cls("h.Holder", listOf("p.scan")), cls("p.scan.A"), cls("p.scan.deep.B")))
        assertEquals(listOf("h.Holder" to SeedKind.PACKAGE_NAME), g.pairs("p.scan.A"))
        assertEquals(listOf("h.Holder" to SeedKind.PACKAGE_NAME), g.pairs("p.scan.deep.B"))
        assertEquals(emptyList(), g.pairs("p.other.C"))
    }

    @Test
    fun `a one segment package literal is ignored`() {
        val g = graph(listOf(cls("h.Holder", listOf("p")), cls("p.A"), cls("p.x.B")))
        assertEquals(emptyList(), g.pairs("p.A"))
        assertEquals(emptyList(), g.pairs("p.x.B"))
    }

    @Test
    fun `descriptor kind from a token naming a class or a package`() {
        val g = graph(
            listOf(cls("m.Main"), cls("k.sub.Other")),
            listOf(res("plugin.yml", listOf("m.Main", "k.sub")), res("binary.dat", descriptor = false)),
        )
        assertEquals(listOf("/plugin.yml" to SeedKind.DESCRIPTOR), g.pairs("m.Main"))
        assertEquals(listOf("/plugin.yml" to SeedKind.DESCRIPTOR), g.pairs("k.sub.Other"))
    }

    @Test
    fun `resource name kind matches slash bounded suffixes`() {
        val g = graph(
            listOf(
                cls("a.Abs", listOf("/x/y/z.txt")),
                cls("a.Rel", listOf("y/z.txt")),
                cls("a.Simple", listOf("z.txt")),
                cls("a.Partial", listOf("yz.txt")),
            ),
        )
        assertEquals(
            listOf("a.Abs", "a.Rel", "a.Simple").map { it to SeedKind.RESOURCE_NAME },
            g.pairs("/x/y/z.txt"),
        )
    }

    @Test
    fun `without a naming literal every loader may load the resource`() {
        val g = graph(listOf(cls("a.L1", loads = true), cls("a.L2", loads = true), cls("a.None")))
        assertEquals(listOf("a.L1", "a.L2").map { it to SeedKind.RESOURCE_LOADER }, g.pairs("/orphan.txt"))
    }

    @Test
    fun `a naming literal never hides the loaders`() {
        val g = graph(
            listOf(
                cls("a.Named", listOf("s.txt"), loads = true),
                cls("a.Builder", loads = true),
                cls("a.Plain", loads = true),
                cls("a.Holder", listOf("s.txt")),
            ),
        )
        assertEquals(
            listOf(
                "a.Builder" to SeedKind.RESOURCE_LOADER,
                "a.Holder" to SeedKind.RESOURCE_NAME,
                "a.Named" to SeedKind.RESOURCE_NAME,
                "a.Plain" to SeedKind.RESOURCE_LOADER,
            ),
            g.pairs("/s.txt"),
        )
    }

    @Test
    fun `an unrelated holder of a bare file name keeps the parameter loader`() {
        val g = graph(listOf(cls("a.JsonLoader", loads = true), cls("other.Thing", listOf("en.json"))))
        assertEquals(
            listOf("a.JsonLoader" to SeedKind.RESOURCE_LOADER, "other.Thing" to SeedKind.RESOURCE_NAME),
            g.pairs("/data/en.json"),
        )
    }

    @Test
    fun `dynamic packages reach every reflecting class outside them`() {
        val g = graph(
            listOf(cls("com.other.Loader", dynamic = true), cls("com.example.plugins.Foo"), cls("com.third.Plain")),
            rules = SeedRules.of(listOf("com.example.plugins"), emptyList()),
        )
        assertEquals(listOf("com.other.Loader" to SeedKind.DYNAMIC), g.pairs("com.example.plugins.Foo"))
        assertEquals(emptyList(), g.pairs("com.third.Plain"))
    }

    @Test
    fun `without a dynamic package a reflecting class elsewhere is not reached`() {
        val g = graph(listOf(cls("com.other.Loader", dynamic = true), cls("com.example.plugins.Foo")))
        assertEquals(emptyList(), g.pairs("com.example.plugins.Foo"))
    }

    @Test
    fun `a resource nobody names or loads is not attributed`() {
        val g = graph(listOf(cls("a.Plain"), cls("a.Holder", listOf("x/named.txt"))))
        assertFalse(g.isAttributed("/junit-platform.properties"))
        assertFalse(g.isAttributed("/mockito-extensions/org.mockito.plugins.MockMaker"))
        assertTrue(g.isAttributed("/x/named.txt"))
        assertTrue(g.isAttributed("a.Plain"))
        assertTrue(g.isAttributed("never.Scanned"))
    }

    @Test
    fun `a dotted bundle base name makes the resource unattributed`() {
        fun attributed(path: String, literal: String) =
            graph(listOf(cls("p.Reader", listOf(path, literal)))).isAttributed("/$path")
        assertTrue(attributed("api/limits.properties", "p.Other"))
        assertFalse(attributed("api/limits.properties", "api.limits"))
        assertFalse(attributed("config/api/limits.properties", "config.api.limits"))
        assertFalse(attributed("config/api/limits.properties", "api.limits"))
    }

    @Test
    fun `a bare word equal to the stem of a resource makes it unattributed`() {
        fun attributed(path: String, vararg words: String) =
            graph(listOf(cls("p.Reader", listOf(path)), cls("p.Words", words = words.toList()))).isAttributed("/$path")
        assertTrue(attributed("api/limits.properties"))
        assertTrue(attributed("api/limits.properties", "quota", "limit"))
        assertFalse(attributed("api/limits.properties", "limits"))
        assertFalse(attributed("config/api/limits.properties", "limits"))
    }

    @Test
    fun `words of one class on several roots are merged`() {
        val merged = graph(
            listOf(cls("p.A", listOf("api/limits.properties"), words = listOf("x1")), cls("p.A", words = listOf("limits"))),
        )
        assertFalse(merged.isAttributed("/api/limits.properties"))
    }

    @Test
    fun `a resource loader alone does not attribute a resource`() {
        val g = graph(listOf(cls("a.Loader", loads = true), cls("a.Holder", listOf("conf/app.xml"))))
        assertFalse(g.isAttributed("/logback-test.xml"))
        assertTrue(g.isAttributed("/conf/app.xml"))
        assertEquals(listOf("a.Loader" to SeedKind.RESOURCE_LOADER), g.pairs("/logback-test.xml"))
    }

    @Test
    fun `a literal links the resources whose path ends with it on a directory boundary but attributes only a full path`() {
        val g = graph(
            listOf(
                cls("a.Bare", listOf("messages.properties")),
                cls("a.Full", listOf("/core/lang/en.properties")),
                cls("a.Case", listOf("Core/Banner.txt")),
            ),
        )
        assertEquals(listOf("a.Bare" to SeedKind.RESOURCE_NAME), g.pairs("/other/messages.properties"))
        assertFalse(g.isAttributed("/core/messages.properties"))
        assertFalse(g.isAttributed("/core/xmessages.properties"))
        assertTrue(g.isAttributed("/core/lang/en.properties"))
        assertFalse(g.isAttributed("/app/core/lang/en.properties"))
        assertFalse(g.isAttributed("/lang/en.properties"))
        assertFalse(g.isAttributed("/core/banner.txt"))
    }

    private fun attributedWith(vararg others: String): Boolean {
        val holders = listOf(cls("a.Full", listOf("core/x.yml"))) + others.mapIndexed { i, it -> cls("a.Other$i", listOf(it)) }
        return graph(holders).isAttributed("/core/x.yml")
    }

    @Test
    fun `a full path holder alone attributes, with or without a leading slash`() {
        assertTrue(attributedWith())
        assertTrue(graph(listOf(cls("a.Full", listOf("/core/x.yml")))).isAttributed("/core/x.yml"))
        assertTrue(attributedWith("core/y.yml", "other/x.yml", "x.yml.bak"))
    }

    @Test
    fun `a looser form of the path in any class keeps the resource unattributed`() {
        assertFalse(attributedWith("x.yml"), "bare file name")
        assertFalse(attributedWith("src/main/resources/core/x.yml"), "source path")
        assertFalse(attributedWith("classpath:core/x.yml"), "classpath prefix")
        assertFalse(attributedWith("/abs/dir/core/x.yml"), "absolute path")
        assertFalse(attributedWith("core\\x.yml"), "backslashes")
        assertFalse(attributedWith("core/x"), "without extension")
        assertFalse(attributedWith("core/"), "directory with slash")
        assertFalse(attributedWith("src/main/resources/core"), "source directory")
        assertFalse(attributedWith("classpath:core"), "prefixed directory")
        assertFalse(attributedWith("core/data"), "prefix below the directory")
    }

    private val limits = "com/acme/core/limits.yml"
    private val bundle = "com/acme/i18n/messages_de.properties"

    /** The strings that name [path] among [strings], each held by a class beside the holder of the full path. */
    private fun naming(path: String, strings: List<String>): List<String> = strings.filter { literal ->
        !graph(listOf(cls("a.Full", listOf(path)), cls("a.Other", listOf(literal)))).isAttributed("/$path")
    }

    private fun assertAllName(path: String, vararg strings: String) = assertEquals(strings.toList(), naming(path, strings.toList()))

    private fun assertNoneNames(path: String, vararg strings: String) = assertEquals(emptyList(), naming(path, strings.toList()))

    @Test
    fun `a source or output root or a directory above it names every resource`() {
        assertAllName(
            limits,
            "src/main/resources",
            "src/main/resources/",
            "src/main",
            "src/",
            "src/main/java",
            "build/resources/main",
            "build/resources",
            "build/classes/kotlin/main",
            "build/classes",
            "build/",
            "target/classes",
            "target/test-classes",
            "module/src/test/resources",
            "../core/build/resources/main",
            "file:src/main/resources",
            "C:\\work\\app\\src\\main\\resources",
            "resources/main",
            "classes/java/main",
        )
    }

    @Test
    fun `a directory that holds the resource names it in every notation`() {
        assertAllName(
            limits,
            "com/acme/core",
            "com/acme/core/",
            "/com/acme",
            "com/",
            "acme/core",
            "src/main/resources/com/acme",
            "build/resources/main/com",
            "classpath:com/acme",
            "classpath:/com/acme/core/",
            "./com/acme",
            "com.acme.core",
            "com.acme",
            "com.acme.",
            "acme.core",
            "COM/Acme",
        )
    }

    @Test
    fun `the file is named by its name, its stem or a start of it behind any directory part or prefix`() {
        assertAllName(
            limits,
            "limits.yml",
            "core/limits.yml",
            "/core/limits",
            "com/acme/core/limits",
            "com/acme/core/lim",
            "classpath:com/acme/core/limits",
            "classpath:/com/acme/core/limits.yml",
            "file:src/main/resources/com/acme/core/limits.yml",
            "jar:file:/opt/app.jar!/com/acme/core/limits.yml",
            "C:\\work\\src\\main\\resources\\com\\acme\\core\\limits.yml",
            "../core/limits.yml",
            "com/acme/core/./limits.yml",
            "Com/Acme/Core/Limits.YML",
            "com.acme.core.limits",
            "core.limits",
            "limits.yml?version=2",
        )
        assertAllName(
            bundle,
            "com.acme.i18n.messages",
            "i18n.messages",
            "classpath:com/acme/i18n/messages",
            "com/acme/i18n/messages_",
            "messages_de",
            "com.acme.i18n.messages_de",
        )
        assertAllName("com/acme/core/Order.hbm.xml", "com/acme/core/Order", "com.acme.core.Order", "Order.hbm")
        assertAllName("com/acme/core/application-dev.yml", "com/acme/core/application", "core/application-")
    }

    @Test
    fun `a wildcard or a format placeholder names what its constant parts allow`() {
        assertAllName(
            limits,
            "com/acme/core/*.yml",
            "com/acme/core/%s.yml",
            "com/acme/core/{}.yml",
            "com/acme/core/\${name}.yml",
            "com/acme/core/lim%s",
            "com/acme/**",
            "com/ac*",
            "classpath*:com/acme/**/*.yml",
            "classpath*:**/*.yml",
            "classpath*:**",
            "file:**",
            "*.yml",
            "%s.yml",
            "%1\$s/%2\$s.yml",
            "**/limits.yml",
            "%s/core/limits.yml",
            "\${basedir}/src/main/resources/com/acme/core/limits.yml",
            "com/acme/%s/limits.yml",
            "com.acme.%s",
            "com.acme.core.lim%s",
            "src/%s/resources",
        )
        assertAllName(bundle, "com/acme/i18n/messages_%s.properties", "messages_%s.properties", "com.acme.i18n.messages_%s")
    }

    @Test
    fun `a path below the directory of the resource without an extension names it`() {
        assertAllName(limits, "com/acme/core/data", "com/acme/core/sub/data", "src/main/resources/com/acme/core/data")
    }

    @Test
    fun `a string that can only name something else does not name the resource`() {
        assertNoneNames(
            limits,
            "com/acme/core/other.yml",
            "com/acme/other/limits.yml",
            "org/acme/core/limits.yml",
            "other/limits.yml",
            "limits.yml.bak",
            "limits.json",
            "com.acme.core.Other",
            "com.acme.other",
            "com.acme.core.sub.",
            "com/acme/core/sub/data.json",
            "src/main/resources/other",
            "src/test/resources/fixtures/sample.json",
            "build/reports/tests",
            "build/resources/main/static/app.js",
            "other/*.yml",
            "*.json",
            "%s.json",
            "com/acme/other/%s.yml",
            "https://acme.com/core/limits.yml",
            "http://localhost/com/acme",
        )
    }

    @Test
    fun `the path of a remote URL names the resource when it ends with the full path or the full directory`() {
        assertAllName(
            limits,
            "http://localhost:8080/com/acme/core/limits.yml",
            "https://acme.com/static/com/acme/core/limits.yml?v=2",
            "ws://127.0.0.1:9000/x/com/acme/core/limits.yml#top",
            "http://localhost:8080/com/acme/core",
            "http://localhost:8080/com/acme/core/",
            "HTTP://LOCALHOST/COM/ACME/CORE/LIMITS.YML",
            "\${base.url:http://localhost:8080}/com/acme/core/limits.yml",
        )
        assertNoneNames(
            limits,
            "http://localhost:8080",
            "http://localhost:8080/",
            "http://localhost:8080/limits.yml",
            "http://localhost:8080/core/limits.yml",
            "http://localhost:8080/com/acme/core/limits.json",
            "http://localhost:8080/com/acme/core/limits.yml/x",
            "http://localhost:8080/acme/core",
        )
        val owner = cls("p.Reader", listOf(limits), mentions = listOf("http://localhost:8080/$limits"))
        assertFalse(graph(listOf(owner)).isAttributed("/$limits"), "a URL is no full path, even in a text of the holder")
        assertFalse(graph(listOf(cls("p.Reader", listOf(limits))), listOf(res("web/app.json", paths = listOf("http://localhost:8080/com/acme/core")))).isAttributed("/$limits"))
    }

    @Test
    fun `a string without any constant path part is not read`() {
        assertNoneNames(limits, "%s/%s", "%s.%s", "{}/{}", "**/*", "*.*", "*:*", "java.lang:*", "name:%s", "file:%s", "classpath:", "file:/", "./", "//")
    }

    @Test
    fun `a bare word names the file by its name cut at a dot, an underscore or a hyphen, in any case`() {
        fun named(path: String, vararg words: String) =
            !graph(listOf(cls("p.Reader", listOf(path)), cls("p.Words", words = words.toList()))).isAttributed("/$path")
        assertTrue(named(limits, "limits"))
        assertTrue(named(limits, "LIMITS"))
        assertTrue(named(bundle, "messages"))
        assertTrue(named(bundle, "messages_"))
        assertTrue(named(bundle, "messages_de"))
        assertTrue(named("com/acme/core/application-dev.yml", "application"))
        assertTrue(named("com/acme/core/LICENSE", "license"))
        assertFalse(named(limits, "limit", "lim", "core", "acme", "com", "yml", "resources"))
        assertFalse(named(bundle, "de", "properties", "i18n", "message"))
    }

    @Test
    fun `the words of one class that spell a source or output root name every resource`() {
        fun named(vararg words: String, elsewhere: List<String> = emptyList()) = !graph(
            listOf(cls("p.Reader", listOf(limits)), cls("p.Walker", words = words.toList()), cls("p.Other", words = elsewhere)),
        ).isAttributed("/$limits")
        assertTrue(named("src", "main", "resources"))
        assertTrue(named("SRC", "test"))
        assertTrue(named("build", "resources", "main"))
        assertTrue(named("build", "classes"))
        assertTrue(named("target", "test-classes"))
        assertFalse(named("src", "target", "dst"))
        assertFalse(named("resources", "main", "test", "classes"))
        assertFalse(named("src", elsewhere = listOf("main", "resources")), "the words of two classes do not combine")
    }

    @Test
    fun `a path inside a longer text names the resource even when it is the full path`() {
        fun named(vararg mentions: String) =
            !graph(listOf(cls("p.Reader", listOf(limits)), cls("p.Text", mentions = mentions.toList()))).isAttributed("/$limits")
        assertTrue(named(limits))
        assertTrue(named("com/acme/core/"))
        assertTrue(named("src/main/resources"))
        assertFalse(named("docs/guide", "and/or", "I/O", "https://acme.com/core/limits.yml"))
    }

    /** The facts of a class whose constant pool holds the [strings] as string constants and the [values] as bare Utf8 entries. */
    private fun read(name: String, strings: List<String> = emptyList(), values: List<String> = emptyList()): SeedFacts {
        val bytes = ClassBytes()
        val self = bytes.classRef(name.replace('.', '/'))
        strings.forEach { bytes.string(it) }
        values.forEach { bytes.utf8(it) }
        return SeedFactsReader.read(bytes.classFile(self))
    }

    private fun attributedBeside(vararg others: SeedFacts): Boolean = graph(listOf(cls("p.Reader", listOf(limits))) + others).isAttributed("/$limits")

    @Test
    fun `a path glued into a text, a list, JSON or an annotation value names the resource`() {
        val glued = listOf(
            "limits.file=com/acme/core/limits.yml",
            "com/acme/core/a.yml,com/acme/core/limits.yml",
            "classpath:com/acme/core/limits.yml,classpath:o.yml",
            "{\"f\":\"src/main/resources/com/acme/core/limits.yml\"}",
            "files: [core/limits.yml]",
        )
        for (text in glued) {
            assertFalse(attributedBeside(read("q.Strings", strings = listOf(text))), "string constant $text")
            assertFalse(attributedBeside(read("q.Values", values = listOf(text))), "annotation value $text")
        }
        val csv = read("q.LimitsFileTest", values = listOf("src/main/resources/com/acme/core/limits.yml, 3"))
        assertFalse(attributedBeside(csv), "@CsvSource row")
        assertTrue(attributedBeside(read("q.Other", strings = listOf("other.file=conf/x.yml", "a.yml,b.yml"), values = listOf("conf/x.yml, 3"))))
    }

    @Test
    fun `the full path inside a text of a holder of the path does not count, of any other class it does`() {
        val holder = cls("p.Reader", listOf(limits), mentions = listOf(limits, "classpath:$limits"))
        assertTrue(graph(listOf(holder)).isAttributed("/$limits"))
        assertFalse(graph(listOf(cls("p.Reader", listOf(limits), mentions = listOf("com/acme/core/")))).isAttributed("/$limits"))
        assertFalse(graph(listOf(cls("p.Reader", listOf(limits)), cls("p.Config", mentions = listOf(limits)))).isAttributed("/$limits"))
    }

    @Test
    fun `a root split between a word and a path names every resource`() {
        fun named(words: List<String>, literals: List<String>) =
            !graph(listOf(cls("p.Reader", listOf(limits)), cls("p.Walker", literals, words = words))).isAttributed("/$limits")
        assertTrue(named(listOf("src"), listOf("main/resources")), "Path.of(\"src\", \"main/resources\")")
        assertTrue(named(listOf("src"), listOf("test/resources")), "File(\"src\", \"test/resources\")")
        assertTrue(named(listOf("src"), listOf("main/java")), "a root only together with the word")
        assertTrue(named(listOf("build"), listOf("classes/kotlin/main/extra")), "a root only together with the word")
        assertFalse(named(emptyList(), listOf("main/java", "classes/kotlin/main/extra")))
        assertFalse(named(listOf("src"), listOf("docs/guide")))
        assertFalse(named(listOf("main"), listOf("src.txt")))
        assertAllName(limits, "main/resources", "test/resources/", "integrationTest/resources")
        assertNoneNames(limits, "main/java", "docs/resources.md", "api/resources/orders")
    }

    @Test
    fun `a dotted string longer than the path names the file whose name holds the extra dots`() {
        assertAllName("com/acme/i18n/messages.en.properties", "com.acme.i18n.messages.en", "i18n.messages.en", "com.acme.i18n.messages")
        assertNoneNames("com/acme/i18n/messages.en.properties", "com.acme.i18n.messages.de", "com.acme.i18n.other.en")
    }

    @Test
    fun `an annotation path makes no holder, so an extension-less resource it names stays unattributed`() {
        val controller = read("api.OrderController", values = listOf("/api/orders"))
        assertEquals(emptyList(), controller.literals)
        assertFalse(graph(listOf(controller)).isAttributed("/api/orders"))
        val reader = read("api.OrderReader", strings = listOf("api/orders"))
        assertTrue(graph(listOf(reader)).isAttributed("/api/orders"), "a string constant of the code is a holder")
        assertFalse(graph(listOf(reader, controller)).isAttributed("/api/orders"))
    }

    @Test
    fun `a recipe, glob alternatives, a regular expression and an inner parent segment name what they match`() {
        assertFalse(attributedBeside(read("q.Recipe", strings = listOf("\u0001/\u0001.yml"))), "\"\$dir/\$name.yml\"")
        assertFalse(attributedBeside(read("q.Recipe", strings = listOf("\u0001.yml"))), "name + \".yml\"")
        assertTrue(attributedBeside(read("q.Recipe", strings = listOf("\u0001/\u0001.json"))))
        assertAllName(
            limits,
            "*.{yml,yaml}",
            "**/*.{json,yml}",
            "com/acme/core/*.{yml,yaml}",
            "com/acme/{core,other}/limits.yml",
            ".*\\.yml",
            "com/acme/core/.*\\.yml",
            "com/acme/core/[a-z]+\\.yml",
            "com/acme/core/sub/../limits.yml",
            "com/acme/x/../core/limits.yml",
        )
        assertNoneNames(
            limits,
            "*.{json,xml}",
            ".*\\.json",
            "com/acme/core/../other/limits.yml",
            "org/{acme,other}/core/limits.yml",
            "com/acme/{other,more}/limits.yml",
        )
        assertAllName(limits, "com/acme/\${dir,x}/limits.yml", "com/acme/{0,number}/limits.yml")
        assertFalse(attributedBeside(read("q.Glob", strings = listOf("load *.{yml,yaml} files"))), "alternatives inside a text")
    }

    @Test
    fun `a path in the default of a property placeholder names the resource`() {
        val value = "\${limits.file:classpath:com/acme/core/limits.yml}"
        val service = read("com.acme.web.LimitsService", values = listOf(value))
        assertFalse(service.loadsResources)
        assertFalse(attributedBeside(service), "@Value on a class that is no loader")
        assertFalse(attributedBeside(read("com.acme.web.LimitsConfig", strings = listOf(value))), "string constant")
        assertAllName(
            limits,
            value,
            "\${dir:com/acme/core}/limits.yml",
            "\${dir:-com/acme/core}/%s.yml",
            "\${a:\${b:com/acme/core/limits.yml}}",
            "\${tpl.dir:com/acme/core}",
            "\${tpl.dir:classpath:com/acme/core/}",
        )
        assertNoneNames(limits, "\${limits.file:classpath:com/acme/other/limits.yml}", "\${limits.file}", "\${dir:org/acme}/limits.json")
        fun attributed(vararg resources: ResourceFacts) =
            graph(listOf(cls("p.Reader", listOf(limits))), resources.toList()).isAttributed("/$limits")
        assertFalse(attributed(res("application.yml", paths = listOf("\${TPL:com/acme/core}"))), "an extension-less default in a resource")
        assertTrue(attributed(res("application.yml", paths = listOf("\${TPL:com/acme/other}"))))
    }

    @Test
    fun `constant text between two placeholders names what it lies along`() {
        assertAllName(
            limits,
            "%s/core/%s",
            "%s/limits.%s",
            "%s/acme/core/%s.yml",
            "%1\$s/core/lim%2\$s",
            "**/core/*",
            ".*/core/.*",
            "\${base}/core/\${name}",
            "{}/acme/core/{}",
            "%s/x/../core/%s",
        )
        assertAllName(bundle, "%s/i18n/%s", "**/i18n/*", "%s/messages_%s.properties", "%s_de.%s", "classpath*:**/i18n/**/*.properties")
        assertNoneNames(limits, "%s/other/%s", "%s/i18n/%s", "**/i18n/*", "%s/core/limits.yml/%s", "%s/limits.json%s", "%s/ore/%s")
        assertNoneNames(bundle, "%s/core/%s", "%s/limits.%s", "%s/i18n.%s", "%s/other_%s.yml")
    }

    @Test
    fun `punctuation glued to a path and a fragment after it do not hide the path`() {
        val glued = listOf(
            "{file=com/acme/core/limits.yml, n=1}",
            "{com/acme/core/a.yml, com/acme/core/limits.yml}",
            "see classpath:com/acme/core/limits.yml#/definitions/item",
        )
        for (text in glued) {
            assertFalse(attributedBeside(read("q.Strings", strings = listOf(text))), "string constant $text")
            assertFalse(attributedBeside(read("q.Values", values = listOf(text))), "annotation value $text")
        }
        assertAllName(
            limits,
            "classpath:com/acme/core/limits.yml#/definitions/x",
            "com/acme/core/limits.yml#frag",
            "com/acme/core/limits.yml,",
            "com/acme/core/limits.yml}",
            "{com/acme/core/limits.yml",
            "#{root}/com/acme/core/limits.yml",
        )
        assertNoneNames(limits, "com/acme/core/other.json#/definitions/limits.yml", "com/acme/core/other.yml,", "{com/acme/core/other.yml}")
        assertTrue(attributedBeside(read("q.Other", strings = listOf("{file=conf/x.yml, n=1}", "conf/order.json#/core/limits.yml"))))
    }

    @Test
    fun `a text resource whose content was not kept names every resource but no class`() {
        val reader = cls("p.Reader", listOf(limits))
        val opaque = ResourceFacts("fixtures/numbers.csv", emptyList(), false, opaque = true)
        assertFalse(graph(listOf(reader), listOf(opaque)).isAttributed("/$limits"))
        assertTrue(graph(listOf(reader), listOf(opaque)).isAttributed("p.Reader"))
        assertTrue(graph(listOf(reader), listOf(opaque.copy(opaque = false))).isAttributed("/$limits"))
    }

    @Test
    fun `the readings of a string many resources hold are read once and stay fast`() {
        val numbers = (0 until 5_000).map { "$it.$it" }
        val fixtures = (0 until 400).map { ResourceFacts("fixtures/f$it.csv", emptyList(), false, paths = numbers + "row$it.id") }
        val reader = cls("p.Reader", listOf(limits))
        val (attributed, took) = measureTimedValue {
            val graph = graph(listOf(reader), fixtures)
            graph.isAttributed("/$limits") && graph.isAttributed("/$limits")
        }
        assertTrue(attributed)
        assertTrue(took < 20.seconds, "2 000 000 resource strings, 5 400 distinct: $took")
        assertFalse(graph(listOf(reader), fixtures + ResourceFacts("fixtures/x.csv", emptyList(), false, paths = listOf("core/limits.yml"))).isAttributed("/$limits"))
    }

    @Test
    fun `what another descriptor holds names the resource, its own content and a dependency build file do not`() {
        fun attributed(vararg resources: ResourceFacts) =
            graph(listOf(cls("p.Reader", listOf(limits))), resources.toList()).isAttributed("/$limits")
        assertTrue(attributed())
        assertTrue(attributed(res("application.yml", listOf("org.other.Thing", "com.acme.core.Reader"), paths = listOf("conf/other.yml"))))
        assertFalse(attributed(res("application.yml", listOf("com.acme.core.Limits"))), "a class named like the file")
        assertFalse(attributed(res("application.yml", paths = listOf("classpath:com/acme/core/limits.yml"))), "full path")
        assertFalse(attributed(res("application.yml", paths = listOf(limits))), "full path without a prefix")
        assertFalse(attributed(res("application.yml", listOf("limits.yml"))), "file name")
        assertFalse(attributed(res("application.yml", listOf("com.acme.core.limits"))), "dotted stem")
        assertFalse(attributed(res("application.yml", listOf("com.acme.core"))), "package")
        assertFalse(attributed(res("application.yml", paths = listOf("classpath*:com/acme/**/*.yml"))), "pattern")
        assertFalse(attributed(res("application.yml", paths = listOf("file:src/main/resources/"))), "source root")
        assertFalse(attributed(res("META-INF/MANIFEST.MF", listOf("com.acme"))), "a descriptor of any root")
        assertTrue(attributed(res(limits, listOf("com.acme.core.limits"), paths = listOf(limits, "src/main/resources"))))
        assertTrue(attributed(res("META-INF/maven/com.acme/lib/pom.xml", listOf("com.acme"), paths = listOf("src/main/resources"))))
        assertFalse(attributed(ResourceFacts("schema/main.xsd", emptyList(), descriptor = false, paths = listOf("core/limits.yml"))), "a text file")
        assertTrue(attributed(ResourceFacts("logo.png", emptyList(), descriptor = false)), "a binary file holds nothing")
    }

    @Test
    fun `an include of a text file that is no descriptor names the resource`() {
        val schema = "com/acme/schema/common.xsd"
        fun attributed(vararg resources: ResourceFacts) =
            graph(listOf(cls("p.Validator", listOf(schema))), resources.toList()).isAttributed("/$schema")
        assertFalse(attributed(ResourceFacts("com/acme/schema/main.xsd", emptyList(), false, paths = listOf("common.xsd"))), "xsd include")
        assertFalse(attributed(ResourceFacts("db/init.sql", emptyList(), false, paths = listOf("classpath:com/acme/schema/"))), "sql include")
        assertFalse(attributed(ResourceFacts("templates/page.ftl", emptyList(), false, paths = listOf("/com/acme/schema/common.xsd"))), "ftl include")
        assertTrue(attributed(ResourceFacts("templates/page.html", emptyList(), false, paths = listOf("css/site.css", "common.css"))))
    }

    @Test
    fun `a class of the package named like the file and the classes the file names depend on it`() {
        val classes = listOf(
            cls("com.acme.core.OrderMapper"),
            cls("com.acme.core.OrderMapper\$Companion"),
            cls("com.acme.core.Order"),
            cls("com.acme.core.OrderMapperTest"),
            cls("com.acme.core.OrderMap"),
            cls("com.acme.other.OrderMapper"),
            cls("com.acme.core.sub.OrderMapper"),
            cls("x.Validator", listOf("/com/acme/core/OrderMapper.xml")),
        )
        val resources = listOf(
            res("com/acme/core/OrderMapper.xml", listOf("com.acme.core.Order", "com.acme.core.Gone", "com.acme.core")),
            res("com/acme/core/Order.hbm.xml"),
            res("com/acme/core/OrderMapperTest-context.xml"),
            res("com/acme/core/Order_de.properties"),
        )
        val g = graph(classes, resources)
        assertEquals(
            listOf(
                "com.acme.core.Order" to SeedKind.DESCRIPTOR,
                "com.acme.core.OrderMapper" to SeedKind.RESOURCE_NAME,
                "com.acme.core.OrderMapper\$Companion" to SeedKind.RESOURCE_NAME,
                "x.Validator" to SeedKind.RESOURCE_NAME,
            ),
            g.pairs("/com/acme/core/OrderMapper.xml"),
        )
        assertEquals(listOf("com.acme.core.Order" to SeedKind.RESOURCE_NAME), g.pairs("/com/acme/core/Order.hbm.xml"))
        assertEquals(listOf("com.acme.core.OrderMapperTest" to SeedKind.RESOURCE_NAME), g.pairs("/com/acme/core/OrderMapperTest-context.xml"))
        assertEquals(listOf("com.acme.core.Order" to SeedKind.RESOURCE_NAME), g.pairs("/com/acme/core/Order_de.properties"))
        assertEquals(emptyList(), g.pairs("/com/acme/core/order.yml"), "a reader builds the name from the class name as written")
        assertTrue(g.isAttributed("/com/acme/core/OrderMapper.xml"), "the class beside the file does not make it unattributed")
    }

    @Test
    fun `mentions and descriptor paths of one name on several roots are merged`() {
        val classes = listOf(cls("p.A", listOf(limits)), cls("p.A", mentions = listOf("com/acme/core/")))
        assertFalse(graph(classes).isAttributed("/$limits"))
        val resources = listOf(res("app.yml", listOf("x.A")), res("app.yml", paths = listOf("com/acme/core/")))
        assertFalse(graph(listOf(cls("p.A", listOf(limits))), resources).isAttributed("/$limits"))
    }

    @Test
    fun `a services file is attributed only when its interface was scanned`() {
        val g = graph(
            listOf(cls("p.Api"), cls("a.Loader", loads = true)),
            listOf(res("META-INF/services/p.Api"), res("META-INF/services/ext.Spi")),
        )
        assertTrue(g.isAttributed("/META-INF/services/p.Api"))
        assertFalse(g.isAttributed("/META-INF/services/ext.Spi"))
    }

    @Test
    fun `dynamic kind uses the enclosing packages of the class`() {
        val g = graph(
            listOf(
                cls("a.b.Reflector", dynamic = true),
                cls("a.b.sub.Plain"),
                cls("a.other.Unrelated"),
                cls("a.b.sub.Deep", dynamic = true),
            ),
        )
        assertEquals(
            listOf("a.b.Reflector" to SeedKind.DYNAMIC, "a.b.sub.Deep" to SeedKind.DYNAMIC),
            g.pairs("a.b.sub.Plain"),
        )
        assertEquals(emptyList(), g.pairs("a.other.Unrelated"))
        assertEquals(listOf("a.b.Reflector" to SeedKind.DYNAMIC), g.pairs("a.b.Plain2"))
    }

    @Test
    fun `dynamic classes reach resources in their package tree`() {
        val g = graph(listOf(cls("a.b.Reflector", dynamic = true), cls("a.c.Far", dynamic = true)))
        assertEquals(listOf("a.b.Reflector" to SeedKind.DYNAMIC), g.pairs("/a/b/c/res.txt"))
        assertEquals(emptyList(), g.pairs("/z/res.txt"))
    }

    @Test
    fun `a dynamic class in the default package reaches everything`() {
        val g = graph(listOf(cls("Top", dynamic = true)))
        assertEquals(listOf("Top" to SeedKind.DYNAMIC), g.pairs("p.q.X"))
        assertEquals(listOf("Top" to SeedKind.DYNAMIC), g.pairs("/r.txt"))
    }

    @Test
    fun `dynamicPackages mark scanned classes below the package`() {
        val rules = SeedRules.of(listOf("u.dyn"), emptyList())
        val g = graph(listOf(cls("u.dyn.A"), cls("u.dyn.sub.B"), cls("u.other.C")), rules = rules)
        assertTrue(g.isDynamic("u.dyn.A"))
        assertTrue(g.isDynamic("u.dyn.sub.B"))
        assertFalse(g.isDynamic("u.other.C"))
        assertFalse(g.isDynamic("u.dyn.Unscanned"))
        assertEquals(listOf("u.dyn.A" to SeedKind.DYNAMIC), g.pairs("u.dyn.sub.B"))
    }

    @Test
    fun `unscanned names are valid`() {
        val g = graph(listOf(cls("h.Holder", listOf("gone.Missing"))))
        assertEquals(listOf("h.Holder" to SeedKind.CLASS_NAME), g.pairs("gone.Missing"))
        assertEquals(emptyList(), g.pairs("never.Seen"))
        assertEquals(emptyList(), g.pairs("/never/seen.txt"))
    }

    @Test
    fun `edges are sorted with one per pair the lowest kind and no self edge`() {
        val g = graph(
            listOf(
                cls("z.Z", listOf("t.pkg.T", "t.pkg"), dynamic = true),
                cls("a.A", listOf("t.pkg")),
                cls("t.pkg.T", listOf("t.pkg.T", "t.pkg"), dynamic = true),
            ),
            listOf(res("d.yml", listOf("t.pkg.T"))),
        )
        assertEquals(
            listOf("/d.yml" to SeedKind.DESCRIPTOR, "a.A" to SeedKind.PACKAGE_NAME, "z.Z" to SeedKind.CLASS_NAME),
            g.pairs("t.pkg.T"),
        )
    }

    @Test
    fun `a duplicate class is merged as a union regardless of order`() {
        val one = cls("d.Dup", listOf("t.One"), loads = true)
        val two = cls("d.Dup", listOf("t.Two"), dynamic = true, provides = listOf(ServiceProvision("s.I", listOf("i.B"))))
        val three = cls("d.Dup", provides = listOf(ServiceProvision("s.I", listOf("i.A"))))
        val a = graph(listOf(one, two, three), listOf(res("r.yml", listOf("x.A")), res("r.yml", listOf("x.B"))))
        val b = graph(listOf(three, two, one), listOf(res("r.yml", listOf("x.B")), res("r.yml", listOf("x.A"))))
        for (node in listOf("t.One", "t.Two", "i.A", "i.B", "x.A", "x.B", "/any.txt", "d.Other")) {
            assertEquals(a.dependents(node), b.dependents(node), node)
        }
        assertEquals(listOf("d.Dup" to SeedKind.CLASS_NAME), a.pairs("t.One"))
        assertEquals(listOf("s.I" to SeedKind.SERVICE), a.pairs("i.A"))
        assertEquals(listOf("/r.yml" to SeedKind.DESCRIPTOR), a.pairs("x.B"))
        assertEquals(listOf("d.Dup"), a.classes)
        assertTrue(a.isDynamic("d.Dup"))
    }

    @Test
    fun `a graph built from scanned inputs matches one built from its parts`() {
        val classes = listOf(cls("h.Holder", listOf("t.Target")))
        val resources = listOf(res("m.yml", listOf("t.Target")))
        val rules = SeedRules.NONE
        val parts = SeedGraph.of(classes, resources, rules)
        val inputs = SeedGraph.of(SeedInputs(classes, resources), rules)
        assertEquals(parts.dependents("t.Target"), inputs.dependents("t.Target"))
    }

    @Test
    fun `a class carries the groups of all its duplicates and the first call of each`() {
        val steady = cls("p.Steady")
        val clock = SeedFacts(
            "p.Clock", emptyList(), false, false, emptyList(),
            nondeterministic = NondeterministicApis.CLOCK,
            nondeterministicCalls = listOf(NondeterministicCall(NondeterministicApis.CLOCK, "b.Clock.now")),
        )
        val other = SeedFacts(
            "p.Clock", emptyList(), false, false, emptyList(),
            nondeterministic = NondeterministicApis.CLOCK or NondeterministicApis.NETWORK,
            nondeterministicCalls = listOf(
                NondeterministicCall(NondeterministicApis.CLOCK, "a.Clock.now"),
                NondeterministicCall(NondeterministicApis.NETWORK, "java.net.Socket.connect"),
            ),
        )
        val graph = graph(listOf(steady, clock, other, cls("p.Plain"), cls("p.Plain")))

        assertEquals(NondeterministicApis.CLOCK or NondeterministicApis.NETWORK, graph.nondeterministicGroups("p.Clock"))
        assertEquals(
            listOf(
                NondeterministicCall(NondeterministicApis.CLOCK, "a.Clock.now"),
                NondeterministicCall(NondeterministicApis.NETWORK, "java.net.Socket.connect"),
            ),
            graph.nondeterministicCalls("p.Clock"),
        )
        assertEquals(0, graph.nondeterministicGroups("p.Steady"))
        assertEquals(0, graph.nondeterministicGroups("p.Plain"))
        assertEquals(0, graph.nondeterministicGroups("p.Unknown"))
        assertTrue(graph.nondeterministicCalls("p.Unknown").isEmpty())
    }

    @Test
    fun `nested names are the keys between the dollar prefix and its successor, from every index`() {
        val graph = graph(
            listOf(
                cls("p.A", literals = listOf("m.Gone", "m.Gone2", "m.Gone\$B", "m.Gone\$A", "m.Gone%", "m.Gon", "m.Gone\$")),
                cls("p.B", provides = listOf(ServiceProvision("m.Api", listOf("m.Gone\$P", "m.Gone2\$P")))),
            ),
            listOf(res("META-INF/x.xml", tokens = listOf("m.Gone\$R", "m.Gonf\$R"))),
        )
        assertEquals(listOf("m.Gone\$", "m.Gone\$A", "m.Gone\$B", "m.Gone\$P", "m.Gone\$R"), graph.nestedNamesOf("m.Gone"))
        assertEquals(listOf("m.Gone2\$P"), graph.nestedNamesOf("m.Gone2"))
        assertEquals(emptyList(), graph.nestedNamesOf("m.Gon"))
        assertEquals(emptyList(), graph.nestedNamesOf("m.Zzz"))
        assertEquals(emptyList(), graph().nestedNamesOf("m.Gone"))
    }
}
