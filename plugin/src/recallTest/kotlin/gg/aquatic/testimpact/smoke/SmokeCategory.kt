package gg.aquatic.testimpact.smoke

/** What a smoke mutant exercises; a mutant may belong to several. */
internal enum class SmokeCategory(val id: String, val required: Boolean = true) {
    INHERITANCE("inheritance"),
    CONSTANT_INLINE("constant-inline"),
    LAMBDA("lambda"),
    INNER_NESTED("inner-nested"),
    FILE_FACADE("file-facade"),
    DEFAULT_METHOD("default-method"),
    ANNOTATION("annotation"),
    INCLUDED_BUILD("included-build"),
    MULTI_MODULE("multi-module"),
    RESOURCE("resource"),
    BUILD_SCRIPT("build-script"),
    HARNESS("harness"),
    TEST_ONLY("test-only", required = false),
    DEAD_CLASS("dead-class", required = false),
    DOCS("docs", required = false),
    DYNAMIC("dynamic-loading", required = false),
    NESTED_JAR("nested-jar"),
    DYNAMIC_SCOPE("dynamic-scope"),
}
