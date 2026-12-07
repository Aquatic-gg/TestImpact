package gg.aquatic.testimpact.seed.internal

import kotlin.test.Test
import kotlin.test.assertEquals

class SeedApisTest {

    private val classMethods = listOf(
        "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
        "getField", "getFields", "getDeclaredField", "getDeclaredFields",
        "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors", "newInstance",
    )

    @Test
    fun `every reflective Class method is dynamic`() {
        for (name in classMethods) {
            val byName = if (name == "forName") SeedApis.BY_NAME else 0
            assertEquals(SeedApis.DYNAMIC or byName, SeedApis.classify("java.lang.Class", name), name)
        }
    }

    @Test
    fun `defineClass is a signal for the result cache only, selection sees what it saw before`() {
        assertEquals(SeedApis.DEFINES, SeedApis.classify("java.lang.ClassLoader", "defineClass"))
        assertEquals(SeedApis.DEFINES, SeedApis.classify("java.security.SecureClassLoader", "defineClass"))
        assertEquals(SeedApis.DEFINES, SeedApis.classify("com.acme.PluginClassLoader", "defineClass"))
        assertEquals(
            SeedApis.DYNAMIC or SeedApis.DEFINES or SeedApis.UNBOUNDED,
            SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "defineClass"),
        )
        val defines = "(Ljava/lang/String;[BII)Ljava/lang/Class;"
        assertEquals(SeedApis.DEFINES, SeedApis.classify("com.acme.ChildFirstLoader", "defineClass", defines))
        assertEquals(0, SeedApis.classify("com.acme.Service", "defineClass", "(I)V"))
    }

    @Test
    fun `lookups of a class by name carry the by name bit, member reflection does not`() {
        val byName = SeedApis.DYNAMIC or SeedApis.BY_NAME
        assertEquals(byName, SeedApis.classify("java.lang.Class", "forName"))
        assertEquals(byName, SeedApis.classify("java.lang.ClassLoader", "findClass"))
        assertEquals(byName, SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "findClass"))
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "findVirtual"))
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.lang.reflect.Method", "invoke"))
    }

    @Test
    fun `other Class methods are not dynamic`() {
        assertEquals(0, SeedApis.classify("java.lang.Class", "getName"))
        assertEquals(0, SeedApis.classify("java.lang.Class", "isInstance"))
    }

    @Test
    fun `loadClass is dynamic only on ClassLoader`() {
        assertEquals(SeedApis.DYNAMIC or SeedApis.BY_NAME, SeedApis.classify("java.lang.ClassLoader", "loadClass"))
        assertEquals(0,SeedApis.classify("java.lang.ClassLoader", "getParent"))
    }

    @Test
    fun `service loading and method handle lookups are dynamic for any member`() {
        for (name in listOf("load", "loadInstalled", "iterator", "findFirst")) {
            assertEquals(SeedApis.DYNAMIC or SeedApis.UNBOUNDED, SeedApis.classify("java.util.ServiceLoader", name), name)
        }
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.lang.invoke.MethodHandles\$Lookup", "findVirtual"))
    }

    @Test
    fun `permitted subclasses, descriptor parsing and deserializers are dynamic and unbounded`() {
        val both = SeedApis.DYNAMIC or SeedApis.UNBOUNDED
        assertEquals(both, SeedApis.classify("java.lang.Class", "getPermittedSubclasses"))
        assertEquals(both, SeedApis.classify("java.lang.invoke.MethodType", "fromMethodDescriptorString"))
        assertEquals(0, SeedApis.classify("java.lang.invoke.MethodType", "methodType"))
        for (name in listOf("<init>", "readObject", "resolveClass")) {
            assertEquals(both, SeedApis.classify("java.io.ObjectInputStream", name), name)
        }
        assertEquals(both, SeedApis.classify("java.beans.XMLDecoder", "readObject"))
    }

    @Test
    fun `reflection packages are dynamic except java lang reflect Array`() {
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.lang.reflect.Method", "invoke"))
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.lang.reflect.Proxy", "newProxyInstance"))
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("kotlin.reflect.full.KClasses", "getMemberProperties"))
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("kotlin.reflect.jvm.ReflectJvmMapping", "getJavaMethod"))
        assertEquals(0, SeedApis.classify("java.lang.reflect.Array", "newInstance"))
        assertEquals(0, SeedApis.classify("kotlin.reflect.KClass", "getSimpleName"))
    }

    @Test
    fun `bootstrap owners of lambdas, templates and records are not dynamic`() {
        assertEquals(0, SeedApis.classify("java.lang.invoke.LambdaMetafactory", "metafactory"))
        assertEquals(0, SeedApis.classify("java.lang.runtime.ObjectMethods", "bootstrap"))
        assertEquals(0, SeedApis.classify("java.lang.invoke.StringConcatFactory", "makeConcatWithConstants"))
    }

    @Test
    fun `resource lookups on Class, ClassLoader and Module are loaders`() {
        for (owner in listOf("java.lang.Class", "java.lang.ClassLoader", "java.lang.Module")) {
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "getResource"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "getResourceAsStream"), owner)
        }
        assertEquals(SeedApis.LOADER, SeedApis.classify("java.lang.ClassLoader", "getResources"))
        assertEquals(SeedApis.LOADER, SeedApis.classify("java.lang.ClassLoader", "getSystemResource"))
        assertEquals(SeedApis.LOADER, SeedApis.classify("java.lang.ClassLoader", "getSystemResourceAsStream"))
        assertEquals(0, SeedApis.classify("java.io.File", "getResource"))
    }

    @Test
    fun `class loader subclasses are matched by name`() {
        for (owner in listOf("java.net.URLClassLoader", "java.security.SecureClassLoader", "com.acme.PluginClassLoader", "a.B\$InnerClassLoader")) {
            assertEquals(SeedApis.DYNAMIC or SeedApis.BY_NAME, SeedApis.classify(owner, "loadClass"), owner)
            assertEquals(SeedApis.DYNAMIC or SeedApis.BY_NAME, SeedApis.classify(owner, "findClass"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "getResource"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "getResourceAsStream"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "findResource"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "findResources"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "resources"), owner)
            assertEquals(SeedApis.LOADER, SeedApis.classify(owner, "getSystemResource"), owner)
        }
        assertEquals(SeedApis.DYNAMIC, SeedApis.classify("java.net.URLClassLoader", "newInstance"))
        assertEquals(SeedApis.DYNAMIC or SeedApis.BY_NAME, SeedApis.classify("java.lang.Class", "findClass"))
        assertEquals(SeedApis.LOADER, SeedApis.classify("java.lang.Class", "findResource"))
    }

    @Test
    fun `common names on other owners are not reflection`() {
        for (name in listOf("loadClass", "findClass", "newInstance", "forName", "call", "getResource", "resources", "getMethod")) {
            assertEquals(0, SeedApis.classify("com.acme.Service", name), name)
        }
        assertEquals(0, SeedApis.classify("java.util.concurrent.Callable", "call"))
    }

    @Test
    fun `resource bundle lookups are loaders that may load a class bundle by a computed name`() {
        assertEquals(
            SeedApis.LOADER or SeedApis.DYNAMIC or SeedApis.UNBOUNDED,
            SeedApis.classify("java.util.ResourceBundle", "getBundle"),
        )
        assertEquals(0, SeedApis.classify("java.util.ResourceBundle", "getString"))
    }

    @Test
    fun `every ObjectInput and any owner named like ObjectInputStream is a deserializer`() {
        val both = SeedApis.DYNAMIC or SeedApis.UNBOUNDED
        assertEquals(both, SeedApis.classify("java.io.ObjectInput", "readObject"))
        assertEquals(both, SeedApis.classify("org.bukkit.util.io.BukkitObjectInputStream", "readObject"))
        assertEquals(both, SeedApis.classify("a.B\$SafeObjectInputStream", "<init>"))
        assertEquals(0, SeedApis.classify("java.io.ObjectOutputStream", "writeObject"))
        assertEquals(0, SeedApis.classify("java.io.DataInput", "readInt"))
        for (type in listOf("java.io.ObjectInput", "org.bukkit.util.io.BukkitObjectInputStream")) {
            assertEquals(true, SeedApis.loadsClasses(type), type)
        }
    }

    @Test
    fun `loader calls outside reflection are dynamic and unbounded`() {
        val both = SeedApis.DYNAMIC or SeedApis.UNBOUNDED
        val calls = listOf(
            "java.beans.Introspector" to "getBeanInfo",
            "java.beans.BeanInfo" to "getMethodDescriptors",
            "java.beans.MethodDescriptor" to "getMethod",
            "java.beans.Beans" to "instantiate",
            "java.beans.Statement" to "<init>",
            "java.beans.Statement" to "execute",
            "java.beans.Expression" to "getValue",
            "java.beans.EventHandler" to "create",
            "java.lang.constant.ClassDesc" to "resolveConstantDesc",
            "java.lang.constant.MethodTypeDesc" to "resolveConstantDesc",
            "javax.management.MBeanServer" to "instantiate",
            "javax.management.MBeanServer" to "createMBean",
            "javax.script.ScriptEngine" to "eval",
            "java.lang.System" to "load",
            "java.lang.System" to "loadLibrary",
            "java.lang.Runtime" to "loadLibrary",
            "java.lang.instrument.Instrumentation" to "redefineClasses",
            "java.lang.instrument.Instrumentation" to "retransformClasses",
            "java.lang.instrument.Instrumentation" to "appendToSystemClassLoaderSearch",
            "java.lang.instrument.Instrumentation" to "appendToBootstrapClassLoaderSearch",
        )
        for ((owner, name) in calls) {
            assertEquals(both, SeedApis.classify(owner, name), "$owner.$name")
            assertEquals(true, SeedApis.loadsClasses(owner), owner)
            assertEquals(true, name == "<init>" || name in SeedApis.classLoadingNames, name)
        }
        assertEquals(0, SeedApis.classify("java.beans.Introspector", "decapitalize"))
        assertEquals(0, SeedApis.classify("java.lang.System", "currentTimeMillis"))
        assertEquals(0, SeedApis.classify("javax.management.MBeanServer", "getAttribute"))
    }

    @Test
    fun `a javax xml factory made from a class name and a class loader is unbounded, the default factory is not`() {
        val both = SeedApis.DYNAMIC or SeedApis.UNBOUNDED
        val named = "(Ljava/lang/String;Ljava/lang/ClassLoader;)Ljavax/xml/transform/TransformerFactory;"
        assertEquals(both, SeedApis.classify("javax.xml.transform.TransformerFactory", "newInstance", named))
        assertEquals(both, SeedApis.classify("javax.xml.parsers.DocumentBuilderFactory", "newFactory", named.replace("transform/Transformer", "parsers/DocumentBuilder")))
        assertEquals(0, SeedApis.classify("javax.xml.parsers.DocumentBuilderFactory", "newInstance", "()Ljavax/xml/parsers/DocumentBuilderFactory;"))
        assertEquals(0, SeedApis.classify("javax.xml.parsers.DocumentBuilderFactory", "newDocumentBuilder", "()Ljavax/xml/parsers/DocumentBuilder;"))
    }

    @Test
    fun `reflection names of the bound handle, the hidden class with data and the bean descriptors count as class loading`() {
        for (name in listOf("bind", "defineHiddenClassWithClassData", "getBeanInfo", "getMethodDescriptors")) {
            assertEquals(true, name in SeedApis.classLoadingNames, name)
        }
    }

    @Test
    fun `kotlin reflect call and callBy are dynamic`() {
        for (owner in listOf("kotlin.reflect.KCallable", "kotlin.reflect.KFunction", "kotlin.reflect.KProperty1")) {
            assertEquals(SeedApis.DYNAMIC, SeedApis.classify(owner, "call"), owner)
            assertEquals(SeedApis.DYNAMIC, SeedApis.classify(owner, "callBy"), owner)
        }
        assertEquals(0, SeedApis.classify("kotlin.reflect.KFunction", "getName"))
    }
}
