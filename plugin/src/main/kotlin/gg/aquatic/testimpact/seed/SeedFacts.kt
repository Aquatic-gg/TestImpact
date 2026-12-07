package gg.aquatic.testimpact.seed

/**
 * What one class file says that its bytecode references do not: the unit that can be cached per class.
 *
 * - [name]: binary name of the class.
 * - [literals]: sorted, distinct Utf8 constants that look like a dotted name or a resource path, and string constants
 *   with a slash and no dot.
 * - [dynamic]: the class calls reflection or service loading APIs, so what it reaches is not visible in bytecode.
 * - [loadsResources]: the class calls a resource lookup such as `Class.getResource`.
 * - [provides]: `provides ... with ...` clauses when the class is a module descriptor, sorted by service.
 * - [words]: sorted, distinct string constants made of letters, digits, `_` and `-` only (a bare resource stem such as
 *   `limits`); they are never a dependency edge, only a way to tell that a resource may be named without its path.
 * - [mentions]: sorted, distinct paths and file names (a piece with a slash or a dot) found inside string constants
 *   that hold a text break (a message, a list, a glued `key=path`, JSON, a pattern), concatenation recipes read with
 *   `*` for each computed part, and annotation values (a constant no entry refers to); like [words] they only tell
 *   that a resource may be named, their class is never a holder through them.
 * - [nondeterministic]: the groups (`NondeterministicApis` bits) of what the class reads outside its inputs: a
 *   duration, the clock, an unseeded random source, the network or a container runtime; 0 for none. A seeded random
 *   source built next to a duration or clock read counts as random, because the seed may come from the clock.
 * - [nondeterministicCalls]: the first call of each group in [nondeterministic], sorted by group, for diagnostics.
 * - [cacheDynamic]: [dynamic] as the result cache sees it. False when the only dynamic calls are class-by-name lookups
 *   whose name is a compile-time constant that is also a literal of the class (the named class is a seed edge or a
 *   library class), proven per call site; a `ServiceLoader` never counts. True for a class that turns bytes into a class
 *   (`defineClass`), which selection does not see. Selection keeps using [dynamic].
 * - [unboundedLoad]: the class may load a class the graph does not reach from it: `defineClass`, a `ServiceLoader`, a
 *   `Lookup` call that is no member lookup, a lookup by a name that is not a proven constant (a class or a member), or a
 *   method enumeration whose receiver is not a class constant of a type that loads no class. False for member
 *   reflection and constant-name lookups alone, which act only on classes the graph or the literals name.
 */
internal data class SeedFacts(
    val name: String,
    val literals: List<String>,
    val dynamic: Boolean,
    val loadsResources: Boolean,
    val provides: List<ServiceProvision>,
    val words: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val nondeterministic: Int = 0,
    val nondeterministicCalls: List<NondeterministicCall> = emptyList(),
    val cacheDynamic: Boolean = dynamic,
    val unboundedLoad: Boolean = dynamic,
)
