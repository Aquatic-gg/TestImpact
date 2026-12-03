package gg.aquatic.testimpact.results

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Feeds a SHA-256 with length-prefixed fields, so two different field lists never produce the same byte stream. */
internal class DigestWriter {
    private val digest = MessageDigest.getInstance("SHA-256")

    fun int(value: Int): DigestWriter {
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array())
        return this
    }

    fun text(value: String): DigestWriter = bytes(value.toByteArray(Charsets.UTF_8))

    fun bytes(value: ByteArray): DigestWriter {
        int(value.size)
        digest.update(value)
        return this
    }

    fun texts(values: Collection<String>): DigestWriter {
        int(values.size)
        values.forEach(::text)
        return this
    }

    fun finish(): ByteArray = digest.digest()
}
