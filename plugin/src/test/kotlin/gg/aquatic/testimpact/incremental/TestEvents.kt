package gg.aquatic.testimpact.incremental

import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestResult
import java.lang.reflect.Proxy

/** Stand-ins for the Gradle test events a [GreenRunListener] sees; the interfaces are too wide to implement by hand. */
internal object TestEvents {
    fun descriptor(parent: TestDescriptor? = null, className: String? = null): TestDescriptor =
        proxy(TestDescriptor::class.java) { name ->
            when (name) {
                "getParent" -> parent
                "getClassName" -> className
                else -> null
            }
        }

    fun result(type: TestResult.ResultType, count: Long = 3, failure: Throwable? = null): TestResult =
        proxy(TestResult::class.java) { name ->
            when (name) {
                "getResultType" -> type
                "getTestCount" -> count
                "getException" -> failure
                else -> null
            }
        }

    private fun <T : Any> proxy(type: Class<T>, answer: (String) -> Any?): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> answer(method.name) })
}
