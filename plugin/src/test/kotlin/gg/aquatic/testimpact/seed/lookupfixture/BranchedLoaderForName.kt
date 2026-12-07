package gg.aquatic.testimpact.seed.lookupfixture

/** A constant name whose class loader is chosen by a branch: the call is a jump target after the name, so no proof. */
object BranchedLoaderForName {
    fun load(first: Boolean, a: ClassLoader, b: ClassLoader): Class<*> = Class.forName("org.sqlite.SQLiteDataSource", true, if (first) a else b)
}
