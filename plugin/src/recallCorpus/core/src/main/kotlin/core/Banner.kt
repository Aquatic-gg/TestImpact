// recall-scenario: resource-root-level
package core

object Banner {
    fun text(): String {
        val stream = Banner::class.java.getResourceAsStream("/banner.txt")
        return stream.use { String(it.readAllBytes(), Charsets.UTF_8) }.trim()
    }
}
