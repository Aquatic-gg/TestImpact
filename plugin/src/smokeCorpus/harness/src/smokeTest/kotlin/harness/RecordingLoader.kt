package harness

import java.net.URLClassLoader
import java.nio.file.Path

/** Loads the plugin jar the way a server does, parent first, and records every class it defines from the jar. */
class RecordingLoader(jar: Path, private val loaded: MutableSet<String>) :
    URLClassLoader(arrayOf(jar.toUri().toURL()), RecordingLoader::class.java.classLoader) {

    override fun findClass(name: String): Class<*> {
        val found = super.findClass(name)
        loaded.add(name)
        return found
    }
}
