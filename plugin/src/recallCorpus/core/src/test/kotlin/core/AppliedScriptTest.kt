package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppliedScriptTest {
    @Test
    fun theAppliedScriptSuppliesTheProperty() {
        assertEquals("yes", System.getProperty("corpus.extra"))
    }
}
