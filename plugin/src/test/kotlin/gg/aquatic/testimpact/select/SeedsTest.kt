package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SeedsTest {

    private fun source(path: String, vararg classes: String, resolved: Boolean = true) =
        FileSnapshot(path, FileKind.SOURCE, classes.toList(), classesResolved = resolved)

    private fun known(vararg files: ChangedFile) = ChangeDetection.Known("main", "a", "b", files.toList())

    private fun modified(snapshot: FileSnapshot) = ChangedFile(ChangeStatus.MODIFIED, snapshot, snapshot)

    @Test
    fun `unknown detection forces CHANGES_UNKNOWN`() {
        val set = Seeds.from(ChangeDetection.Unknown(UnknownReason.SHALLOW_CLONE, "shallow"))
        assertEquals(SelectionUnknownReason.CHANGES_UNKNOWN, set.forced?.reason)
        assertEquals(emptyList(), set.seeds)
    }

    @Test
    fun `source file seeds its classes and source key`() {
        val set = Seeds.from(known(modified(source("src/main/kotlin/p/q/Foo.kt", "p.q.Foo", "p.q.FooKt"))))
        assertNull(set.forced)
        assertEquals(
            listOf(Seed("src/main/kotlin/p/q/Foo.kt", listOf("p.q.Foo", "p.q.FooKt"), listOf("p/q/Foo.kt"))),
            set.seeds,
        )
    }

    @Test
    fun `a source file not compiled for the task becomes an unverified seed`() {
        val snapshot = FileSnapshot("lib/src/test/p/LibTest.kt", FileKind.SOURCE, listOf("p.LibTest"), classesCompiled = false)
        val set = Seeds.from(known(modified(snapshot)))
        assertNull(set.forced)
        assertEquals(true, set.seeds.single().unverified)
    }

    @Test
    fun `default package source key is the file name`() {
        val set = Seeds.from(known(modified(source("src/Top.java", "Top"))))
        assertEquals(listOf("Top.java"), set.seeds.single().sourceKeys)
    }

    @Test
    fun `deleted file uses the before classes`() {
        val file = ChangedFile(ChangeStatus.DELETED, source("a/Gone.kt", "a.Gone"), null)
        assertEquals(listOf("a.Gone"), Seeds.from(known(file)).seeds.single().classes)
    }

    @Test
    fun `added file uses the after classes`() {
        val file = ChangedFile(ChangeStatus.ADDED, null, source("a/New.kt", "a.New"))
        assertEquals(listOf("a.New"), Seeds.from(known(file)).seeds.single().classes)
    }

    @Test
    fun `rename keeps both sides and both source keys`() {
        val file = ChangedFile(ChangeStatus.RENAMED, source("a/Old.kt", "a.Old"), source("a/New.kt", "a.New"))
        val seed = Seeds.from(known(file)).seeds.single()
        assertEquals(listOf("a.New", "a.Old"), seed.classes)
        assertEquals(listOf("a/New.kt", "a/Old.kt"), seed.sourceKeys)
    }

    @Test
    fun `source file declaring no classes forces CHANGE_NOT_MAPPED`() {
        val unchanged = modified(source("p/package-info.java"))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, Seeds.from(known(unchanged)).forced?.reason)
        val emptied = ChangedFile(ChangeStatus.MODIFIED, source("a/X.kt", "a.X"), source("a/X.kt"))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, Seeds.from(known(emptied)).forced?.reason)
    }

    @Test
    fun `unresolved after side forces CHANGE_NOT_MAPPED`() {
        val file = ChangedFile(ChangeStatus.MODIFIED, source("a/X.kt", "a.X"), source("a/X.kt", resolved = false))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, Seeds.from(known(file)).forced?.reason)
    }

    @Test
    fun `unresolved deleted file forces`() {
        val file = ChangedFile(ChangeStatus.DELETED, source("a/X.kt", resolved = false), null)
        assertNotNull(Seeds.from(known(file)).forced)
    }

    @Test
    fun `removed classes are the base classes the after side no longer declares`() {
        val deleted = ChangedFile(ChangeStatus.DELETED, source("a/Gone.kt", "a.Gone", "a.GoneKt"), null)
        assertEquals(listOf("a.Gone", "a.GoneKt"), Seeds.from(known(deleted)).seeds.single().removed)

        val shrunk = ChangedFile(ChangeStatus.MODIFIED, source("a/X.kt", "a.A", "a.B"), source("a/X.kt", "a.A"))
        assertEquals(listOf("a.B"), Seeds.from(known(shrunk)).seeds.single().removed)

        assertEquals(emptyList(), Seeds.from(known(modified(source("a/X.kt", "a.A")))).seeds.single().removed)

        val added = ChangedFile(ChangeStatus.ADDED, null, source("a/New.kt", "a.New"))
        assertEquals(emptyList(), Seeds.from(known(added)).seeds.single().removed)

        val moved = ChangedFile(ChangeStatus.RENAMED, source("a/Old.kt", "a.A"), source("b/New.kt", "b.A"))
        assertEquals(listOf("a.A"), Seeds.from(known(moved)).seeds.single().removed)
    }

    @Test
    fun `an unresolved base side cannot name the removed classes, so the file is not mapped`() {
        val file = ChangedFile(ChangeStatus.MODIFIED, source("a/X.kt", resolved = false), source("a/X.kt", "a.X"))
        val seeds = Seeds.from(known(file))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, seeds.forced?.reason)
        assertEquals(emptyList(), seeds.seeds)
    }

    @Test
    fun `build logic forces, other is ignored`() {
        val build = modified(FileSnapshot("build.gradle.kts", FileKind.BUILD_LOGIC))
        val other = modified(FileSnapshot("README.md", FileKind.OTHER))

        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, Seeds.from(known(build)).forced?.reason)
        val ignored = Seeds.from(known(other))
        assertNull(ignored.forced)
        assertEquals(emptyList(), ignored.seeds)
    }

    @Test
    fun `a java or kotlin file outside every source root forces CHANGE_NOT_MAPPED`() {
        for (path in listOf("tools/Script.kt", "legacy/A.java")) {
            val forced = Seeds.from(known(modified(FileSnapshot(path, FileKind.OTHER)))).forced
            assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, forced?.reason)
            assertEquals("source outside known source roots: $path", forced?.detail)
        }
    }

    @Test
    fun `seeds are sorted and deduplicated and the first problem wins`() {
        val b = modified(source("b/B.kt", "b.B"))
        val a = modified(source("a/A.kt", "a.A"))
        val build = modified(FileSnapshot("z.gradle.kts", FileKind.BUILD_LOGIC))
        val resource = modified(FileSnapshot("m/res.txt", FileKind.RESOURCE, resourcePath = "res.txt"))
        val set = Seeds.from(known(b, a, a, build, resource))
        assertEquals(listOf("a/A.kt", "b/B.kt", "m/res.txt"), set.seeds.map { it.origin })
        assertEquals("build logic change: z.gradle.kts", set.forced?.detail)
    }

    private fun resource(path: String, resourcePath: String?, kind: FileKind = FileKind.RESOURCE) =
        FileSnapshot(path, kind, resourcePath = resourcePath)

    @Test
    fun `a resource seeds its path below the root`() {
        val snapshot = resource("m/src/main/resources/p/a.properties", "p/a.properties")
        val set = Seeds.from(known(modified(snapshot)))
        assertNull(set.forced)
        assertEquals(
            listOf(Seed("m/src/main/resources/p/a.properties", emptyList(), emptyList(), resources = listOf("p/a.properties"))),
            set.seeds,
        )
    }

    @Test
    fun `a windows path is normalised to forward slashes`() {
        val snapshot = resource("m/src/main/resources/p/a.properties", "p\\a.properties")
        assertEquals(listOf("p/a.properties"), Seeds.from(known(modified(snapshot))).seeds.single().resources)
    }

    @Test
    fun `a renamed resource seeds both paths`() {
        val file = ChangedFile(
            ChangeStatus.RENAMED,
            resource("r/p/old.txt", "p/old.txt"),
            resource("r/p/new.txt", "p/new.txt"),
        )
        assertEquals(listOf("p/new.txt", "p/old.txt"), Seeds.from(known(file)).seeds.single().resources)
    }

    @Test
    fun `an added and a deleted resource seed their only side`() {
        val added = ChangedFile(ChangeStatus.ADDED, null, resource("r/p/a.txt", "p/a.txt"))
        val deleted = ChangedFile(ChangeStatus.DELETED, resource("r/p/b.txt", "p/b.txt"), null)
        assertEquals(listOf("p/a.txt"), Seeds.from(known(added)).seeds.single().resources)
        assertEquals(listOf("p/b.txt"), Seeds.from(known(deleted)).seeds.single().resources)
    }

    @Test
    fun `a file outside every root is kept as a resource candidate with both sides`() {
        val moved = ChangedFile(
            ChangeStatus.RENAMED,
            FileSnapshot("config\\old.properties", FileKind.OTHER),
            FileSnapshot("config/new.properties", FileKind.OTHER),
        )
        val set = Seeds.from(known(moved))
        assertNull(set.forced)
        assertEquals(emptyList(), set.seeds)
        assertEquals(
            listOf(OtherChange("config/new.properties", listOf("config/new.properties", "config/old.properties"), listOf("config/old.properties"))),
            set.others,
        )
    }

    @Test
    fun `only the old side of a deleted or moved file outside every root is gone`() {
        val deleted = ChangedFile(ChangeStatus.DELETED, FileSnapshot("docs/a.md", FileKind.OTHER), null)
        val added = ChangedFile(ChangeStatus.ADDED, null, FileSnapshot("docs/b.md", FileKind.OTHER))
        val modified = modified(FileSnapshot("docs/c.md", FileKind.OTHER))
        val others = Seeds.from(known(deleted, added, modified)).others
        assertEquals(
            listOf(
                OtherChange("docs/a.md", listOf("docs/a.md"), listOf("docs/a.md")),
                OtherChange("docs/b.md", listOf("docs/b.md"), emptyList()),
                OtherChange("docs/c.md", listOf("docs/c.md"), emptyList()),
            ),
            others,
        )
    }

    @Test
    fun `a data file in a source tree is a data seed and also a resource candidate`() {
        val json = modified(FileSnapshot("core/src/test/data/expected.json", FileKind.OTHER))
        val readme = modified(FileSnapshot("docs/a.md", FileKind.OTHER))
        val image = modified(FileSnapshot("core/src/main/docs/a.png", FileKind.OTHER))
        val set = Seeds.from(known(json, readme, image))
        assertNull(set.forced)
        assertEquals(listOf("core/src/test/data/expected.json"), set.data.map { it.origin })
        assertEquals(3, set.others.size)
    }

    @Test
    fun `a data file under a configured source folder is never a data seed`() {
        val approved = modified(FileSnapshot("core/src/test/approvals/FooTest.bar.approved.txt", FileKind.OTHER, inSourceRoot = true))
        val json = modified(FileSnapshot("core/src/test/data/expected.json", FileKind.OTHER, inSourceRoot = true))
        val set = Seeds.from(known(approved, json))
        assertEquals(emptyList(), set.data)
        assertEquals(2, set.others.size)
    }

    @Test
    fun `a source file outside the roots is still not mapped and not a candidate`() {
        val set = Seeds.from(known(modified(FileSnapshot("x/Foo.kt", FileKind.OTHER))))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, set.forced?.reason)
        assertEquals(emptyList(), set.others)
    }

    @Test
    fun `a resource without a path or moved across kinds is not mapped`() {
        val noPath = Seeds.from(known(modified(resource("r/a.txt", null))))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, noPath.forced?.reason)
        assertEquals("resource change: r/a.txt", noPath.forced?.detail)
        assertEquals(emptyList(), noPath.seeds)

        val moved = ChangedFile(ChangeStatus.RENAMED, resource("a.txt", null, FileKind.OTHER), resource("r/a.txt", "a.txt"))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, Seeds.from(known(moved)).forced?.reason)
        val intoSource = ChangedFile(ChangeStatus.RENAMED, source("p/A.kt", "p.A"), resource("r/A.kt", "A.kt"))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, Seeds.from(known(intoSource)).forced?.reason)
    }

    @Test
    fun `an API dump change lands in data and others`() {
        val set = Seeds.from(known(modified(FileSnapshot("core/api/core.api", FileKind.OTHER))))
        assertNull(set.forced)
        assertEquals(listOf("core/api/core.api"), set.data.map { it.origin })
        assertEquals(listOf("core/api/core.api"), set.others.map { it.origin })
    }
}
