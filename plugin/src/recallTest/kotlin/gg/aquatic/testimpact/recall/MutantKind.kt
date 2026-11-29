package gg.aquatic.testimpact.recall

/** What a mutant changes; the kinds are disjoint, a line inside an overriding function is only ever [CHANGE_INHERITED]. */
internal enum class MutantKind {
    NEGATE_CONDITION,
    RETURN_DEFAULT,
    REMOVE_CALL,
    CHANGE_CONSTANT,
    CHANGE_INHERITED,
    CHANGE_RESOURCE,
}
