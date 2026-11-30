package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BannerTest {
    @Test
    fun readsTheRootLevelBanner() {
        assertEquals("welcome", Banner.text())
    }
}
