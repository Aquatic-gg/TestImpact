package gg.aquatic.testimpact.seed.internal

/**
 * Classifies a called method by owner and name into the seed flags. Owners are binary names
 * (`java.lang.invoke.MethodHandles$Lookup`). Lambdas, string templates and records call through bootstrap
 * methods that are deliberately absent, so they never count as dynamic.
 */
internal object SeedApis {
    const val DYNAMIC = 1
    const val LOADER = 2
    const val BY_NAME = 4

    /** Bytes turned into a class: no selection signal (the base reflection list stays), only the result cache reads it. */
    const val DEFINES = 8

    /** A dynamic call that can reach a class by a name the code does not hold: `ServiceLoader` and any `Lookup` call that is no member lookup. */
    const val UNBOUNDED = 16

    private const val SERVICE_LOADER = "java.util.ServiceLoader"
    private const val LOOKUP = "java.lang.invoke.MethodHandles\$Lookup"
    private const val DEFINE_CLASS = "defineClass"
    private const val RETURNS_CLASS = ")Ljava/lang/Class;"
    private val byNameMethods = setOf("forName", "loadClass", "findClass")

    private val classReflection = setOf(
        "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
        "getField", "getFields", "getDeclaredField", "getDeclaredFields",
        "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors",
        "newInstance",
    )
    private val dynamicPrefixes = listOf("java.lang.reflect.", "kotlin.reflect.full.", "kotlin.reflect.jvm.")
    private const val REFLECT_ARRAY = "java.lang.reflect.Array"
    private val classLoadingOwners = setOf(
        "java.lang.Class", "java.lang.ClassLoader", "java.net.URLClassLoader", "java.security.SecureClassLoader",
        "java.lang.Module",
    )
    private val loaderMethods = setOf("resources")
    private val loaderPrefixes = listOf("getResource", "getSystemResource", "findResource")
    private val classLoadMethods = setOf("loadClass", "findClass")
    private val kotlinCalls = setOf("call", "callBy")
    private const val KOTLIN_REFLECT = "kotlin.reflect."
    private const val RESOURCE_BUNDLE = "java.util.ResourceBundle"

    /**
     * [descriptor] is the call's method descriptor. `defineClass` is protected and final, so a loader calls it unqualified
     * and javac names the loader's own class as owner, whatever that class is called; the name and a returned `Class`
     * identify it for any owner.
     */
    fun classify(owner: String, name: String, descriptor: String = ""): Int {
        var flags = 0
        if (isDynamic(owner, name)) {
            flags = flags or DYNAMIC
            flags = flags or confinement(owner, name)
            if (owner == SERVICE_LOADER || owner == LOOKUP && !isMemberLookup(name)) flags = flags or UNBOUNDED
        }
        if (isLoader(owner, name)) flags = flags or LOADER
        if (name == DEFINE_CLASS && (isClassLoading(owner) || owner == LOOKUP || descriptor.endsWith(RETURNS_CLASS))) {
            flags = flags or DEFINES
        }
        return flags
    }

    /**
     * [BY_NAME] marks a lookup of a class by its name, which a constant name confines to a class the seed graph already
     * sees. A `ServiceLoader` is never confined: its providers are named in files that are not part of the cache key.
     * Everything else dynamic is member reflection.
     */
    private fun confinement(owner: String, name: String): Int = when {
        isClassLoading(owner) -> if (name in byNameMethods) BY_NAME else 0
        owner == LOOKUP -> if (name == "findClass") BY_NAME else 0
        else -> 0
    }

    /** `findClass` is a lookup by name and counted by its call site; the others resolve members of a class already in hand. */
    private fun isMemberLookup(name: String): Boolean =
        name == "findClass" || name.startsWith("find") || name.startsWith("unreflect")

    /**
     * Javac names the static receiver type as owner, so `URLClassLoader.loadClass` is not `ClassLoader.loadClass`.
     * Name-only matching is therefore limited to the known JDK class and class loader types and to any owner whose
     * simple name ends with `ClassLoader`; a common name such as `call` or `newInstance` on other owners never counts.
     */
    private fun isClassLoading(owner: String): Boolean =
        owner in classLoadingOwners || owner.substringAfterLast('.').substringAfterLast('$').endsWith("ClassLoader")

    private fun isLoader(owner: String, name: String): Boolean = when {
        owner == RESOURCE_BUNDLE -> name == "getBundle"
        isClassLoading(owner) -> name in loaderMethods || loaderPrefixes.any(name::startsWith)
        else -> false
    }

    private fun isDynamic(owner: String, name: String): Boolean = when {
        isClassLoading(owner) -> name in classReflection || name in classLoadMethods
        owner == SERVICE_LOADER || owner == LOOKUP -> true
        owner == REFLECT_ARRAY -> false
        owner.startsWith(KOTLIN_REFLECT) && name in kotlinCalls -> true
        else -> dynamicPrefixes.any(owner::startsWith)
    }
}
