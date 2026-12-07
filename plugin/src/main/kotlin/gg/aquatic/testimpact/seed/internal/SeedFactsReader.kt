package gg.aquatic.testimpact.seed.internal

import gg.aquatic.testimpact.graph.internal.classfile.ByteCursor
import gg.aquatic.testimpact.graph.internal.classfile.ConstantPool
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
import gg.aquatic.testimpact.seed.NondeterministicCall
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.ServiceProvision
import java.util.TreeMap
import java.util.TreeSet

/**
 * Reads the seed facts of one class file from its header and constant pool only; members are not walked,
 * except in a module descriptor, whose `Module` attribute is read for its `provides` clauses.
 * Any input that breaks the format throws [MalformedClassException].
 */
internal object SeedFactsReader {

    fun read(bytes: ByteArray): SeedFacts {
        val cursor = ByteCursor(bytes)
        if (cursor.u4() != MAGIC) throw MalformedClassException("not a class file: bad magic number", 0)
        cursor.u2()
        val major = cursor.u2()
        if (major < MIN_MAJOR) throw MalformedClassException("unsupported class file major version $major", 6)
        val pool = ConstantPool.read(cursor)
        val access = cursor.u2()
        val name = pool.className(cursor.u2()) ?: throw MalformedClassException("this_class is not a class")

        val provides = if (access and ACC_MODULE != 0) readModule(cursor, bytes, pool) else emptyList()
        val calls = callFlags(pool)
        val dynamic = calls.flags and SeedApis.DYNAMIC != 0
        // The walker consumes the cursor: ask once.
        val sitesConfined = !dynamic || sitesConfined(calls, cursor, bytes, pool, access)
        return SeedFacts(
            name = name,
            literals = literals(pool),
            dynamic = dynamic,
            cacheDynamic = calls.flags and SeedApis.DEFINES != 0 || dynamic && (calls.memberDynamic || !sitesConfined),
            unboundedLoad = calls.flags and (SeedApis.DEFINES or SeedApis.UNBOUNDED) != 0 ||
                dynamic && (!sitesConfined || namesClassLoading(pool)),
            loadsResources = calls.flags and SeedApis.LOADER != 0,
            provides = provides,
            words = words(pool),
            mentions = mentions(pool),
            nondeterministic = calls.groups,
            nondeterministicCalls = calls.first,
        )
    }

    /** A string constant that names a class loading method: a member lookup by it reaches the loader without a by-name call site. */
    private fun namesClassLoading(pool: ConstantPool): Boolean {
        var found = false
        pool.forEachOfTag(ConstantPool.STRING) { index -> if (pool.stringValue(index) in SeedApis.classLoadingNames) found = true }
        return found
    }

    private fun literals(pool: ConstantPool): List<String> {
        val found = TreeSet<String>()
        pool.forEachOfTag(ConstantPool.UTF8) { index ->
            val text = when {
                pool.utf8HasShape(index, '.', FORBIDDEN_IN_LITERAL) -> pool.utf8(index)
                pool.utf8HasShape(index, '.', FORBIDDEN_IN_ARRAY_LITERAL) -> arrayElementName(pool.utf8(index)) ?: return@forEachOfTag
                else -> return@forEachOfTag
            }
            if (text.length in MIN_LITERAL..MAX_LITERAL) found.add(text)
        }
        // A string constant with a slash and no dot is a path without an extension, a directory or a computed prefix.
        pool.forEachOfTag(ConstantPool.STRING) { index ->
            val text = pool.stringValue(index)
            if (text.length in MIN_LITERAL..MAX_LITERAL && '/' in text && text.none { it in FORBIDDEN_IN_LITERAL }) {
                found.add(text)
            } else if (text.any { it in CONCAT_TAGS }) {
                recipeFragments(text, found)
            }
        }
        return found.toList()
    }

    /**
     * The constant parts of an `invokedynamic` string concatenation recipe (`"api/\u0001.properties"`): the compiler
     * folds the pieces of `"api/" + kind + ".properties"` into one constant, so each piece is kept as the separate
     * constant a `StringBuilder` chain would have had.
     */
    private fun recipeFragments(recipe: String, found: MutableSet<String>) {
        for (fragment in recipe.split(*CONCAT_TAG_CHARS)) {
            if (fragment.length !in MIN_LITERAL..MAX_LITERAL || fragment.any { it in FORBIDDEN_IN_LITERAL }) continue
            if ('/' in fragment || '.' in fragment) found.add(fragment)
        }
    }

    /**
     * The strings that may name a resource without being a literal of the code: the paths and file names inside a
     * string constant that holds a text break (`"read core/x.yml first"`, the list `"a.yml,b.yml"`, the glued
     * `"limits.file=core/x.yml"`, compact JSON, the pattern `"core/[a-z]+.yml"`), a concatenation recipe read with
     * `*` for each computed part (`"$dir/$name.yml"` reads like `%s/%s.yml`), and the values of annotations: a constant that no
     * class, module, package or string entry refers to, either a path with a slash and no dot as a whole
     * (`@RequestMapping("/api/orders")`) or the pieces of a text (`@CsvSource("src/x.yml, 3")`). Such a constant is
     * never a literal, so its class is never a holder of the path. A piece counts when it holds a slash or a dot.
     * In an annotation text a piece that is the internal name of a class entry, or of a class nested in it, is that
     * type (`core/Messages` in the source map of a Kotlin inline call), as a whole value equal to it shares its entry.
     */
    private fun mentions(pool: ConstantPool): List<String> {
        val found = TreeSet<String>()
        val referenced = BooleanArray(pool.size)
        for (tag in REFERRING_TAGS) {
            pool.forEachOfTag(tag) { index ->
                val name = pool.nameIndex(index)
                if (name in referenced.indices) referenced[name] = true
            }
        }
        val types = HashSet<String>()
        pool.forEachOfTag(ConstantPool.CLASS) { index -> types.add(pool.classInternalName(index)) }
        pool.forEachOfTag(ConstantPool.STRING) { index ->
            val text = pool.stringValue(index)
            if (text.any { it in CONCAT_TAGS }) {
                piecesOf(CONCAT_TAG_CHARS.fold(text) { recipe, tag -> recipe.replace(tag, '*') }, found)
            } else if (text.any { it in TEXT_BREAKS }) {
                piecesOf(text, found)
            }
        }
        pool.forEachOfTag(ConstantPool.UTF8) { index ->
            if (referenced[index] || !pool.utf8HasAny(index, PATH_MARKS)) return@forEachOfTag
            if (pool.utf8HasAny(index, VALUE_BREAKS)) {
                val text = pool.utf8(index)
                if (text.none { it < ' ' && it !in TEXT_WHITESPACE }) {
                    val pieces = TreeSet<String>()
                    piecesOf(text, pieces)
                    pieces.filterTo(found) { piece -> piece.substringBefore('$') !in types }
                }
            } else if (pool.utf8HasShape(index, '/', FORBIDDEN_IN_PATH)) {
                val text = pool.utf8(index)
                if (text.length in MIN_LITERAL..MAX_LITERAL) found.add(text)
            }
        }
        return found.toList()
    }

    /**
     * The pieces of [text] between text breaks that hold a slash or a dot, without the punctuation glued to them (a
     * trailing `:` or `.`, see [PathForm.unglued] for the rest). A comma inside braces separates the alternatives of a
     * glob (`*.{yml,yaml}`), not two strings; in a brace list with spaces it ends the piece before it.
     */
    private fun piecesOf(text: String, found: MutableSet<String>) {
        var depth = 0
        var start = 0
        for (i in 0..text.length) {
            val c = if (i < text.length) text[i] else ' '
            when (c) {
                '{' -> depth++
                '}' -> if (depth > 0) depth--
            }
            if (i < text.length && (c !in TEXT_BREAKS || c == ',' && depth > 0)) continue
            val piece = PathForm.unglued(text.substring(start, i).trimEnd(':', '.')).trimEnd(':', '.')
            if (('/' in piece || '.' in piece) && piece.length in MIN_LITERAL..MAX_LITERAL) found.add(piece)
            start = i + 1
        }
    }

    /**
     * Identifier-like string constants: the bare stem of a resource (`limits`) is one of them, also as the constant part
     * of a concatenation recipe (`"limits" + ext` compiles to `"limits\u0001"`).
     */
    private fun words(pool: ConstantPool): List<String> {
        val found = TreeSet<String>()
        pool.forEachOfTag(ConstantPool.STRING) { index ->
            val text = pool.stringValue(index)
            if (text.any { it in CONCAT_TAGS }) {
                text.split(*CONCAT_TAG_CHARS).filterTo(found, ::isWord)
            } else if (isWord(text)) {
                found.add(text)
            }
        }
        return found.toList()
    }

    private fun isWord(text: String): Boolean =
        text.length in MIN_LITERAL..MAX_WORD && text.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    /** `[La.b.C;` is a valid `Class.forName` argument; only exactly that shape yields `a.b.C`. */
    private fun arrayElementName(text: String): String? {
        val depth = text.indexOfFirst { it != '[' }
        if (depth < 1 || text[depth] != 'L' || !text.endsWith(';') || text.length - depth < 3) return null
        val name = text.substring(depth + 1, text.length - 1)
        if (name.any { it in FORBIDDEN_IN_LITERAL } || '.' !in name) return null
        return name
    }

    /**
     * The reflection and resource flags of the calls, and what they read outside the class's inputs. [sites] are the
     * pool entries (to their descriptor) of class-by-name lookups; [memberDynamic] is set by any other dynamic call;
     * [members] are the member lookups by name and the method enumerations, whose name or receiver the walker proves.
     */
    private class Calls(
        val flags: Int,
        val groups: Int,
        val first: List<NondeterministicCall>,
        val sites: Map<Int, String>,
        val memberDynamic: Boolean,
        val members: Map<Int, String>,
    )

    /**
     * True when every class-by-name lookup of the class has a constant name that the class records as a literal
     * (proven per call site), every member lookup by name has a constant name, every method enumeration runs on a class
     * constant whose methods load no class, and none is passed on as a method handle. A class
     * whose code cannot be walked is not confined; it stays readable and dynamic. It moves the [cursor].
     */
    private fun sitesConfined(calls: Calls, cursor: ByteCursor, bytes: ByteArray, pool: ConstantPool, access: Int): Boolean {
        val none = calls.sites.isEmpty() && calls.members.isEmpty()
        if (none || access and ACC_MODULE != 0) return none
        var passed = false
        pool.forEachOfTag(ConstantPool.METHOD_HANDLE) { index ->
            val target = pool.methodHandleReferenceIndex(index)
            if (target in calls.sites || target in calls.members) passed = true
        }
        if (passed) return false
        return try {
            ConstantLookupWalker.allConfined(cursor, bytes, pool, calls.sites, ::isRecordedName, calls.members)
        } catch (_: MalformedClassException) {
            false
        }
    }

    /** True when [text] is a name [literals] records, so that the seed graph links the class it names. */
    private fun isRecordedName(text: String): Boolean {
        val name = when {
            '.' !in text -> return false
            text.none { it in FORBIDDEN_IN_LITERAL } -> text
            text.none { it in FORBIDDEN_IN_ARRAY_LITERAL } -> arrayElementName(text) ?: return false
            else -> return false
        }
        return name.length in MIN_LITERAL..MAX_LITERAL
    }

    private fun callFlags(pool: ConstantPool): Calls {
        var flags = 0
        var memberDynamic = false
        val sites = HashMap<Int, String>()
        val members = HashMap<Int, String>()
        var groups = 0
        var seeded = false
        val first = TreeMap<Int, String>()
        val visit = { index: Int ->
            val owner = pool.className(pool.memberClassIndex(index))
            if (owner != null) {
                val nameAndType = pool.memberNameAndTypeIndex(index)
                val name = pool.nameAndTypeName(nameAndType)
                val classified = SeedApis.classify(owner, name, pool.nameAndTypeDescriptor(nameAndType))
                flags = flags or classified
                if (classified and SeedApis.BY_NAME != 0) {
                    sites[index] = pool.nameAndTypeDescriptor(nameAndType)
                } else if (classified and SeedApis.DYNAMIC != 0) {
                    memberDynamic = true
                    val descriptor = pool.nameAndTypeDescriptor(nameAndType)
                    if (SeedApis.namedMember(owner, name, descriptor) || SeedApis.enumeratesMembers(owner, name)) {
                        members[index] = descriptor
                    }
                }
                val bits = NondeterministicApis.classify(owner, name, pool.nameAndTypeDescriptor(nameAndType))
                if (bits and NondeterministicApis.SEEDED != 0) seeded = true
                val found = bits and NondeterministicApis.GROUPS
                if (found != 0) {
                    groups = groups or found
                    for (group in GROUP_BITS) if (found and group != 0) first.putIfAbsent(group, "$owner.$name")
                }
            }
        }
        pool.forEachOfTag(ConstantPool.FIELD_REF) { index ->
            val owner = pool.className(pool.memberClassIndex(index))
            if (owner != null) {
                val name = pool.nameAndTypeName(pool.memberNameAndTypeIndex(index))
                if (NondeterministicApis.classifyField(owner, name) != 0) {
                    groups = groups or NondeterministicApis.RANDOM
                    first.putIfAbsent(NondeterministicApis.RANDOM, "$owner.$name")
                }
            }
        }
        pool.forEachOfTag(ConstantPool.METHOD_REF, visit)
        pool.forEachOfTag(ConstantPool.INTERFACE_METHOD_REF, visit)
        val timeBits = NondeterministicApis.DURATION or NondeterministicApis.CLOCK
        if (seeded && groups and timeBits != 0 && groups and NondeterministicApis.RANDOM == 0) {
            groups = groups or NondeterministicApis.RANDOM
            first[NondeterministicApis.RANDOM] = "seeded random source built from the time"
        }
        return Calls(flags, groups, first.map { NondeterministicCall(it.key, it.value) }, sites, memberDynamic, members)
    }

    private fun readModule(cursor: ByteCursor, bytes: ByteArray, pool: ConstantPool): List<ServiceProvision> {
        cursor.u2()
        cursor.skip(cursor.u2() * 2)
        repeat(2) { repeat(cursor.u2()) { skipMember(cursor) } }
        var provides: List<ServiceProvision> = emptyList()
        repeat(cursor.u2()) {
            val attributeName = pool.utf8(cursor.u2())
            val length = cursor.u4()
            if (length > cursor.remaining) {
                throw MalformedClassException("attribute length $length exceeds the remaining ${cursor.remaining} bytes", cursor.position)
            }
            val start = cursor.position
            cursor.skip(length)
            if (attributeName == "Module") {
                val body = ByteCursor(bytes, start, start + length.toInt())
                provides = readProvides(body, pool)
                if (body.remaining != 0) throw MalformedClassException("${body.remaining} trailing bytes in the Module attribute", body.position)
            }
        }
        if (cursor.remaining != 0) throw MalformedClassException("${cursor.remaining} trailing bytes after the class", cursor.position)
        return provides
    }

    private fun skipMember(cursor: ByteCursor) {
        cursor.skip(6)
        repeat(cursor.u2()) {
            cursor.u2()
            cursor.skip(cursor.u4())
        }
    }

    private fun readProvides(body: ByteCursor, pool: ConstantPool): List<ServiceProvision> {
        body.skip(6)
        body.skip(body.u2() * REQUIRES_SIZE)
        repeat(2) {
            repeat(body.u2()) {
                body.skip(4)
                body.skip(body.u2() * 2)
            }
        }
        body.skip(body.u2() * 2)
        val byService = TreeMap<String, TreeSet<String>>()
        repeat(body.u2()) {
            val service = pool.className(body.u2()) ?: throw MalformedClassException("provided service is not a class")
            val providers = byService.getOrPut(service) { TreeSet() }
            repeat(body.u2()) {
                providers.add(pool.className(body.u2()) ?: throw MalformedClassException("service provider is not a class"))
            }
        }
        return byService.map { (service, providers) -> ServiceProvision(service, providers.toList()) }
    }

    private const val MAGIC = 0xCAFEBABEL
    private const val MIN_MAJOR = 45
    private val GROUP_BITS = intArrayOf(
        NondeterministicApis.DURATION, NondeterministicApis.CLOCK, NondeterministicApis.RANDOM,
        NondeterministicApis.NETWORK, NondeterministicApis.CONTAINER,
    )
    private const val ACC_MODULE = 0x8000
    private const val REQUIRES_SIZE = 6
    private const val MIN_LITERAL = 2
    private const val MAX_LITERAL = 1024
    private const val MAX_WORD = 64
    private val CONCAT_TAG_CHARS = charArrayOf('\u0001', '\u0002')
    private val CONCAT_TAGS: Set<Char> = CONCAT_TAG_CHARS.toSet()

    private val CONTROL: String = buildString {
        for (code in 0..31) append(code.toChar())
        append(127.toChar())
    }

    private val FORBIDDEN_IN_LITERAL: String = ";(<>[ $CONTROL"
    private val FORBIDDEN_IN_PATH: String = "$FORBIDDEN_IN_LITERAL."
    private val TEXT_BREAKS: String = "$FORBIDDEN_IN_LITERAL'\"=,)]|&+^"
    private const val PATH_MARKS = "/."
    private const val TEXT_WHITESPACE = "\t\n\r"

    /** The text breaks a field or method descriptor and a generic signature never hold. */
    private val VALUE_BREAKS: String = " $CONTROL,'\"=|&]"
    private val REFERRING_TAGS = intArrayOf(ConstantPool.CLASS, ConstantPool.MODULE, ConstantPool.PACKAGE, ConstantPool.STRING)

    private val FORBIDDEN_IN_ARRAY_LITERAL: String = "(<> $CONTROL"
}
