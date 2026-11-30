package gg.aquatic.testimpact.graph.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClassEntryNameTest {
    @Test
    fun `a path becomes a binary name`() {
        assertEquals("p.A", ClassEntryName.of("p/A.class"))
        assertEquals("p.sub.Outer\$1", ClassEntryName.of("p/sub/Outer\$1.class"))
        assertEquals("p.Outer\$x() says (y)\$1", ClassEntryName.of("p/Outer\$x() says (y)\$1.class"))
        assertEquals("Root", ClassEntryName.of("Root.class"))
    }

    @Test
    fun `entries without a class name give null`() {
        assertNull(ClassEntryName.of("module-info.class"))
        assertNull(ClassEntryName.of("META-INF/versions/9/p/A.class"))
        assertNull(ClassEntryName.of("META-INF/versions/9/module-info.class"))
        assertNull(ClassEntryName.of("p/A.txt"))
        assertNull(ClassEntryName.of(".class"))
        assertNull(ClassEntryName.of("/A.class"))
        assertNull(ClassEntryName.of("p//A.class"))
    }
}
