package gg.aquatic.testimpact.cache

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** What a cache file must have been written by to be trusted: the layout of the file and the plugin that parsed. */
internal data class CacheStamp(val formatVersion: Int, val pluginVersion: String) {
    companion object {
        /** Bump whenever `ClassFacts`, `ConstantField`, `EntryStat`, the stats section or the output of the class file reader changes. */
        const val FORMAT_VERSION: Int = 2

        private const val RESOURCE = "gg/aquatic/testimpact/plugin.properties"
        private const val UNKNOWN = "unknown"
        private const val UNFINGERPRINTED = "unfingerprinted"

        val current: CacheStamp by lazy { CacheStamp(FORMAT_VERSION, readPluginVersion()) }

        private const val SNAPSHOT = "-SNAPSHOT"

        /**
         * Every build of a development version carries the same number, so a snapshot version also names the build:
         * [build] is read only for it. A release version is its own name.
         */
        internal fun named(version: String, build: () -> String): String =
            if (version.endsWith(SNAPSHOT)) "$version+${build()}" else version

        private fun readPluginVersion(): String {
            val stream = CacheStamp::class.java.classLoader.getResourceAsStream(RESOURCE) ?: return UNKNOWN
            val version = stream.use { input ->
                val properties = Properties().apply { load(input) }
                properties.getProperty("version")?.takeIf { it.isNotBlank() } ?: UNKNOWN
            }
            return named(version, ::codeFingerprint)
        }

        /** Size and newest modification time of the code the plugin runs from; a fixed word when it cannot be read. */
        private fun codeFingerprint(): String = try {
            val location = Path.of(CacheStamp::class.java.protectionDomain.codeSource.location.toURI())
            if (Files.isDirectory(location)) {
                Files.walk(location).use { stream ->
                    var size = 0L
                    var newest = 0L
                    stream.filter { Files.isRegularFile(it) }.forEach {
                        size += Files.size(it)
                        newest = maxOf(newest, Files.getLastModifiedTime(it).toMillis())
                    }
                    "$size-$newest"
                }
            } else {
                "${Files.size(location)}-${Files.getLastModifiedTime(location).toMillis()}"
            }
        } catch (_: IOException) {
            UNFINGERPRINTED
        } catch (_: RuntimeException) {
            UNFINGERPRINTED
        }
    }
}
