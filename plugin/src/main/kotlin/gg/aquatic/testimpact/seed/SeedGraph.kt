package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.seed.internal.PackageNames
import gg.aquatic.testimpact.seed.internal.PathForm
import gg.aquatic.testimpact.seed.internal.ResourceNaming
import java.util.concurrent.ConcurrentHashMap

/**
 * Immutable graph of the reverse edges bytecode references do not show: services, class and package names held in
 * string constants, descriptors, resource lookups and reflection. Nodes are binary class names and resource nodes
 * (see [resourceNode]). Fan-out over packages is resolved per query by walking the enclosing packages, so storage
 * stays linear. [dependents] keeps the contract of `DependencyGraph.dependents`: sorted by the dependent, one edge
 * per pair with the lowest [SeedKind], never a self edge, unscanned names are valid arguments.
 */
internal class SeedGraph private constructor(
    private val byName: Map<String, SeedFacts>,
    private val resources: List<ResourceFacts>,
    private val rules: SeedRules,
) {
    /** Scanned class names, sorted. */
    val classes: List<String> = byName.keys.sorted()

    private val dynamicNames: Set<String> = classes.filterTo(HashSet()) { dynamicByFacts(it) }
    private val cacheDynamicNames: Set<String> = classes.filterTo(HashSet()) {
        byName.getValue(it).cacheDynamic || rules.marksDynamic(PackageNames.of(it))
    }
    private val holders: Map<String, List<String>> = buildHolders()
    private val tokenResources: Map<String, List<String>> = buildTokenResources()
    private val serviceFiles: Map<String, String> = buildServiceFiles()
    private val providedBy: Map<String, List<String>> = buildProvidedBy()
    private val dynamicByPackage: Map<String, List<String>> = classes.filter { it in dynamicNames }.groupBy { PackageNames.of(it) }
    private val loaders: List<String> = classes.filter { byName.getValue(it).loadsResources }
    private val reflectors: List<String> = classes.filter { byName.getValue(it).dynamic }
    private val words: Set<String> by lazy { byName.values.flatMapTo(HashSet()) { facts -> facts.words.map { it.lowercase() } } }
    private val rootSpelled: Boolean by lazy { byName.values.any { ResourceNaming.spellsRoot(it.words, it.literals) } }

    /**
     * The path readings of every holder key, mention and resource content string, read once per distinct string per
     * graph, not per resource or per class: a string many classes or resources hold shares one list of readings.
     */
    private val readingsCache = ConcurrentHashMap<String, List<PathForm>>()
    private val holderReadings: List<Pair<String, List<PathForm>>> by lazy { holders.keys.map { it to readingsOf(it) } }
    private val mentionReadings: List<Pair<String, List<PathForm>>> by lazy {
        byName.values.flatMap { facts -> facts.mentions.map { facts.name to readingsOf(it) } }
    }

    /** Each distinct string of the resource contents with the resources that hold it. */
    private val contentReadings: List<Pair<List<PathForm>, List<String>>> by lazy {
        val holding = HashMap<String, MutableList<String>>()
        for (resource in resources) {
            if (resource.path.startsWith(DEPENDENCY_BUILD_FILES)) continue
            for (text in resource.tokens + resource.paths) {
                val paths = holding.getOrPut(text) { ArrayList(1) }
                if (paths.lastOrNull() != resource.path) paths.add(resource.path)
            }
        }
        holding.map { (text, paths) -> readingsOf(text) to paths }
    }
    private val opaqueText: Boolean by lazy { resources.any { it.opaque && !it.path.startsWith(DEPENDENCY_BUILD_FILES) } }
    private val byPackage: Map<String, List<String>> by lazy { classes.groupBy { PackageNames.of(it) } }
    /** Every key of the literal, service and descriptor indexes, sorted, for the range lookup of [nestedNamesOf]. */
    private val nameKeys: List<String> by lazy {
        (holders.keys + providedBy.keys + tokenResources.keys).toSortedSet().toList()
    }
    private val tokensByPath: Map<String, List<String>> by lazy { resources.associate { it.path to it.tokens } }

    /** True when [name] was scanned and either calls reflection APIs or lies under a `dynamicPackages` entry. */
    fun isDynamic(name: String): Boolean = name in dynamicNames

    /**
     * [isDynamic] as the result cache sees it: a class whose only dynamic calls are class-by-name lookups with a
     * constant name does not count, a `dynamicPackages` entry still does.
     */
    fun isCacheDynamic(name: String): Boolean = name in cacheDynamicNames

    /** The `NondeterministicApis` groups [name] reads outside its inputs, as bits; 0 when none or when it was not scanned. */
    fun nondeterministicGroups(name: String): Int = byName[name]?.nondeterministic ?: 0

    /** The first call of each group [name] reads, sorted by group; empty when none. */
    fun nondeterministicCalls(name: String): List<NondeterministicCall> = byName[name]?.nondeterministicCalls.orEmpty()

    /**
     * Whether every consumer of [node] is known: a scanned class holds the full resource path as a literal and
     * nothing else in the task may name the file, or the resource is a services file whose interface was scanned.
     * One rule decides the second half: no string of the task, read as a path by [ResourceNaming], names the file,
     * a directory that holds it or a pattern it matches, other than that full path. The strings are the literals,
     * the bare words, the annotation values and the paths inside longer texts of every scanned class, and what every
     * other text resource holds; the files under `META-INF/maven/` are the build files of a dependency and are left
     * out. The full path inside a text of a class that holds it as a literal does not count, that class is a
     * dependent already. A class whose words, or the first directories of its paths, spell a source or output root
     * (`"src"` with `"main"` or `"main/resources"`) names every resource, and so does a text resource whose content
     * was not kept ([ResourceFacts.opaque]). Such a
     * string is a way to reach the file that the walk does not follow (a directory that is walked, a name completed
     * at runtime, a pattern, a file opened through the file system, a configuration that hands the path to a
     * library). False means a consumer may exist that is unknown; [dependents] still returns the resource loaders as
     * a fallback, but a caller that needs the "uncertain, run everything" guarantee must run everything for such a
     * node. Classes are always attributed.
     */
    fun isAttributed(node: String): Boolean {
        if (!node.startsWith("/")) return true
        serviceFiles[node]?.let { return it in byName }
        val path = node.substring(1)
        val owners = holders[path] ?: return false
        if (rootSpelled || opaqueText) return false
        val naming = ResourceNaming(path)
        if (naming.namedByWord(words) || holderReadings.any { (key, readings) -> key != path && naming.namedBy(readings) }) return false
        if (mentionReadings.any { (owner, readings) -> naming.namedBy(readings) && !(owner in owners && naming.isFullPath(readings)) }) return false
        return contentReadings.none { (readings, from) -> from.any { it != path } && naming.namedBy(readings) }
    }

    /**
     * Whether any string of the task may name the file at the repo-relative [path], or a directory that holds it, by
     * the rule of [isAttributed] and without excepting its full path: a data file that is named can be read by a test,
     * one that is not named by anything cannot. A class that spells a source root or a text resource whose content was
     * not kept names everything.
     */
    fun namesFile(path: String): Boolean {
        if (rootSpelled || opaqueText) return true
        val naming = ResourceNaming(path)
        return naming.namedByWord(words) ||
            holderReadings.any { (_, readings) -> naming.namedBy(readings) } ||
            mentionReadings.any { (_, readings) -> naming.namedBy(readings) } ||
            contentReadings.any { (readings, _) -> naming.namedBy(readings) }
    }

    private fun readingsOf(text: String): List<PathForm> = readingsCache.computeIfAbsent(text, PathForm::readings)

    /** What depends on [node], a class name or a resource node. */
    fun dependents(node: String): List<SeedEdge> {
        val found = HashMap<String, SeedKind>()
        if (node.startsWith("/")) resourceDependents(node, found) else classDependents(node, found)
        found.remove(node)
        return found.map { SeedEdge(it.key, node, it.value) }.sortedWith(compareBy({ it.from }, { it.kind }))
    }

    /**
     * The nested class names below [name] (`name$...`) that a literal, a service file or a descriptor holds, sorted.
     * A change lists only top-level classes, so a deleted class is looked up through the names it nested.
     * A class that stays is looked up the same way, so a nested class removed from it is walked by name too.
     */
    fun nestedNamesOf(name: String): List<String> {
        val from = lowerBound(name + "$")
        val to = lowerBound(name + "%")
        return if (from >= to) emptyList() else nameKeys.subList(from, to)
    }

    /** `$` is followed by `%` in the character order, so the keys starting with `name$` are the range [name$, name%). */
    private fun lowerBound(key: String): Int {
        val at = nameKeys.binarySearch(key)
        return if (at >= 0) at else -at - 1
    }

    private fun classDependents(name: String, found: MutableMap<String, SeedKind>) {
        val packages = PackageNames.withAncestors(PackageNames.of(name))
        providedBy[name]?.forEach { found.keep(it, SeedKind.SERVICE) }
        holders[name]?.forEach { found.keep(it, SeedKind.CLASS_NAME) }
        tokenResources[name]?.forEach { found.keep(it, SeedKind.DESCRIPTOR) }
        for (pkg in packages) {
            if ('.' in pkg) {
                holders[pkg]?.forEach { found.keep(it, SeedKind.PACKAGE_NAME) }
                tokenResources[pkg]?.forEach { found.keep(it, SeedKind.DESCRIPTOR) }
            }
            dynamicByPackage[pkg]?.forEach { found.keep(it, SeedKind.DYNAMIC) }
        }
        if (rules.marksDynamic(PackageNames.of(name))) reflectors.forEach { found.keep(it, SeedKind.DYNAMIC) }
    }

    /**
     * Besides the holders of the path, the loaders and the reflecting classes around it, a resource is read on behalf
     * of classes that never name it: a library derives the file from a class of the same package and the same name
     * (`OrderMapper.xml`, `Order.hbm.xml`, `OrderTest-context.xml` beside the class), and a descriptor configures
     * the classes it names. Both are dependents, so their tests run when the file changes. The class name is compared
     * as written, the way those libraries build the file name from it.
     */
    private fun resourceDependents(node: String, found: MutableMap<String, SeedKind>) {
        val path = node.substring(1)
        serviceFiles[node]?.let { found.keep(it, SeedKind.SERVICE) }
        for (suffix in suffixes(path)) holders[suffix]?.forEach { found.keep(it, SeedKind.RESOURCE_NAME) }
        loaders.forEach { found.keep(it, SeedKind.RESOURCE_LOADER) }
        val directory = path.substringBeforeLast('/', "").replace('/', '.')
        for (pkg in PackageNames.withAncestors(directory)) {
            dynamicByPackage[pkg]?.forEach { found.keep(it, SeedKind.DYNAMIC) }
        }
        val names = ResourceNaming.nameForms(path.substringAfterLast('/'))
        byPackage[directory]?.forEach { name ->
            val simple = name.substring(directory.length).removePrefix(".").substringBefore('$')
            if (simple in names) found.keep(name, SeedKind.RESOURCE_NAME)
        }
        tokensByPath[path]?.forEach { if (it in byName) found.keep(it, SeedKind.DESCRIPTOR) }
    }

    private fun MutableMap<String, SeedKind>.keep(from: String, kind: SeedKind) {
        merge(from, kind) { a, b -> if (a <= b) a else b }
    }

    private fun dynamicByFacts(name: String): Boolean =
        byName.getValue(name).dynamic || rules.marksDynamic(PackageNames.of(name))

    private fun buildHolders(): Map<String, List<String>> {
        val result = HashMap<String, MutableList<String>>()
        for (name in classes) {
            for (literal in byName.getValue(name).literals) {
                val list = result.getOrPut(normalise(literal)) { ArrayList() }
                if (list.lastOrNull() != name) list.add(name)
            }
        }
        return result
    }

    private fun buildTokenResources(): Map<String, List<String>> {
        val result = HashMap<String, MutableList<String>>()
        for (resource in resources) {
            if (!resource.descriptor) continue
            val node = resourceNode(resource.path)
            for (token in resource.tokens) result.getOrPut(token) { ArrayList() }.add(node)
        }
        return result
    }

    private fun buildServiceFiles(): Map<String, String> {
        val result = HashMap<String, String>()
        for (resource in resources) {
            val service = resource.path.removePrefix(SERVICES_DIRECTORY)
            if (service != resource.path && service.isNotEmpty() && '/' !in service) {
                result[resourceNode(resource.path)] = service
            }
        }
        return result
    }

    private fun buildProvidedBy(): Map<String, List<String>> {
        val result = HashMap<String, MutableList<String>>()
        for (name in classes) {
            for (provision in byName.getValue(name).provides) {
                for (provider in provision.providers) result.getOrPut(provider) { ArrayList() }.add(provision.service)
            }
        }
        return result
    }

    private fun suffixes(path: String): List<String> = suffixesOf(path)

    companion object {
        private fun suffixesOf(path: String): List<String> {
            val result = arrayListOf(path)
            var from = path.indexOf('/')
            while (from >= 0) {
                result.add(path.substring(from + 1))
                from = path.indexOf('/', from + 1)
            }
            return result
        }

        private const val SERVICES_DIRECTORY = "META-INF/services/"
        private const val DEPENDENCY_BUILD_FILES = "META-INF/maven/"

        /**
         * Builds the graph. Facts sharing a name (the same class or resource on several roots) are merged into the
         * union of their facts, so the result does not depend on the order of the arguments.
         */
        fun of(classes: Collection<SeedFacts>, resources: Collection<ResourceFacts>, rules: SeedRules): SeedGraph =
            SeedGraph(
                classes.groupBy { it.name }.mapValues { mergeClass(it.value) },
                resources.groupBy { it.path }.map { mergeResource(it.value) }.sortedBy { it.path },
                rules,
            )

        fun of(inputs: SeedInputs, rules: SeedRules): SeedGraph = of(inputs.classes, inputs.resources, rules)

        /** The node of a resource: its path below the root with forward slashes, preceded by one slash. */
        fun resourceNode(resourcePath: String): String = "/" + resourcePath.replace('\\', '/').removePrefix("/")

        private fun normalise(literal: String): String = literal.removePrefix("/").removeSuffix(".")

        private fun mergeClass(group: List<SeedFacts>): SeedFacts {
            if (group.size == 1) return group[0]
            return SeedFacts(
                name = group[0].name,
                literals = group.flatMap { it.literals }.distinct().sorted(),
                words = group.flatMap { it.words }.distinct().sorted(),
                mentions = group.flatMap { it.mentions }.distinct().sorted(),
                dynamic = group.any { it.dynamic },
                cacheDynamic = group.any { it.cacheDynamic },
                unboundedLoad = group.any { it.unboundedLoad },
                loadsResources = group.any { it.loadsResources },
                nondeterministic = group.fold(0) { bits, facts -> bits or facts.nondeterministic },
                nondeterministicCalls = group.flatMap { it.nondeterministicCalls }.sortedWith(compareBy({ it.group }, { it.api }))
                    .distinctBy { it.group },
                provides = group.flatMap { it.provides }.groupBy { it.service }
                    .map { (service, parts) -> ServiceProvision(service, parts.flatMap { it.providers }.distinct().sorted()) }
                    .sortedBy { it.service },
            )
        }

        private fun mergeResource(group: List<ResourceFacts>): ResourceFacts {
            if (group.size == 1) return group[0]
            return ResourceFacts(
                path = group[0].path,
                tokens = group.flatMap { it.tokens }.distinct().sorted(),
                descriptor = group.any { it.descriptor },
                onClassRoot = group.any { it.onClassRoot },
                paths = group.flatMap { it.paths }.distinct().sorted(),
                opaque = group.any { it.opaque },
            )
        }
    }
}
