package gg.aquatic.testimpact.seed.lookupfixture

import java.lang.ref.WeakReference
import javax.sql.DataSource

/** Shaped like the SQLite driver of Waves storage: a constant name, a class loader from a call, then an instance. */
object ConstantDriverForName {
    const val DATA_SOURCE = "org.sqlite.SQLiteDataSource"

    @Volatile
    private var loader: WeakReference<ClassLoader>? = null

    fun use(loader: ClassLoader?) {
        this.loader = loader?.let(::WeakReference)
    }

    fun chosen(): ClassLoader? = loader?.get()

    private fun loader(): ClassLoader = chosen() ?: ConstantDriverForName::class.java.classLoader

    fun dataSource(): DataSource = dataSourceClass().getDeclaredConstructor().newInstance() as DataSource

    private fun dataSourceClass(): Class<*> = try {
        Class.forName(DATA_SOURCE, true, loader())
    } catch (e: ClassNotFoundException) {
        throw IllegalStateException("no driver $DATA_SOURCE", e)
    } catch (e: LinkageError) {
        throw IllegalStateException("no driver $DATA_SOURCE", e)
    }
}
