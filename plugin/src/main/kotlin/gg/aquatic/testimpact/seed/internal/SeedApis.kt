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
    private const val METHOD_TYPE = "java.lang.invoke.MethodType"
    private const val DEFINE_CLASS = "defineClass"
    private const val RETURNS_CLASS = ")Ljava/lang/Class;"
    private val byNameMethods = setOf("forName", "loadClass", "findClass")
    private val namedClassMembers = setOf("getMethod", "getDeclaredMethod", "getField", "getDeclaredField")

    private val javaMemberLists = setOf("getMethods", "getDeclaredMethods")
    private const val KOTLIN_CLASSES = "kotlin.reflect.full.KClasses"
    private const val KOTLIN_CLASS = "kotlin.reflect.KClass"
    private val kotlinMemberLists = setOf(
        "getFunctions", "getMemberFunctions", "getDeclaredFunctions", "getDeclaredMemberFunctions", "getStaticFunctions",
        "getMemberExtensionFunctions", "getDeclaredMemberExtensionFunctions", "getDeclaredMembers",
    )

    /**
     * Method names that load a class from a name, bytes, a descriptor, a stream or metadata, or that look a method up
     * or list methods (called reflectively they take a computed name or list the loader's methods): a string constant
     * that holds one of them is reflection onto the loader.
     */
    val classLoadingNames = setOf(
        "forName", "loadClass", "findClass", "findSystemClass", "defineClass", "defineHiddenClass", "load", "loadInstalled",
        "fromMethodDescriptorString", "getPermittedSubclasses", "readObject", "readUnshared",
        "getMethod", "getDeclaredMethod", "findStatic", "findVirtual", "findSpecial", "getMembers",
    ) + javaMemberLists + kotlinMemberLists

    /**
     * Types whose methods load classes or reach the members of any class, so that a method picked from them by a
     * computed name may be a loader.
     */
    private val loadingTypes = setOf(
        SERVICE_LOADER, LOOKUP, METHOD_TYPE, "java.lang.invoke.MethodHandles", "java.lang.ModuleLayer",
        "java.io.ObjectInputStream", "java.beans.XMLDecoder", KOTLIN_CLASSES, KOTLIN_CLASS,
    )

    private val classReflection = setOf(
        "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
        "getField", "getFields", "getDeclaredField", "getDeclaredFields",
        "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors",
        "newInstance", "getPermittedSubclasses",
    )
    private val deserializers = setOf("java.io.ObjectInputStream", "java.beans.XMLDecoder")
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
            if (owner == SERVICE_LOADER || owner == LOOKUP && !isMemberLookup(name) || isUnbounded(owner, name)) flags = flags or UNBOUNDED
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

    /**
     * `findClass` is counted by its call site as a lookup by name; the other `find*` and `unreflect*` calls resolve
     * members of a class already in hand, and their name argument is proven apart (see [namedMember]).
     */
    private fun isMemberLookup(name: String): Boolean = name.startsWith("find") || name.startsWith("unreflect")

    /** Calls that turn a name, a descriptor, a stream or a class's metadata into classes with no by-name call site to prove. */
    private fun isUnbounded(owner: String, name: String): Boolean = when (owner) {
        "java.lang.Class" -> name == "getPermittedSubclasses"
        METHOD_TYPE -> name == "fromMethodDescriptorString"
        else -> owner in deserializers
    }

    /**
     * True for a member lookup that takes the member's name as a `String` (`Class.getMethod`, `Lookup.findVirtual`):
     * the name is a string the class holds only when it is a proven constant, else it may name a class loading method.
     */
    fun namedMember(owner: String, name: String, descriptor: String): Boolean {
        if ("Ljava/lang/String;" !in descriptor) return false
        return when (owner) {
            "java.lang.Class" -> name in namedClassMembers
            LOOKUP -> isMemberLookup(name) && name != "findClass"
            else -> false
        }
    }

    /**
     * True for a call that lists the methods of a class (`Class.getMethods`, Kotlin `KClass.functions`, `KClass.members`):
     * a method picked from the list by a computed name is a member lookup by that name, bounded only by the receiver.
     */
    fun enumeratesMembers(owner: String, name: String): Boolean = when (owner) {
        "java.lang.Class" -> name in javaMemberLists
        KOTLIN_CLASSES -> name in kotlinMemberLists
        KOTLIN_CLASS -> name == "getMembers"
        else -> false
    }

    /** True when a method of [type] (a binary name) may load a class: a method listed from it is no bound. */
    fun loadsClasses(type: String): Boolean = isClassLoading(type) || type in loadingTypes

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
        owner == SERVICE_LOADER || owner == LOOKUP || owner in deserializers -> true
        owner == METHOD_TYPE -> name == "fromMethodDescriptorString"
        owner == REFLECT_ARRAY -> false
        owner.startsWith(KOTLIN_REFLECT) && name in kotlinCalls -> true
        owner == KOTLIN_CLASS -> name == "getMembers"
        else -> dynamicPrefixes.any(owner::startsWith)
    }
}
