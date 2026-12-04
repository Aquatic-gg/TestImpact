package appk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ConventionFlagTest {
    @Test
    fun theConventionPluginSuppliesTheFlag() {
        assertEquals("on", System.getProperty("corpus.flag"))
    }
}
