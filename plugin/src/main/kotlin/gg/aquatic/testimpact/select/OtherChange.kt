package gg.aquatic.testimpact.select

/**
 * A changed file outside every known source and resource root that is no source file.
 *
 * @property origin repo-relative path of the changed file, used to name the cause of a selection.
 * @property paths repo-relative paths of the file before and after the change, with forward slashes, sorted.
 */
internal data class OtherChange(val origin: String, val paths: List<String>)
