package gg.aquatic.testimpact.seed

/**
 * What the seed analysis keeps of one resource file.
 *
 * - [path]: path relative to its root with forward slashes, no leading slash.
 * - [tokens]: sorted, distinct dotted identifier tokens found in the bytes (in the text of a UTF-16 file); empty
 *   unless [descriptor]. They are kept for the class edges even when the file is [opaque].
 * - [descriptor]: the file was content-scanned because it is under `META-INF/` or has a text extension.
 * - [onClassRoot]: the file was found in a class root (the build output or a jar) and not only in a source folder; a
 *   source file that processing renames, moves or excludes is not on the classpath under its source path.
 * - [paths]: sorted, distinct path-like strings found in the bytes that are not plain [tokens] (a slash path, a
 *   pattern, a hyphenated file name); for a text file that is no [descriptor] also its dotted names (`common.xsd`),
 *   empty for a binary file. They are never a dependency edge, only a way to tell that this file may name another
 *   resource.
 * - [opaque]: a text file whose content was not kept for naming, because it is larger than the cap (no
 *   [descriptor]), does not fit what the texts of its root may cost, or cannot be read as text (a NUL outside of
 *   UTF-16 text); it may name any resource and its [paths] are empty.
 */
internal data class ResourceFacts(
    val path: String,
    val tokens: List<String>,
    val descriptor: Boolean,
    val onClassRoot: Boolean = true,
    val paths: List<String> = emptyList(),
    val opaque: Boolean = false,
)
