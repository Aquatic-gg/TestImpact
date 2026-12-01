package gg.aquatic.testimpact.seed.internal

import gg.aquatic.testimpact.graph.internal.classfile.ByteCursor
import gg.aquatic.testimpact.graph.internal.classfile.ConstantPool
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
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
        val flags = callFlags(pool)
        return SeedFacts(
            name = name,
            literals = literals(pool),
            dynamic = flags and SeedApis.DYNAMIC != 0,
            loadsResources = flags and SeedApis.LOADER != 0,
            provides = provides,
            words = words(pool),
            mentions = mentions(pool),
        )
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
        annotationPaths(pool, found)
        return found.toList()
    }

    /**
     * A constant with a slash and no dot that is not the name of a class, module or package entry is a value the
     * code never loads: the directory or the extension-less path of an annotation (`@SelectClasspathResource`).
     */
    private fun annotationPaths(pool: ConstantPool, found: MutableSet<String>) {
        val names = BooleanArray(pool.size)
        for (tag in NAMING_TAGS) {
            pool.forEachOfTag(tag) { index ->
                val name = pool.nameIndex(index)
                if (name in names.indices) names[name] = true
            }
        }
        pool.forEachOfTag(ConstantPool.UTF8) { index ->
            if (names[index] || !pool.utf8HasShape(index, '/', FORBIDDEN_IN_PATH)) return@forEachOfTag
            val text = pool.utf8(index)
            if (text.length in MIN_LITERAL..MAX_LITERAL) found.add(text)
        }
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
     * The paths and file names inside a string constant that is no literal because of a space or a bracket
     * (`"read core/x.yml first"`, the list `"a.yml, b.yml"`, the pattern `"core/[a-z]+.yml"`), cut at the characters
     * a path does not hold. A piece counts when it holds a slash or a dot.
     */
    private fun mentions(pool: ConstantPool): List<String> {
        val found = TreeSet<String>()
        pool.forEachOfTag(ConstantPool.STRING) { index ->
            val text = pool.stringValue(index)
            if ('/' !in text && '.' !in text) return@forEachOfTag
            for (part in text.split(*CONCAT_TAG_CHARS)) {
                if (part.none { it in FORBIDDEN_IN_LITERAL }) continue
                for (raw in part.split(*TEXT_BREAKS)) {
                    val piece = raw.trimEnd(':', '.')
                    if (('/' in piece || '.' in piece) && piece.length in MIN_LITERAL..MAX_LITERAL) found.add(piece)
                }
            }
        }
        return found.toList()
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

    private fun callFlags(pool: ConstantPool): Int {
        var flags = 0
        val visit = { index: Int ->
            val owner = pool.className(pool.memberClassIndex(index))
            if (owner != null) {
                flags = flags or SeedApis.classify(owner, pool.nameAndTypeName(pool.memberNameAndTypeIndex(index)))
            }
        }
        pool.forEachOfTag(ConstantPool.METHOD_REF, visit)
        pool.forEachOfTag(ConstantPool.INTERFACE_METHOD_REF, visit)
        return flags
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
    private val TEXT_BREAKS: CharArray = "$FORBIDDEN_IN_LITERAL'\"=,)]|&+^".toCharArray()
    private val NAMING_TAGS = intArrayOf(ConstantPool.CLASS, ConstantPool.MODULE, ConstantPool.PACKAGE)

    private val FORBIDDEN_IN_ARRAY_LITERAL: String = "(<> $CONTROL"
}
