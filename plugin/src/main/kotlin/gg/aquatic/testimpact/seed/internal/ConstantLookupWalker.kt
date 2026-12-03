package gg.aquatic.testimpact.seed.internal

import gg.aquatic.testimpact.graph.internal.classfile.ByteCursor
import gg.aquatic.testimpact.graph.internal.classfile.ConstantPool
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException

/**
 * Proves, per call site, that a class-by-name lookup takes a compile-time constant: the name (a class literal for a
 * `ServiceLoader`) is pushed by an `ldc` that feeds the call through one of a few fixed shapes, and no instruction
 * from that `ldc` to the call is the target of a jump, a switch or an exception handler, so no other value can reach
 * the call. Any other shape is not confined.
 */
internal object ConstantLookupWalker {

    /**
     * True when every call of a pool entry in [sites] (pool index to descriptor) in the methods of the class is a
     * confined shape. [cursor] stands right after `this_class`. Input that breaks the format throws
     * [MalformedClassException].
     */
    fun allConfined(cursor: ByteCursor, bytes: ByteArray, pool: ConstantPool, sites: Map<Int, String>): Boolean {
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
                    confined = Method(ByteCursor(bytes, start, start + length.toInt()), pool, sites).confined()
                }
            }
        }
        return confined
    }

    private class Method(private val body: ByteCursor, private val pool: ConstantPool, private val sites: Map<Int, String>) {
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
                if (ops[i] in INVOKES && args[i] in sites && !siteConfined(i, sites.getValue(args[i]))) return false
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

        private fun siteConfined(call: Int, descriptor: String): Boolean {
            val name = when (descriptor) {
                STRING_ONLY -> call - 1
                FOR_NAME -> loaderStart(call)
                    .let { if (it >= 2 && ops[it - 1] in ICONST_0..ICONST_1) it - 2 else -1 }
                SERVICE -> call - 1
                SERVICE_WITH_LOADER -> loaderStart(call).let { if (it >= 1) it - 1 else -1 }
                else -> -1
            }
            if (name < 0) return false
            val literal = if (descriptor == STRING_ONLY || descriptor == FOR_NAME) STRING else CLASS
            if (ops[name] != LDC && ops[name] != LDC_W || pool.tag(args[name]) != literal) return false
            for (i in name + 1..call) if (targets[starts[i]]) return false
            return true
        }

        /** Index of the first instruction of the class loader argument that ends right before [call], or -1. */
        private fun loaderStart(call: Int): Int {
            if (call < 1) return -1
            val last = call - 1
            if (ops[last] == ALOAD || ops[last] in ALOAD_0..ALOAD_3 || ops[last] == GETSTATIC) return last
            if (last < 1 || ops[last] != INVOKEVIRTUAL) return -1
            val before = last - 1
            return when {
                isMember(args[last], "java.lang.Thread", "getContextClassLoader") &&
                    ops[before] == INVOKESTATIC && isMember(args[before], "java.lang.Thread", "currentThread") -> before
                isMember(args[last], "java.lang.Class", "getClassLoader") &&
                    (ops[before] == LDC || ops[before] == LDC_W) && pool.tag(args[before]) == CLASS -> before
                else -> -1
            }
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
    private const val ICONST_0 = 0x03
    private const val ICONST_1 = 0x04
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
    private const val SERVICE = "(Ljava/lang/Class;)Ljava/util/ServiceLoader;"
    private const val SERVICE_WITH_LOADER = "(Ljava/lang/Class;Ljava/lang/ClassLoader;)Ljava/util/ServiceLoader;"
}
