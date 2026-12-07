package gg.aquatic.testimpact.seed.internal

import gg.aquatic.testimpact.graph.internal.classfile.ByteCursor
import gg.aquatic.testimpact.graph.internal.classfile.ConstantPool
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException

/**
 * Proves, per call site, that a class-by-name lookup takes a compile-time constant: the name is pushed by an `ldc`
 * that the stack, walked back over the later arguments by their known stack effect, carries to the call, and no instruction from that `ldc` to the call is the target
 * of a jump, a switch or an exception handler, so no other value can reach the call. Member lookups by name and method
 * enumerations are proven the same way, by their name or their receiver. Any other shape is not confined.
 */
internal object ConstantLookupWalker {

    /**
     * True when every call of a pool entry in [sites] (pool index to descriptor) in the methods of the class is a
     * confined shape and its constant satisfies [isLinked] (the seed graph links the name to a class). [cursor] stands
     * right after `this_class`. Input that breaks the format throws [MalformedClassException].
     */
    fun allConfined(
        cursor: ByteCursor,
        bytes: ByteArray,
        pool: ConstantPool,
        sites: Map<Int, String>,
        isLinked: (String) -> Boolean,
        members: Map<Int, String> = emptyMap(),
    ): Boolean {
        cursor.u2()
        cursor.skip(cursor.u2() * 2)
        repeat(cursor.u2()) {
            cursor.skip(6)
            repeat(cursor.u2()) {
                cursor.u2()
                cursor.skip(cursor.u4())
            }
        }
        var confined = true
        repeat(cursor.u2()) {
            cursor.skip(6)
            repeat(cursor.u2()) {
                val attribute = pool.utf8(cursor.u2())
                val length = cursor.u4()
                val start = cursor.position
                cursor.skip(length)
                if (confined && attribute == "Code") {
                    confined = Method(ByteCursor(bytes, start, start + length.toInt()), pool, sites, isLinked, members).confined()
                }
            }
        }
        return confined
    }

    private class Method(
        private val body: ByteCursor,
        private val pool: ConstantPool,
        private val sites: Map<Int, String>,
        private val isLinked: (String) -> Boolean,
        private val members: Map<Int, String>,
    ) {
        private var count = 0
        private lateinit var ops: IntArray
        private lateinit var args: IntArray
        private lateinit var starts: IntArray
        private lateinit var targets: BooleanArray

        fun confined(): Boolean {
            body.skip(4)
            val length = body.u4()
            if (length <= 0 || length > MAX_CODE) throw MalformedClassException("code length $length", body.position)
            val size = length.toInt()
            val codeStart = body.position
            ops = IntArray(size)
            args = IntArray(size)
            starts = IntArray(size)
            targets = BooleanArray(size)
            decode(codeStart, size)
            repeat(body.u2()) {
                body.u2()
                body.u2()
                target(body.u2(), size)
                body.u2()
            }
            for (i in 0 until count) {
                if (ops[i] !in INVOKES) continue
                if (args[i] in sites && !siteConfined(i, sites.getValue(args[i]))) return false
                if (args[i] in members && !memberConfined(i, members.getValue(args[i]))) return false
            }
            return true
        }

        private fun decode(codeStart: Int, size: Int) {
            val end = codeStart + size
            while (body.position < end) {
                val pc = body.position - codeStart
                val op = body.u1()
                ops[count] = op
                starts[count] = pc
                when (op) {
                    LDC -> args[count] = body.u1()
                    LDC_W, GETSTATIC, INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC -> args[count] = body.u2()
                    INVOKEINTERFACE -> {
                        args[count] = body.u2()
                        body.skip(2)
                    }
                    in IF_FIRST..JSR, IFNULL, IFNONNULL -> target(pc + body.s2(), size)
                    GOTO_W, JSR_W -> target(pc + body.u4().toInt(), size)
                    TABLESWITCH, LOOKUPSWITCH -> switch(op, pc, size)
                    WIDE -> body.skip(if (body.u1() == IINC) 4 else 2)
                    else -> body.skip(operandBytes(op))
                }
                if (body.position > end) throw MalformedClassException("instruction runs past the code", body.position)
                count++
            }
        }

        private fun switch(op: Int, pc: Int, size: Int) {
            body.skip(((4 - (pc + 1) % 4) % 4))
            target(pc + body.u4().toInt(), size)
            if (op == TABLESWITCH) {
                val low = body.u4().toInt()
                val high = body.u4().toInt()
                if (high < low) throw MalformedClassException("tableswitch range $low..$high", body.position)
                val entries = high.toLong() - low + 1
                if (entries * 4 > body.limit - body.position) throw MalformedClassException("tableswitch past the code", body.position)
                repeat(entries.toInt()) { target(pc + body.u4().toInt(), size) }
            } else {
                val pairs = body.u4()
                if (pairs < 0 || pairs * 8 > body.limit - body.position) throw MalformedClassException("lookupswitch past the code", body.position)
                repeat(pairs.toInt()) {
                    body.skip(4)
                    target(pc + body.u4().toInt(), size)
                }
            }
        }

        private fun target(pc: Int, size: Int) {
            if (pc !in 0 until size) throw MalformedClassException("jump target $pc outside of the code of $size bytes", body.position)
            targets[pc] = true
        }

        /**
         * True when the name of a class lookup (`forName(String)`, `loadClass(String)`, `forName(String, boolean,
         * ClassLoader)`) is pushed by an `ldc` that the seed graph links. The arguments after the name (the flag and the
         * class loader) are walked over by their stack effect: they cannot change a value already on the stack, and the
         * loader only picks where the named class comes from, not which name is loaded. The walk follows a constant or
         * local flag and a loader built from locals, fields, parameters and calls with no branch; a flag chosen by a
         * branch, a loader chosen by a branch, an array element or an `invokedynamic` is not followed and stays computed.
         */
        private fun siteConfined(call: Int, descriptor: String): Boolean {
            if (descriptor != STRING_ONLY && descriptor != FOR_NAME) return false
            val name = producer(call, ParameterTypes.of(descriptor).size)
            if (name < 0 || ops[name] != LDC && ops[name] != LDC_W || pool.tag(args[name]) != STRING) return false
            if (!isLinked(pool.stringValue(args[name]))) return false
            return (name + 1..call).none { targets[starts[it]] }
        }

        /**
         * True when the `String` argument of a member lookup is an `ldc` constant that is no class loading method: the
         * stack is walked back over the arguments after it, through a fixed set of instructions whose effect is known,
         * to the instruction that pushes the name, which must be that `ldc` itself (a value computed from constants, a
         * concatenation or a format, is no proof), and no instruction from the `ldc` to the call is a jump target. A
         * lookup without a `String` parameter is a method enumeration (see [enumerationConfined]).
         */
        private fun memberConfined(call: Int, descriptor: String): Boolean {
            val params = ParameterTypes.of(descriptor)
            val nameAt = params.indexOf(STRING_TYPE)
            if (nameAt < 0) return enumerationConfined(call)
            val i = producer(call, params.size - nameAt)
            if (i < 0) return false
            val name = (ops[i] == LDC || ops[i] == LDC_W) && pool.tag(args[i]) == STRING &&
                pool.stringValue(args[i]) !in SeedApis.classLoadingNames
            return name && (i + 1..call).none { targets[starts[it]] }
        }

        /**
         * Index of the instruction that pushes the value [depth] places below the top of the stack right before [call]
         * (1 is the top), walking back through instructions whose stack effect is known; -1 at any other instruction.
         * The caller proves that no instruction from the result to [call] is a jump target, so the walk is straight code.
         */
        private fun producer(call: Int, depth: Int): Int {
            var below = depth
            for (i in call - 1 downTo 0) {
                val (pops, pushes) = stackEffect(i) ?: return -1
                if (below <= pushes) return i
                below += pops - pushes
            }
            return -1
        }

        /**
         * True when a method enumeration runs on an `ldc` class constant (for Kotlin wrapped in `getOrCreateKotlinClass`)
         * whose methods load no class: a method picked from the list by a computed name then acts on that class only.
         * Any other receiver, a class loading type or a jump target from the `ldc` to the call is not confined.
         */
        private fun enumerationConfined(call: Int): Boolean {
            val wrapped = call >= 1 && ops[call - 1] == INVOKESTATIC && isMember(args[call - 1], KOTLIN_REFLECTION, KOTLIN_CLASS_OF)
            val receiver = if (wrapped) call - 2 else call - 1
            if (receiver < 0 || ops[receiver] != LDC && ops[receiver] != LDC_W || pool.tag(args[receiver]) != CLASS) return false
            val type = pool.className(args[receiver]) ?: return false
            return !SeedApis.loadsClasses(type) && (receiver + 1..call).none { targets[starts[it]] }
        }

        /** Values popped and pushed by instruction [i], or null for an instruction outside the set the walk understands. */
        private fun stackEffect(i: Int): Pair<Int, Int>? = when (val op = ops[i]) {
            in 0x01..0x08, 0x10, 0x11, 0x15, in 0x1a..0x1d, LDC, LDC_W, ALOAD, in ALOAD_0..ALOAD_3, GETSTATIC, NEW -> PUSH_ONE
            ANEWARRAY, CHECKCAST, GETFIELD -> 1 to 1
            DUP -> 1 to 2
            AASTORE -> 3 to 0
            in INVOKES -> {
                val descriptor = pool.nameAndTypeDescriptor(pool.memberNameAndTypeIndex(args[i]))
                val receiver = if (op == INVOKESTATIC) 0 else 1
                (ParameterTypes.of(descriptor).size + receiver) to (if (descriptor.endsWith(")V")) 0 else 1)
            }
            else -> null
        }

        private fun isMember(index: Int, owner: String, name: String): Boolean =
            pool.className(pool.memberClassIndex(index)) == owner && pool.nameAndTypeName(pool.memberNameAndTypeIndex(index)) == name
    }

    private fun operandBytes(op: Int): Int = when (op) {
        in 0x00..0x0f, in 0x1a..0x35, in 0x3b..0x83, in 0x85..0x98, in 0xac..0xb1, 0xbe, 0xbf, 0xc2, 0xc3 -> 0
        0x10, in 0x15..0x19, in 0x36..0x3a, RET, 0xbc -> 1
        0x11, 0x14, in 0xb3..0xb5, 0xbb, 0xbd, 0xc0, 0xc1, IINC -> 2
        0xc5 -> 3
        INVOKEDYNAMIC -> 4
        else -> throw MalformedClassException("unknown opcode $op")
    }

    private const val MAX_CODE = 65535L
    private const val CLASS = ConstantPool.CLASS
    private const val STRING = ConstantPool.STRING
    private const val LDC = 0x12
    private const val LDC_W = 0x13
    private const val ALOAD = 0x19
    private const val ALOAD_0 = 0x2a
    private const val ALOAD_3 = 0x2d
    private const val IINC = 0x84
    private const val IF_FIRST = 0x99
    private const val JSR = 0xa8
    private const val RET = 0xa9
    private const val TABLESWITCH = 0xaa
    private const val LOOKUPSWITCH = 0xab
    private const val GETSTATIC = 0xb2
    private const val GETFIELD = 0xb4
    private const val NEW = 0xbb
    private const val ANEWARRAY = 0xbd
    private const val CHECKCAST = 0xc0
    private const val DUP = 0x59
    private const val AASTORE = 0x53
    private val PUSH_ONE = 0 to 1
    private const val STRING_TYPE = "Ljava/lang/String;"
    private const val INVOKEVIRTUAL = 0xb6
    private const val INVOKESPECIAL = 0xb7
    private const val INVOKESTATIC = 0xb8
    private const val INVOKEINTERFACE = 0xb9
    private const val INVOKEDYNAMIC = 0xba
    private const val WIDE = 0xc4
    private const val IFNULL = 0xc6
    private const val IFNONNULL = 0xc7
    private const val GOTO_W = 0xc8
    private const val JSR_W = 0xc9
    private val INVOKES = INVOKEVIRTUAL..INVOKEINTERFACE

    private const val STRING_ONLY = "(Ljava/lang/String;)Ljava/lang/Class;"
    private const val FOR_NAME = "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;"
    private const val KOTLIN_REFLECTION = "kotlin.jvm.internal.Reflection"
    private const val KOTLIN_CLASS_OF = "getOrCreateKotlinClass"
}
