package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.DataFiles
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot

/**
 * Maps change detection to graph seeds. Source files and resources of a known root seed the graph; a change that
 * cannot be mapped, including a Java or Kotlin file outside every known source root, is reported as [Forced] instead
 * of being dropped.
 */
internal object Seeds {

    fun from(detection: ChangeDetection): SeedSet = when (detection) {
        is ChangeDetection.Unknown -> SeedSet(
            emptyList(),
            Forced(SelectionUnknownReason.CHANGES_UNKNOWN, "${detection.reason}: ${detection.detail}"),
        )

        is ChangeDetection.Known -> fromFiles(detection.files)
    }

    private fun fromFiles(files: List<ChangedFile>): SeedSet {
        val seeds = mutableListOf<Seed>()
        val others = mutableListOf<OtherChange>()
        val data = mutableListOf<OtherChange>()
        var forced: Forced? = null
        for (file in files.sortedBy { it.path }) {
            val kinds = listOfNotNull(file.before?.kind, file.after?.kind)
            val problem = when {
                FileKind.BUILD_LOGIC in kinds -> "build logic change: ${file.path}"
                FileKind.RESOURCE in kinds -> {
                    val seed = resourceSeed(file)
                    if (seed == null) {
                        if (forced == null) {
                            forced = Forced(SelectionUnknownReason.RESOURCE_NOT_MAPPED, "resource change: ${file.path}")
                        }
                    } else {
                        seeds.add(seed)
                    }
                    null
                }

                FileKind.SOURCE in kinds -> {
                    val seed = sourceSeed(file)
                    if (seed == null) "classes of ${file.path} could not be resolved" else {
                        seeds.add(seed)
                        null
                    }
                }

                FileKind.OTHER in kinds && (file.path.endsWith(".java") || file.path.endsWith(".kt")) ->
                    "source outside known source roots: ${file.path}"

                FileKind.OTHER in kinds -> {
                    val paths = listOfNotNull(file.before, file.after).map { it.path.replace('\\', '/') }
                    val after = file.after?.path?.replace('\\', '/')
                    val gone = listOfNotNull(file.before?.path?.replace('\\', '/')?.takeIf { it != after })
                    val change = OtherChange(file.path, paths.distinct().sorted(), gone)
                    others.add(change)
                    if (listOfNotNull(file.before, file.after).any { DataFiles.isNarrowed(it) }) data.add(change)
                    null
                }

                else -> null
            }
            if (problem != null && forced == null) {
                forced = Forced(SelectionUnknownReason.CHANGE_NOT_MAPPED, problem)
            }
        }
        val ordered = seeds
            .sortedWith(
                compareBy(
                    { it.origin },
                    { it.classes.joinToString(",") },
                    { it.sourceKeys.joinToString(",") },
                    { it.resources.joinToString(",") },
                ),
            )
            .distinct()
        return SeedSet(ordered, forced, others.distinct().sortedBy { it.origin }, data.distinct().sortedBy { it.origin })
    }

    /**
     * Both sides of a changed resource seed the walk, so a rename or a delete starts at the path that was read before
     * as well. A side that is not a resource of a known root (a file moved in from or out to elsewhere) is not mapped.
     */
    private fun resourceSeed(file: ChangedFile): Seed? {
        val sides = listOfNotNull(file.before, file.after)
        if (sides.isEmpty() || sides.any { it.kind != FileKind.RESOURCE }) return null
        val paths = sides.map {
            it.resourcePath?.replace('\\', '/')?.removePrefix("/")?.takeIf(String::isNotEmpty) ?: return null
        }
        return Seed(file.path, emptyList(), emptyList(), resources = paths.distinct().sorted())
    }

    private fun sourceSeed(file: ChangedFile): Seed? {
        val before = file.before?.takeIf { it.kind == FileKind.SOURCE }
        val after = file.after?.takeIf { it.kind == FileKind.SOURCE }
        val sides = if (before != null && after != null && !before.classesResolved && after.classesResolved) {
            listOf(after)
        } else {
            listOfNotNull(before, after)
        }
        // A side without classes (package-info, a file of typealiases only, an emptied file) changes meaning without
        // any class to start the walk from.
        if (sides.isEmpty() || sides.any { !it.classesResolved || it.classes.isEmpty() }) return null
        val classes = sides.flatMap { it.classes }.distinct().sorted()
        val keys = sides.mapNotNull { sourceKey(it) }.distinct().sorted()
        val kept = after?.classes.orEmpty().toSet()
        val removed = if (before != null && before.classesResolved) {
            before.classes.filter { it !in kept }.distinct().sorted()
        } else {
            emptyList()
        }
        return Seed(file.path, classes, keys, sides.any { !it.classesCompiled }, removed = removed)
    }

    private fun sourceKey(side: FileSnapshot): String? {
        val first = side.classes.firstOrNull() ?: return null
        val pkg = first.substringBeforeLast('.', "").replace('.', '/')
        val name = side.path.substringAfterLast('/')
        return if (pkg.isEmpty()) name else "$pkg/$name"
    }
}
