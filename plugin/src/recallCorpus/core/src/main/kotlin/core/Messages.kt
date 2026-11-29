// recall-scenario: resource-read
package core

import java.util.Properties

object Messages {
    fun text(key: String): String {
        val stream = Messages::class.java.getResourceAsStream("/core/messages.properties")
        val properties = Properties()
        stream.use { properties.load(it) }
        return properties.getProperty(key, "")
    }
}
