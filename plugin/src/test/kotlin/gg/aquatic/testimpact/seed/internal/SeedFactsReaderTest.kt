package gg.aquatic.testimpact.seed.internal

import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
import gg.aquatic.testimpact.seed.NondeterministicCall
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.ServiceProvision
import gg.aquatic.testimpact.seed.concatfixture.JavaConcat
import gg.aquatic.testimpact.seed.concatfixture.KotlinConcat
import gg.aquatic.testimpact.seed.lookupfixture.ArrayArgumentMemberName
import gg.aquatic.testimpact.seed.lookupfixture.BeanStatement
import gg.aquatic.testimpact.seed.lookupfixture.BundleClass
import gg.aquatic.testimpact.seed.lookupfixture.ConstantDescResolution
import gg.aquatic.testimpact.seed.lookupfixture.InstrumentedRedefinition
import gg.aquatic.testimpact.seed.lookupfixture.IntrospectedMethods
import gg.aquatic.testimpact.seed.lookupfixture.MBeanInstantiation
import gg.aquatic.testimpact.seed.lookupfixture.NativeLibrary
import gg.aquatic.testimpact.seed.lookupfixture.ObjectInputRead
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveBind
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveHiddenClassData
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveLoadLibrary
import gg.aquatic.testimpact.seed.lookupfixture.ScriptEval
import gg.aquatic.testimpact.seed.lookupfixture.SubclassObjectInputRead
import gg.aquatic.testimpact.seed.lookupfixture.XmlDefaultFactory
import gg.aquatic.testimpact.seed.lookupfixture.XmlFactoryByName
import gg.aquatic.testimpact.seed.lookupfixture.BranchedMemberName
import gg.aquatic.testimpact.seed.lookupfixture.ComputedDriverForName
import gg.aquatic.testimpact.seed.lookupfixture.ComputedForName
import gg.aquatic.testimpact.seed.lookupfixture.BranchedLoaderForName
import gg.aquatic.testimpact.seed.lookupfixture.ConfiguredFieldLookup
import gg.aquatic.testimpact.seed.lookupfixture.ConstantDriverForName
import gg.aquatic.testimpact.seed.lookupfixture.FlagDriverForName
import gg.aquatic.testimpact.seed.lookupfixture.ConcatMemberName
import gg.aquatic.testimpact.seed.lookupfixture.EnumeratedClassMethods
import gg.aquatic.testimpact.seed.lookupfixture.EnumeratedConstantMethods
import gg.aquatic.testimpact.seed.lookupfixture.EnumeratedDeserializerMethods
import gg.aquatic.testimpact.seed.lookupfixture.EnumeratedPassedInMethods
import gg.aquatic.testimpact.seed.lookupfixture.FormatMemberName
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveDescriptor
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveEnumeration
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveMemberLookup
import gg.aquatic.testimpact.seed.lookupfixture.ReflectivePermittedSubclasses
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveReadObject
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveReadUnshared
import gg.aquatic.testimpact.seed.lookupfixture.ReversedMemberName
import gg.aquatic.testimpact.seed.lookupfixture.ComputedLookupName
import gg.aquatic.testimpact.seed.lookupfixture.ComputedMemberName
import gg.aquatic.testimpact.seed.lookupfixture.ConstantMemberLookups
import gg.aquatic.testimpact.seed.lookupfixture.LookupForName
import gg.aquatic.testimpact.seed.lookupfixture.ReflectiveForName
import gg.aquatic.testimpact.seed.lookupfixture.ConcatForName
import gg.aquatic.testimpact.seed.lookupfixture.ConstantAndMemberReflection
import gg.aquatic.testimpact.seed.lookupfixture.ConstantForName
import gg.aquatic.testimpact.seed.lookupfixture.ConstantForNameDotless
import gg.aquatic.testimpact.seed.lookupfixture.ConstantLoadClass
import gg.aquatic.testimpact.seed.lookupfixture.ConstantLoaderForName
import gg.aquatic.testimpact.seed.lookupfixture.ConstantLookupFindClass
import gg.aquatic.testimpact.seed.lookupfixture.DefiningClassLoader
import gg.aquatic.testimpact.seed.lookupfixture.PlainDefiningLoader
import gg.aquatic.testimpact.seed.lookupfixture.DefiningLookup
import gg.aquatic.testimpact.seed.lookupfixture.LoopedForName
import gg.aquatic.testimpact.seed.lookupfixture.MemberReflection
import gg.aquatic.testimpact.seed.lookupfixture.MethodRefForName
import gg.aquatic.testimpact.seed.lookupfixture.ServiceLoaderComputed
import gg.aquatic.testimpact.seed.lookupfixture.ServiceLoaderConstant
import gg.aquatic.testimpact.seed.lookupfixture.ServiceLoaderPassedIn
import gg.aquatic.testimpact.seed.lookupfixture.ServiceLoaderWithLoader
import gg.aquatic.testimpact.seed.lookupfixture.StoredForName
import gg.aquatic.testimpact.seed.lookupfixture.TernaryForName
import gg.aquatic.testimpact.seed.fixture.random.RandomDefaultArgument
import gg.aquatic.testimpact.seed.fixture.random.RandomListHelper
import gg.aquatic.testimpact.seed.fixture.random.RandomShuffle
import gg.aquatic.testimpact.seed.fixture.random.SeededRandom
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SeedFactsReaderTest {

    private fun classCalling(vararg calls: Triple<Int, String, String>): ByteArray {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        for ((tag, owner, name) in calls) {
            val ownerRef = b.classRef(owner)
            b.member(tag, ownerRef, b.nameAndType(name, "()V"))
        }
        return b.classFile(self)
    }

    private fun classCallingWith(owner: String, name: String, descriptor: String): ByteArray {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.member(ClassBytes.METHOD_REF, b.classRef(owner), b.nameAndType(name, descriptor))
        return b.classFile(self)
    }

    private fun method(owner: String, name: String) = Triple(ClassBytes.METHOD_REF, owner, name)

    @Test
    fun `literal shape keeps names and paths and drops descriptors, member names and internal names`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("p.Target")
        b.string("/gg/res/plugin.yml")
        b.utf8("Lorg.junit.CsvFileSource;")
        b.utf8("data.csv")
        b.utf8("(Lp.A;)V")
        b.utf8("<init>")
        b.classRef("p/Outer\$Inner")
        b.utf8("conf/features")
        b.utf8("SMAP\nMain.kt\nKotlin\n*S Kotlin\n*F\n+ 1 Main.kt\np.Main")
        b.utf8("two words.txt")
        b.utf8("arr[0].x")
        b.utf8("gen<T>.x")
        b.utf8("tab\t.x")
        b.utf8(".")
        b.utf8("a.".padEnd(1025, 'x'))
        b.utf8("b.".padEnd(1024, 'x'))

        val facts = SeedFactsReader.read(b.classFile(self))

        assertEquals("p.Main", facts.name)
        assertEquals(
            listOf("/gg/res/plugin.yml", "b.".padEnd(1024, 'x'), "data.csv", "p.Target"),
            facts.literals,
        )
        assertTrue("conf/features" in facts.mentions, "an annotation path is a mention, never a literal")
    }

    @Test
    fun `a Utf8 constant with a slash and no dot is a mention unless a class, module or package entry names it`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.classRef("[Lq/Element;")
        b.utf8("src/test/resources/features")
        b.utf8("classpath:com/acme/features")
        b.utf8("com/acme/")
        b.utf8("(Lq/Arg;)V")
        b.utf8("Lq/Field;")
        b.utf8("/")
        b.utf8("two words/dir")

        val facts = SeedFactsReader.read(b.classFile(self))
        assertEquals(
            listOf("classpath:com/acme/features", "com/acme/", "src/test/resources/features", "words/dir"),
            facts.mentions,
        )
        assertEquals(emptyList(), facts.literals)
    }

    @Test
    fun `a glued value, a list, JSON, an annotation text and a glob with alternatives give their paths as mentions`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("limits.file=gg/res/limits.yml")
        b.string("a/one.yml,b/two.yml")
        b.string("{\"schema\":\"gg/res/schema.json\",\"n\":1}")
        b.string("classpath:gg/res/a.yml,classpath:gg/res/b.yml")
        b.string("conf/*.{yml,yaml}")
        b.string("\u0001/\u0001.yml")
        b.utf8("src/main/resources/gg/res/limits.yml, 3")

        assertEquals(
            listOf(
                "*/*.yml", "a/one.yml", "b/two.yml", "classpath:gg/res/a.yml", "classpath:gg/res/b.yml", "conf/*.{yml,yaml}",
                "gg/res/limits.yml", "gg/res/schema.json", "limits.file", "src/main/resources/gg/res/limits.yml",
            ),
            SeedFactsReader.read(b.classFile(self)).mentions,
        )
    }

    @Test
    fun `a path in a brace list with spaces loses the punctuation glued to it and keeps a fragment for the path rule`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("{file=gg/res/limits.yml, n=1}")
        b.string("{gg/res/a.yml, gg/res/b.yml}")
        b.string("see classpath:gg/res/order.json#/definitions/item")
        b.utf8("{gg/res/c.yml, gg/res/d.yml}.")

        assertEquals(
            listOf("classpath:gg/res/order.json#/definitions/item", "gg/res/a.yml", "gg/res/b.yml", "gg/res/c.yml", "gg/res/d.yml", "gg/res/limits.yml"),
            SeedFactsReader.read(b.classFile(self)).mentions,
        )
    }

    @Test
    fun `a constant with a control character other than whitespace is no annotation text`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.utf8("\u0000\u001c\ngg/res/limits.yml, x")
        b.utf8("line one gg/res/a.yml\n\tgg/res/b.yml")

        assertEquals(listOf("gg/res/a.yml", "gg/res/b.yml"), SeedFactsReader.read(b.classFile(self)).mentions)
    }

    @Test
    fun `a class name in an annotation text is the type, a path beside it is a mention`() {
        val b = ClassBytes()
        val self = b.classRef("core/Messages")
        b.classRef("core/Other")
        b.utf8(
            "SMAP\nMessages.kt\nKotlin\n*S Kotlin\n*F\n+ 1 Messages.kt\ncore/Messages\n+ 2 Other.kt\ncore/Other\n" +
                "*L\n1#1,13:1\n*E\n*S KotlinDebug\n*F\n+ 1 Messages.kt\ncore/Messages\n*L\n10#1:14\n*E\n",
        )
        b.utf8("core/Messages\$text\$1 core/messages core/Messages.kt")

        assertEquals(
            listOf("Messages.kt", "Other.kt", "core/Messages.kt", "core/messages"),
            SeedFactsReader.read(b.classFile(self)).mentions,
        )
    }

    @Test
    fun `the paths and file names inside a text are mentions, a literal is not`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("read core/x.yml first")
        b.string("core/[a-z]+.yml")
        b.string("a.yml, b.yml")
        b.string("see docs/guide.")
        b.string("key=conf/a.xml;other='conf/b.xml'")
        b.string("load \u0001 from conf/\u0001.yml")
        b.string("plain words only")
        b.string("core/exact.yml")
        b.string("exact.yml")
        b.utf8("not a/string.yml")

        assertEquals(
            listOf(".yml", "a.yml", "a/string.yml", "b.yml", "conf/*.yml", "conf/a.xml", "conf/b.xml", "core/", "core/x.yml", "docs/guide"),
            SeedFactsReader.read(b.classFile(self)).mentions,
        )
    }

    @Test
    fun `array descriptor literals give the element class and other bracket shapes stay dropped`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("[La.b.C;")
        b.utf8("[[Lx.Y\$Z;")
        b.utf8("[I")
        b.utf8("[Lnodot;")
        b.utf8("[La.b.C")
        b.utf8("La.b.C;")
        b.utf8("[L;")
        b.utf8("[La.b[0];")
        b.utf8("[La.b.C; ")

        assertEquals(listOf("a.b.C", "x.Y\$Z"), SeedFactsReader.read(b.classFile(self)).literals)
    }

    @Test
    fun `a string constant with a slash and no dot is a literal but the name of a class entry is not`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("core/x")
        b.string("src/main/resources/core")
        b.string("core/")
        b.string("a b/c")
        b.string("plain")
        b.classRef("p/Outer\$Inner")

        assertEquals(
            listOf("core/", "core/x", "src/main/resources/core"),
            SeedFactsReader.read(b.classFile(self)).literals,
        )
    }

    @Test
    fun `literals are sorted and distinct`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.utf8("z.B")
        b.utf8("a.B")
        b.utf8("z.B")

        assertEquals(listOf("a.B", "z.B"), SeedFactsReader.read(b.classFile(self)).literals)
    }

    @Test
    fun `reflection calls mark the class dynamic`() {
        val facts = SeedFactsReader.read(classCalling(method("java/lang/Class", "forName")))

        assertTrue(facts.dynamic)
        assertFalse(facts.loadsResources)
    }

    @Test
    fun `an interface method of a reflection package marks the class dynamic`() {
        val bytes = classCalling(Triple(ClassBytes.INTERFACE_METHOD_REF, "java/lang/reflect/InvocationHandler", "invoke"))

        assertTrue(SeedFactsReader.read(bytes).dynamic)
    }

    @Test
    fun `resource lookups mark the class as a loader`() {
        val facts = SeedFactsReader.read(classCalling(method("java/lang/Class", "getResourceAsStream")))

        assertTrue(facts.loadsResources)
        assertFalse(facts.dynamic)
    }

    @Test
    fun `plain calls and primitive array owners set no flag`() {
        val facts = SeedFactsReader.read(
            classCalling(method("java/util/List", "size"), method("[I", "clone"), method("java/lang/reflect/Array", "newInstance")),
        )

        assertFalse(facts.dynamic)
        assertFalse(facts.loadsResources)
        assertEquals(0, facts.nondeterministic)
    }

    @Test
    fun `a duration, clock or network call sets its group without touching the other flags`() {
        val facts = SeedFactsReader.read(classCalling(method("java/lang/System", "nanoTime"), method("java/util/List", "size")))

        assertEquals(NondeterministicApis.DURATION, facts.nondeterministic)
        assertFalse(facts.dynamic)
        assertFalse(facts.loadsResources)
        val viaInterface = classCalling(Triple(ClassBytes.INTERFACE_METHOD_REF, "okhttp3/Call", "execute"))
        assertEquals(NondeterministicApis.NETWORK, SeedFactsReader.read(viaInterface).nondeterministic)
    }

    @Test
    fun `the first call of each group is kept for diagnostics`() {
        val facts = SeedFactsReader.read(
            classCalling(
                method("java/lang/System", "nanoTime"),
                method("java/lang/System", "currentTimeMillis"),
                method("java/time/Instant", "now"),
            ),
        )

        assertEquals(NondeterministicApis.DURATION or NondeterministicApis.CLOCK, facts.nondeterministic)
        assertEquals(
            listOf(
                NondeterministicCall(NondeterministicApis.DURATION, "java.lang.System.nanoTime"),
                NondeterministicCall(NondeterministicApis.CLOCK, "java.lang.System.currentTimeMillis"),
            ),
            facts.nondeterministicCalls,
        )
    }

    @Test
    fun `a seeded random source alone reads nothing outside its inputs`() {
        val facts = SeedFactsReader.read(classCallingWith("java/util/Random", "<init>", "(J)V"))

        assertEquals(0, facts.nondeterministic)
        assertTrue(facts.nondeterministicCalls.isEmpty())
    }

    @Test
    fun `a seeded random source next to a duration may be seeded from the time`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.member(ClassBytes.METHOD_REF, b.classRef("java/util/Random"), b.nameAndType("<init>", "(J)V"))
        b.member(ClassBytes.METHOD_REF, b.classRef("java/lang/System"), b.nameAndType("nanoTime", "()J"))

        assertEquals(
            NondeterministicApis.DURATION or NondeterministicApis.RANDOM,
            SeedFactsReader.read(b.classFile(self)).nondeterministic,
        )
    }

    @Test
    fun `a seeded random source next to a clock read counts as random`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.member(ClassBytes.METHOD_REF, b.classRef("java/util/Random"), b.nameAndType("<init>", "(J)V"))
        b.member(ClassBytes.METHOD_REF, b.classRef("java/lang/System"), b.nameAndType("currentTimeMillis", "()J"))

        val facts = SeedFactsReader.read(b.classFile(self))

        assertEquals(NondeterministicApis.CLOCK or NondeterministicApis.RANDOM, facts.nondeterministic)
        assertEquals(NondeterministicApis.RANDOM, facts.nondeterministicCalls.last().group)
    }

    @Test
    fun `an unseeded random source and a seeded one in one class are random`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.member(ClassBytes.METHOD_REF, b.classRef("java/util/Random"), b.nameAndType("<init>", "(J)V"))
        b.member(ClassBytes.METHOD_REF, b.classRef("java/util/Random"), b.nameAndType("<init>", "()V"))

        assertEquals(NondeterministicApis.RANDOM, SeedFactsReader.read(b.classFile(self)).nondeterministic)
    }

    @Test
    fun `a reflection call alone reads nothing outside its inputs`() {
        val facts = SeedFactsReader.read(classCalling(method("java/lang/Class", "forName")))

        assertTrue(facts.dynamic)
        assertEquals(0, facts.nondeterministic)
    }

    private fun moduleInfo(truncateBy: Int = 0): ByteArray {
        val b = ClassBytes()
        val self = b.classRef("module-info")
        val moduleName = b.raw(1, 19, 0, b.utf8("app"))
        val requires = b.raw(1, 19, 0, b.utf8("java.base"))
        val pkg = b.raw(1, 20, 0, b.utf8("p/api"))
        val target = b.raw(1, 19, 0, b.utf8("friend"))
        val api = b.classRef("p/api/Api")
        val implB = b.classRef("p/impl/B")
        val implA = b.classRef("p/impl/A")
        val other = b.classRef("p/api/Other")
        val body = ByteArrayOutputStream()
        val out = DataOutputStream(body)
        out.writeShort(moduleName)
        out.writeShort(0)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(requires)
        out.writeShort(0)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(pkg)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(target)
        out.writeShort(1)
        out.writeShort(pkg)
        out.writeShort(0)
        out.writeShort(0)
        out.writeShort(1)
        out.writeShort(other)
        out.writeShort(1)
        out.writeShort(api)
        out.writeShort(2)
        out.writeShort(implB)
        out.writeShort(implA)
        val bytes = body.toByteArray()
        val attribute = b.attribute("Module", bytes.copyOf(bytes.size - truncateBy))
        return b.classFile(self, access = 0x8000, attributes = listOf(attribute))
    }

    @Test
    fun `module descriptor keeps only the provides clauses with sorted providers`() {
        val facts = SeedFactsReader.read(moduleInfo())

        assertEquals("module-info", facts.name)
        assertEquals(listOf(ServiceProvision("p.api.Api", listOf("p.impl.A", "p.impl.B"))), facts.provides)
        assertEquals(listOf("java.base"), facts.literals, "the package entry p/api is a name, not a path")
        assertFalse(facts.dynamic)
    }

    @Test
    fun `a truncated Module attribute is malformed`() {
        assertFailsWith<MalformedClassException> { SeedFactsReader.read(moduleInfo(truncateBy = 3)) }
    }

    @Test
    fun `a module descriptor without a Module attribute provides nothing`() {
        val b = ClassBytes()
        val self = b.classRef("module-info")

        assertEquals(emptyList(), SeedFactsReader.read(b.classFile(self, access = 0x8000)).provides)
    }

    private fun compiled(type: Class<*>): SeedFacts {
        val bytes = assertNotNull(type.getResourceAsStream("${type.simpleName}.class")).use { it.readBytes() }
        return SeedFactsReader.read(bytes)
    }

    @Test
    fun `a Random Default default argument, list random and shuffle are random`() {
        val defaultArgument = compiled(RandomDefaultArgument::class.java)
        assertEquals(NondeterministicApis.RANDOM, defaultArgument.nondeterministic and NondeterministicApis.RANDOM)
        assertEquals(
            NondeterministicCall(NondeterministicApis.RANDOM, "kotlin.random.Random.Default"),
            defaultArgument.nondeterministicCalls.single { it.group == NondeterministicApis.RANDOM },
        )
        assertEquals(NondeterministicApis.RANDOM, compiled(RandomListHelper::class.java).nondeterministic)
        assertEquals(NondeterministicApis.RANDOM, compiled(RandomShuffle::class.java).nondeterministic)
    }

    @Test
    fun `a seeded Random only is not random`() {
        assertEquals(0, compiled(SeededRandom::class.java).nondeterministic)
    }

    private fun assertConfined(type: Class<*>) {
        val facts = compiled(type)
        assertTrue(facts.dynamic, "${type.simpleName} stays dynamic for selection")
        assertFalse(facts.cacheDynamic, "${type.simpleName} is confined for the result cache")
    }

    private fun assertDynamicForCache(type: Class<*>) {
        val facts = compiled(type)
        assertTrue(facts.dynamic, "${type.simpleName} is dynamic for selection")
        assertTrue(facts.cacheDynamic, "${type.simpleName} is dynamic for the result cache")
    }

    @Test
    fun `a class whose lookups by name take a constant name is confined for the result cache only`() {
        assertConfined(ConstantForName::class.java)
        assertConfined(ConstantLoaderForName::class.java)
        assertConfined(ConstantLoadClass::class.java)
        assertConfined(ConstantLookupFindClass::class.java)
    }

    @Test
    fun `a computed, concatenated, stored or branched name is not confined`() {
        assertDynamicForCache(ComputedForName::class.java)
        assertDynamicForCache(ConcatForName::class.java)
        assertDynamicForCache(TernaryForName::class.java)
        assertDynamicForCache(StoredForName::class.java)
        assertDynamicForCache(LoopedForName::class.java)
    }

    @Test
    fun `a method reference to a lookup by name is not confined`() {
        assertDynamicForCache(MethodRefForName::class.java)
    }

    @Test
    fun `a service loader is never confined, its providers are not part of the key`() {
        assertDynamicForCache(ServiceLoaderConstant::class.java)
        assertDynamicForCache(ServiceLoaderWithLoader::class.java)
        assertDynamicForCache(ServiceLoaderComputed::class.java)
        assertDynamicForCache(ServiceLoaderPassedIn::class.java)
    }

    @Test
    fun `member reflection stays dynamic for the result cache`() {
        assertDynamicForCache(MemberReflection::class.java)
        assertDynamicForCache(ConstantAndMemberReflection::class.java)
    }

    @Test
    fun `defining a class refuses for the result cache and leaves the selection flag as it was`() {
        val loader = compiled(DefiningClassLoader::class.java)
        assertFalse(loader.dynamic, "ClassLoader.defineClass was never a selection signal")
        assertTrue(loader.cacheDynamic)

        val plain = compiled(PlainDefiningLoader::class.java)
        assertFalse(plain.dynamic)
        assertTrue(plain.cacheDynamic, "the owner of an unqualified defineClass is the loader's own class, whatever its name")

        val lookup = compiled(DefiningLookup::class.java)
        assertTrue(lookup.dynamic, "every Lookup member is dynamic for selection")
        assertTrue(lookup.cacheDynamic)
    }

    @Test
    fun `member reflection and proven constant lookups load nothing unbounded`() {
        for (type in listOf(
            MemberReflection::class.java, ConstantAndMemberReflection::class.java, ConstantForName::class.java,
            ConstantMemberLookups::class.java, ConstantLoaderForName::class.java, ConstantLoadClass::class.java, ConstantLookupFindClass::class.java,
            EnumeratedConstantMethods::class.java,
        )) {
            assertFalse(compiled(type).unboundedLoad, type.simpleName)
        }
        assertFalse(compiled(SeededRandom::class.java).unboundedLoad)
    }

    @Test
    fun `a lookup by an unproven name, a service loader and a defined class load unbounded`() {
        for (type in listOf(
            ComputedForName::class.java, ConcatForName::class.java, TernaryForName::class.java, StoredForName::class.java,
            LoopedForName::class.java, MethodRefForName::class.java, ConstantForNameDotless::class.java,
            ServiceLoaderConstant::class.java, ServiceLoaderWithLoader::class.java, ServiceLoaderComputed::class.java,
            ServiceLoaderPassedIn::class.java, DefiningClassLoader::class.java, PlainDefiningLoader::class.java,
            DefiningLookup::class.java, ComputedMemberName::class.java, ComputedLookupName::class.java,
            ReflectiveForName::class.java, LookupForName::class.java,
        )) {
            assertTrue(compiled(type).unboundedLoad, type.simpleName)
        }
    }

    @Test
    fun `a constant name loaded through a class loader from a call and then instantiated is bounded`() {
        val facts = compiled(ConstantDriverForName::class.java)
        assertTrue(facts.dynamic)
        assertTrue(facts.cacheDynamic, "the constructor reflection still counts for the result cache")
        assertFalse(facts.unboundedLoad)
        assertContains(facts.literals, ConstantDriverForName.DATA_SOURCE)
    }

    @Test
    fun `a constant name with a flag from a parameter is bounded, a loader chosen by a branch is not`() {
        assertFalse(compiled(FlagDriverForName::class.java).unboundedLoad, "iload pushes one value and cannot change the name")
        assertTrue(compiled(BranchedLoaderForName::class.java).unboundedLoad, "the call is a jump target after the name")
    }

    @Test
    fun `a private field of a class constant looked up by a name held in a property is unbounded`() {
        val facts = compiled(ConfiguredFieldLookup::class.java)
        assertTrue(facts.dynamic)
        assertTrue(facts.unboundedLoad, "the name is read from a field, so it is no constant")
    }

    @Test
    fun `a constant member name that binds a handle or defines a hidden class with data is unbounded`() {
        for (type in listOf(ReflectiveBind::class.java, ReflectiveHiddenClassData::class.java, ReflectiveLoadLibrary::class.java)) {
            val facts = compiled(type)
            assertTrue(facts.dynamic, type.simpleName)
            assertTrue(facts.unboundedLoad, type.simpleName)
        }
    }

    @Test
    fun `bean introspection, deserializers and loader calls outside reflection are dynamic and unbounded`() {
        for (type in listOf(
            IntrospectedMethods::class.java, ObjectInputRead::class.java, SubclassObjectInputRead::class.java,
            BeanStatement::class.java, BundleClass::class.java, ConstantDescResolution::class.java,
            XmlFactoryByName::class.java, MBeanInstantiation::class.java, ScriptEval::class.java,
            NativeLibrary::class.java, InstrumentedRedefinition::class.java,
        )) {
            val facts = compiled(type)
            assertTrue(facts.dynamic, type.simpleName)
            assertTrue(facts.unboundedLoad, type.simpleName)
        }
        assertFalse(compiled(XmlDefaultFactory::class.java).dynamic, "the default factory takes no class name")
        assertTrue(compiled(EnumeratedDeserializerMethods::class.java).unboundedLoad, "the methods of an ObjectInputStream subtype load classes")
    }

    @Test
    fun `a computed name loaded through a class loader from a call is unbounded`() {
        val facts = compiled(ComputedDriverForName::class.java)
        assertTrue(facts.dynamic)
        assertTrue(facts.unboundedLoad)
    }

    @Test
    fun `a member name computed from constants is no constant name`() {
        for (type in listOf(ConcatMemberName::class.java, FormatMemberName::class.java, ReversedMemberName::class.java)) {
            assertTrue(compiled(type).unboundedLoad, type.simpleName)
        }
    }

    @Test
    fun `a member name behind a jump target or an instruction the walk does not know is not proven`() {
        assertTrue(compiled(BranchedMemberName::class.java).unboundedLoad, "the call is a jump target after the constant")
        assertTrue(compiled(ArrayArgumentMemberName::class.java).unboundedLoad, "aaload has no known stack effect")
    }

    @Test
    fun `a method enumeration is bounded only on a class constant whose methods load no class`() {
        assertFalse(compiled(EnumeratedConstantMethods::class.java).unboundedLoad)
        assertTrue(compiled(EnumeratedClassMethods::class.java).unboundedLoad)
        assertTrue(compiled(EnumeratedPassedInMethods::class.java).unboundedLoad)
    }

    @Test
    fun `a kotlin member list is bounded only on a class constant whose methods load no class`() {
        assertFalse(SeedFactsReader.read(kotlinFunctionsOf("p/Safe")).unboundedLoad)
        assertTrue(SeedFactsReader.read(kotlinFunctionsOf("java/lang/Class")).unboundedLoad)
        assertTrue(SeedFactsReader.read(kotlinFunctionsOf("java/lang/ClassLoader")).unboundedLoad)
        assertTrue(SeedFactsReader.read(kotlinFunctionsOf(null)).unboundedLoad)
    }

    /** `X::class.functions` as kotlinc emits it; a null [receiver] lists the functions of a `KClass` parameter instead. */
    private fun kotlinFunctionsOf(receiver: String?): ByteArray {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        val type = receiver?.let { b.classRef(it) }
        val classOf = b.member(
            ClassBytes.METHOD_REF, b.classRef("kotlin/jvm/internal/Reflection"),
            b.nameAndType("getOrCreateKotlinClass", "(Ljava/lang/Class;)Lkotlin/reflect/KClass;"),
        )
        val functions = b.member(
            ClassBytes.METHOD_REF, b.classRef("kotlin/reflect/full/KClasses"),
            b.nameAndType("getFunctions", "(Lkotlin/reflect/KClass;)Ljava/util/Collection;"),
        )
        val code = ByteArrayOutputStream()
        val out = DataOutputStream(code)
        if (type == null) {
            out.writeByte(ALOAD_1)
        } else {
            out.writeByte(LDC_W)
            out.writeShort(type)
            out.writeByte(INVOKESTATIC)
            out.writeShort(classOf)
        }
        out.writeByte(INVOKESTATIC)
        out.writeShort(functions)
        out.writeByte(POP)
        out.writeByte(RETURN)
        val body = ByteArrayOutputStream()
        DataOutputStream(body).apply {
            writeShort(2)
            writeShort(2)
            writeInt(code.size())
            write(code.toByteArray())
            writeShort(0)
            writeShort(0)
        }
        val method = b.declaration(0x9, "m", "(Lkotlin/reflect/KClass;)V", listOf(b.attribute("Code", body.toByteArray())))
        return b.classFile(self, methods = listOf(method))
    }

    @Test
    fun `a reflective call by the name of a class producing, member lookup or enumeration method is unbounded`() {
        for (type in listOf(
            ReflectiveDescriptor::class.java, ReflectiveReadObject::class.java, ReflectiveReadUnshared::class.java,
            ReflectivePermittedSubclasses::class.java, ReflectiveEnumeration::class.java, ReflectiveMemberLookup::class.java,
        )) {
            assertTrue(compiled(type).unboundedLoad, type.simpleName)
        }
    }

    @Test
    fun `a Lookup member lookup is bounded and any other Lookup call is not`() {
        assertFalse(SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "findVirtual") and SeedApis.UNBOUNDED != 0)
        assertTrue(SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "defineHiddenClass") and SeedApis.UNBOUNDED != 0)
    }

    @Test
    fun `a constant name without a package is not confined, the seed graph does not link it`() {
        val facts = compiled(ConstantForNameDotless::class.java)

        assertTrue(facts.dynamic)
        assertTrue(facts.cacheDynamic)
        assertTrue(facts.literals.none { it == "Fixture" })
    }

    @Test
    fun `a lookup whose code cannot be walked stays readable and dynamic`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.member(ClassBytes.METHOD_REF, b.classRef("java/lang/Class"), b.nameAndType("forName", "(Ljava/lang/String;)Ljava/lang/Class;"))
        val truncated = b.attribute("Code", byteArrayOf(0, 1, 0, 1, 0, 0, 0, 100))
        val facts = SeedFactsReader.read(b.classFile(self, methods = listOf(b.declaration(0x1, "m", "()V", listOf(truncated)))))

        assertTrue(facts.dynamic)
        assertTrue(facts.cacheDynamic)
        assertTrue(facts.unboundedLoad)
    }

    @Test
    fun `a class without dynamic calls is not dynamic for the result cache`() {
        val facts = compiled(SeededRandom::class.java)

        assertFalse(facts.dynamic)
        assertFalse(facts.cacheDynamic)
    }

    @Test
    fun `a lookup by name in a class without code to prove it is read without failing`() {
        val facts = SeedFactsReader.read(classCalling(method("java/lang/Class", "forName")))

        assertTrue(facts.dynamic)
    }

    @Test
    fun `the constant parts of a javac string concatenation recipe are literals`() {
        val facts = compiled(JavaConcat::class.java)

        assertTrue("api/" in facts.literals, facts.literals.toString())
        assertTrue(".properties" in facts.literals, facts.literals.toString())
        assertTrue("gg.aquatic.fixture." in facts.literals, facts.literals.toString())
        assertTrue(facts.literals.none { '\u0001' in it })
    }

    @Test
    fun `the constant parts of a kotlin string concatenation recipe are literals`() {
        val facts = compiled(KotlinConcat::class.java)

        assertTrue("api/" in facts.literals, facts.literals.toString())
        assertTrue(".properties" in facts.literals, facts.literals.toString())
    }

    @Test
    fun `the word part of a javac string concatenation recipe is a word`() {
        val facts = compiled(JavaConcat::class.java)

        assertTrue("limits" in facts.words, facts.words.toString())
        assertTrue(facts.words.none { '\u0001' in it })
    }

    @Test
    fun `the word part of a kotlin string concatenation recipe is a word`() {
        val facts = compiled(KotlinConcat::class.java)

        assertTrue("limits" in facts.words, facts.words.toString())
    }

    @Test
    fun `a format string, a glob, a text and an annotation value of javac and kotlinc are read as written`() {
        for (facts in listOf(compiled(JavaConcat::class.java), compiled(KotlinConcat::class.java))) {
            assertTrue("schema/%s.json" in facts.literals, facts.literals.toString())
            assertTrue("schema/*.json" in facts.literals, facts.literals.toString())
            assertTrue("fixture/features" !in facts.literals, facts.literals.toString())
            for (mention in listOf("api/*.properties", "conf/app.yml", "fixture/features", "quotas.yml")) {
                assertTrue(mention in facts.mentions, facts.mentions.toString())
            }
            for (found in facts.literals + facts.mentions) {
                assertFalse(found.startsWith("gg/") || found.startsWith("java/") || found.startsWith("kotlin/") || ';' in found, found)
            }
        }
    }

    @Test
    fun `only identifier-like fragments of a recipe are words`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("limits\u0001")
        b.string("\u0002bundle_name\u0001api/\u0001x\u0001two words")

        assertEquals(listOf("bundle_name", "limits"), SeedFactsReader.read(b.classFile(self)).words)
    }

    @Test
    fun `a recipe with tags only or fragments of a shape that is no name adds nothing`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("\u0001\u0001")
        b.string("\u0001two words\u0002")
        b.string("x\u0001y/ z")

        assertEquals(emptyList(), SeedFactsReader.read(b.classFile(self)).literals)
    }

    @Test
    fun `a slash fragment of a recipe is kept with its tag removed`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("/\u0001/conf/\u0002.yml")

        assertEquals(listOf("/conf/", ".yml").sorted(), SeedFactsReader.read(b.classFile(self)).literals)
    }

    @Test
    fun `words are the identifier-like string constants only`() {
        val b = ClassBytes()
        val self = b.classRef("p/Main")
        b.string("limits")
        b.string("snake_case-1")
        b.string("a.b")
        b.string("two words")
        b.string("x")
        b.string("q".repeat(65))
        b.utf8("notAString")

        assertEquals(listOf("limits", "snake_case-1"), SeedFactsReader.read(b.classFile(self)).words)
    }

    @Test
    fun `bad magic, old versions and truncated input are malformed`() {
        val good = classCalling(method("java/util/List", "size"))
        val badMagic = good.copyOf().also { it[0] = 0 }
        val oldVersion = good.copyOf().also { it[7] = 44 }

        assertFailsWith<MalformedClassException> { SeedFactsReader.read(badMagic) }
        assertFailsWith<MalformedClassException> { SeedFactsReader.read(oldVersion) }
        assertFailsWith<MalformedClassException> { SeedFactsReader.read(good.copyOf(12)) }
        assertFailsWith<MalformedClassException> { SeedFactsReader.read(ByteArray(0)) }
    }

    private companion object {
        const val ALOAD_1 = 0x2b
        const val LDC_W = 0x13
        const val INVOKESTATIC = 0xb8
        const val POP = 0x57
        const val RETURN = 0xb1
    }
}
