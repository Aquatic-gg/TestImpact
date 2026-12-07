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

    /**
     * A dynamic call that can reach a class by a name the code does not hold: `ServiceLoader`, any `Lookup` call that is
     * no member lookup, a deserializer and the calls of `unboundedCalls`.
     */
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

    private const val RESOURCE_BUNDLE = "java.util.ResourceBundle"
    private const val OBJECT_INPUT = "java.io.ObjectInput"
    private const val OBJECT_INPUT_STREAM = "ObjectInputStream"
    private const val CLASS_LOADER = "ClassLoader"
    private const val CLASS_LOADER_TYPE = "Ljava/lang/ClassLoader;"
    private const val STRING_TYPE = "Ljava/lang/String;"
    private const val XML = "javax.xml."
    private const val FACTORY = "Factory"
    private val factoryMethods = setOf("newInstance", "newFactory")

    /**
     * Calls outside the reflection API that load or link a class by a name, a descriptor or a library, run code by a
     * name (a script, a bean statement), or reach the methods of a class with no constant of it (bean introspection);
     * null stands for every method of the owner. None has a call site to prove, so each one is unbounded.
     */
    private val unboundedCalls: Map<String, Set<String>?> = mapOf(
        "java.beans.Introspector" to setOf("getBeanInfo"),
        "java.beans.BeanInfo" to setOf("getMethodDescriptors"),
        "java.beans.SimpleBeanInfo" to setOf("getMethodDescriptors"),
        "java.beans.MethodDescriptor" to setOf("getMethod"),
        "java.beans.Beans" to setOf("instantiate"),
        "java.beans.Statement" to null,
        "java.beans.Expression" to null,
        "java.beans.EventHandler" to null,
        RESOURCE_BUNDLE to setOf("getBundle"),
        "java.lang.constant.ClassDesc" to setOf("resolveConstantDesc"),
        "java.lang.constant.MethodTypeDesc" to setOf("resolveConstantDesc"),
        "javax.management.MBeanServer" to setOf("instantiate", "createMBean"),
        "javax.script.ScriptEngine" to setOf("eval"),
        "javax.script.AbstractScriptEngine" to setOf("eval"),
        "javax.script.CompiledScript" to setOf("eval"),
        "java.lang.System" to setOf("load", "loadLibrary"),
        "java.lang.Runtime" to setOf("load", "loadLibrary"),
        "java.lang.instrument.Instrumentation" to setOf(
            "redefineClasses", "retransformClasses", "appendToBootstrapClassLoaderSearch", "appendToSystemClassLoaderSearch",
        ),
    )

    /**
     * Method names that load a class from a name, bytes, a descriptor, a stream, metadata or a library, run code by a
     * name, or look a method up or list methods (called reflectively they take a computed name or list the loader's
     * methods): a string constant that holds one of them is reflection onto the loader.
     */
    val classLoadingNames = setOf(
        "forName", "loadClass", "findClass", "findSystemClass", "defineClass", "defineHiddenClass",
        "defineHiddenClassWithClassData", "load", "loadInstalled", "loadLibrary",
        "fromMethodDescriptorString", "getPermittedSubclasses", "readObject", "readUnshared",
        "getMethod", "getDeclaredMethod", "findStatic", "findVirtual", "findSpecial", "bind", "getMembers",
        "getBeanInfo", "getMethodDescriptors", "instantiate", "execute", "getValue", "create", "getBundle",
        "resolveConstantDesc", "newInstance", "newFactory", "createMBean", "eval",
        "redefineClasses", "retransformClasses", "appendToBootstrapClassLoaderSearch", "appendToSystemClassLoaderSearch",
    ) + javaMemberLists + kotlinMemberLists

    /**
     * Types whose methods load classes or reach the members of any class, so that a method picked from them by a
     * computed name may be a loader.
     */
    private val loadingTypes = setOf(
        SERVICE_LOADER, LOOKUP, METHOD_TYPE, "java.lang.invoke.MethodHandles", "java.lang.ModuleLayer",
        "java.io.ObjectInputStream", OBJECT_INPUT, "java.beans.XMLDecoder", KOTLIN_CLASSES, KOTLIN_CLASS,
    ) + unboundedCalls.keys

    private val classReflection = setOf(
        "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
        "getField", "getFields", "getDeclaredField", "getDeclaredFields",
        "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors",
        "newInstance", "getPermittedSubclasses",
    )
    private val deserializers = setOf("java.io.ObjectInputStream", OBJECT_INPUT, "java.beans.XMLDecoder")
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

    /**
     * [descriptor] is the call's method descriptor. `defineClass` is protected and final, so a loader calls it unqualified
     * and javac names the loader's own class as owner, whatever that class is called; the name and a returned `Class`
     * identify it for any owner.
     */
    fun classify(owner: String, name: String, descriptor: String = ""): Int {
        var flags = 0
        if (isDynamic(owner, name, descriptor)) {
            flags = flags or DYNAMIC
            flags = flags or confinement(owner, name)
            if (owner == SERVICE_LOADER || owner == LOOKUP && !isMemberLookup(name) || isUnbounded(owner, name, descriptor)) {
                flags = flags or UNBOUNDED
            }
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
    private fun isUnbounded(owner: String, name: String, descriptor: String): Boolean = when (owner) {
        "java.lang.Class" -> name == "getPermittedSubclasses"
        METHOD_TYPE -> name == "fromMethodDescriptorString"
        else -> isDeserializer(owner) || unboundedCall(owner, name, descriptor)
    }

    /** A deserializer reads class names from a stream: the JDK ones, and any owner named like `ObjectInputStream`. */
    private fun isDeserializer(owner: String): Boolean = owner in deserializers || simpleName(owner).endsWith(OBJECT_INPUT_STREAM)

    /**
     * One of [unboundedCalls], or a `javax.xml` factory made from a class name and a class loader
     * (`TransformerFactory.newInstance(String, ClassLoader)`). A missing [descriptor] counts as that shape.
     */
    private fun unboundedCall(owner: String, name: String, descriptor: String): Boolean {
        if (owner in unboundedCalls) return unboundedCalls[owner]?.contains(name) ?: true
        return isXmlFactory(owner) && name in factoryMethods &&
            (descriptor.isEmpty() || STRING_TYPE in descriptor && CLASS_LOADER_TYPE in descriptor)
    }

    private fun isXmlFactory(owner: String): Boolean = owner.startsWith(XML) && simpleName(owner).endsWith(FACTORY)

    private fun simpleName(owner: String): String = owner.substringAfterLast('.').substringAfterLast('$')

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
    fun loadsClasses(type: String): Boolean =
        isClassLoading(type) || type in loadingTypes || isDeserializer(type) || isXmlFactory(type)

    /**
     * Javac names the static receiver type as owner, so `URLClassLoader.loadClass` is not `ClassLoader.loadClass`.
     * Name-only matching is therefore limited to the known JDK class and class loader types and to any owner whose
     * simple name ends with `ClassLoader`; a common name such as `call` or `newInstance` on other owners never counts.
     */
    private fun isClassLoading(owner: String): Boolean = owner in classLoadingOwners || simpleName(owner).endsWith(CLASS_LOADER)

    private fun isLoader(owner: String, name: String): Boolean = when {
        owner == RESOURCE_BUNDLE -> name == "getBundle"
        isClassLoading(owner) -> name in loaderMethods || loaderPrefixes.any(name::startsWith)
        else -> false
    }

    private fun isDynamic(owner: String, name: String, descriptor: String): Boolean = when {
        isClassLoading(owner) -> name in classReflection || name in classLoadMethods
        owner == SERVICE_LOADER || owner == LOOKUP || isDeserializer(owner) -> true
        unboundedCall(owner, name, descriptor) -> true
        owner == METHOD_TYPE -> name == "fromMethodDescriptorString"
        owner == REFLECT_ARRAY -> false
        owner.startsWith(KOTLIN_REFLECT) && name in kotlinCalls -> true
        owner == KOTLIN_CLASS -> name == "getMembers"
        else -> dynamicPrefixes.any(owner::startsWith)
    }
}
