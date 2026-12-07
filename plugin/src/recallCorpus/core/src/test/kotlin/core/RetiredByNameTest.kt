package core

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class RetiredByNameTest {
    @Test
    fun theClassOfAModuleOffThisClasspathIsOnlyNamed() {
        assertThrows(ClassNotFoundException::class.java) { Class.forName("constlib.Retired") }
    }
}
