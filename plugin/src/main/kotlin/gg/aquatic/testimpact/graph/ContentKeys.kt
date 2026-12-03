package gg.aquatic.testimpact.graph

import gg.aquatic.testimpact.cache.ContentKey
import java.security.MessageDigest

/**
 * Collects the content key of each class a scan read. A class name found twice with different content (a shadowed
 * entry in a second root) has no key, because which one runs depends on the class path order.
 */
internal class ContentKeys {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val keys = HashMap<String, ContentKey>()
    private val ambiguous = HashSet<String>()

    fun digestOf(bytes: ByteArray): ContentKey = ContentKey.of(digest.digest(bytes))

    fun record(name: String, key: ContentKey) {
        val known = keys.putIfAbsent(name, key)
        if (known != null && known != key) ambiguous.add(name)
    }

    fun result(): Map<String, ContentKey> =
        if (ambiguous.isEmpty()) keys else keys.filterKeys { it !in ambiguous }
}
