package gg.aquatic.testimpact.seed.lookupfixture

import javax.sql.DataSource

/** [ConstantDriverForName] with the class name passed in: the same call shape, no constant to prove. */
object ComputedDriverForName {
    private fun loader(): ClassLoader = ComputedDriverForName::class.java.classLoader

    fun dataSource(name: String): DataSource =
        Class.forName(name, true, loader()).getDeclaredConstructor().newInstance() as DataSource
}
