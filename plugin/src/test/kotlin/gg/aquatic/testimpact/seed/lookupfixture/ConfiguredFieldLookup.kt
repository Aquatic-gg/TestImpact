package gg.aquatic.testimpact.seed.lookupfixture

/** Shaped like `ExposedConnector` of Waves: a private field of a class constant looked up by a name held in a property. */
open class ConfiguredFieldLookup(private val field: String = "loader") {
    fun detach(): Any? {
        val found = ClassLoader::class.java.getDeclaredField(field)
        found.isAccessible = true
        return found.get(null)
    }
}
