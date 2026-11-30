// recall-scenario: class-name-resource
package core

import java.util.Properties

class Handlers {
    fun labelOf(): String {
        val properties = Properties()
        val stream = Handlers::class.java.getResourceAsStream("/core/handlers.properties")
        stream.use { properties.load(it) }
        val type = Class.forName(properties.getProperty("handler"))
        val handler = type.getDeclaredConstructor().newInstance()
        return type.getMethod("label").invoke(handler) as String
    }
}
