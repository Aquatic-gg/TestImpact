package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class GreetingPropertyTest {
    @Test
    fun theBuildScriptSuppliesTheGreeting() {
        assertEquals("hello", System.getProperty("corpus.greeting"))
    }
}
