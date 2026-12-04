package gg.aquatic.testimpact.gradle.internal

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** An output stream that hands every complete line (and a last unterminated one on close) to [sink]; for the output of a child process. */
internal class LineSink(private val sink: (String) -> Unit) : OutputStream() {
    private val buffer = ByteArrayOutputStream()

    override fun write(b: Int) {
        when (b) {
            '\n'.code -> flushLine()
            else -> buffer.write(b)
        }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        for (i in off until off + len) write(b[i].toInt())
    }

    override fun close() {
        if (buffer.size() > 0) flushLine()
    }

    private fun flushLine() {
        val line = buffer.toString(Charsets.UTF_8).trimEnd('\r')
        buffer.reset()
        sink(line)
    }
}
