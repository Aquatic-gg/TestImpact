package gg.aquatic.testimpact.recall

/**
 * What a mutant changes; the kinds are disjoint: a line inside an overriding function is only ever [CHANGE_INHERITED], a
 * file on the classpath resource path is [CHANGE_RESOURCE], a data file next to the sources that is no resource folder is
 * [CHANGE_DATA_FILE], a marked line of a module build script is [CHANGE_BUILD_SCRIPT], a marked dependency line of one
 * is [CHANGE_BUILD_DEPENDENCY], and a marked line of a Groovy convention plugin or applied script (under `build-logic/`
 * or `gradle/`) is [CHANGE_CONVENTION_PLUGIN], and a marked class declaration of a source file that is commented out
 * (the file stays, the class is gone) is [DELETE_CLASS].
 */
internal enum class MutantKind {
    NEGATE_CONDITION,
    RETURN_DEFAULT,
    REMOVE_CALL,
    CHANGE_CONSTANT,
    CHANGE_INHERITED,
    CHANGE_RESOURCE,
    CHANGE_BUILD_SCRIPT,
    CHANGE_BUILD_DEPENDENCY,
    CHANGE_DATA_FILE,
    CHANGE_CONVENTION_PLUGIN,
    DELETE_CLASS,
}
