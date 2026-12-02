package gg.aquatic.testimpact.recall

import java.nio.charset.StandardCharsets

/**
 * The change a scenario leaves in the tree before a mutant: one comment line appended to a Java or Kotlin file. It shifts no
 * line and changes no bytecode, so the one oracle run of a mutant holds for every scenario, and it still makes the file differ
 * from a snapshot taken with another [tag].
 */
internal object PriorEdit {
    private val CODE_EXTENSIONS = setOf("kt", "java")

    fun supports(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in CODE_EXTENSIONS

    /** [original] with a trailing comment line naming [tag], in the line ending the file already uses. */
    fun apply(original: ByteArray, tag: String): ByteArray {
        val text = String(original, StandardCharsets.ISO_8859_1)
        val ending = if ("\r\n" in text) "\r\n" else "\n"
        val separator = if (text.isEmpty() || text.endsWith("\n") || text.endsWith("\r")) "" else ending
        return (text + separator + "// recall-prior " + tag + ending).toByteArray(StandardCharsets.ISO_8859_1)
    }
}
