package gg.aquatic.testimpact.seed.lookupfixture

/** A constant name with the `initialize` flag passed in as a parameter (`iload`) and a loader from a call. */
object FlagDriverForName {
    fun load(initialize: Boolean): Class<*> = Class.forName("org.sqlite.SQLiteDataSource", initialize, FlagDriverForName::class.java.classLoader)
}
