package gg.aquatic.testimpact.results

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * One store file: the evidence for one result key (a green entry) or one class (a red mark).
 *
 * - [repoId]: the repository the entry belongs to; a file with another id is foreign.
 * - [runs]: how many distinct builds recorded it, 1 to [MAX_RUNS].
 * - [runId]: the build that recorded it last, so one build never counts twice.
 * - [at]: when it was last recorded.
 * - [task]: the task path that recorded it.
 *
 * The file is text: the header `testimpact-result 1 <repoId>`, then `runs=`, `run=`, `at=` and `task=` lines. It is
 * read from disk that other processes and users can write, so [parse] accepts nothing outside this shape and size.
 */
internal data class ResultEntry(
    val repoId: String,
    val runs: Int,
    val runId: String,
    val at: Instant,
    val task: String,
) {
    init {
        require(REPOSITORY.matches(repoId)) { "repository id is not 64 hex characters" }
        require(runs in 1..MAX_RUNS) { "run count $runs is outside 1..$MAX_RUNS" }
        require(RUN_ID.matches(runId)) { "run id has an unexpected shape" }
        require(TASK.matches(task)) { "task path has an unexpected shape" }
    }

    fun encode(): ByteArray =
        "$HEADER $repoId\nruns=$runs\nrun=$runId\nat=$at\ntask=$task\n".toByteArray(Charsets.UTF_8)

    companion object {
        const val MAX_BYTES = 4096
        const val MAX_RUNS = 1_000_000
        private const val HEADER = "testimpact-result 1"
        private val REPOSITORY = Regex("[0-9a-f]{64}")
        private val RUN_ID = Regex("[A-Za-z0-9-]{1,64}")
        private val TASK = Regex("[^\\u0000-\\u001f\\u007f]{1,256}")

        /** @throws IllegalArgumentException naming what is wrong; the message never holds file content beyond a short field. */
        fun parse(bytes: ByteArray, expectedRepoId: String): ResultEntry {
            require(bytes.size <= MAX_BYTES) { "larger than $MAX_BYTES bytes" }
            val text = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: CharacterCodingException) {
                throw IllegalArgumentException("not valid UTF-8")
            }
            val lines = text.split('\n')
            require(lines.size == FIELDS.size + 2 && lines.last().isEmpty()) { "unexpected number of lines" }
            val header = lines[0].split(' ')
            require(header.size == 3 && "${header[0]} ${header[1]}" == HEADER) { "not a result entry" }
            require(header[2] == expectedRepoId) { "belongs to another repository" }
            val values = FIELDS.mapIndexed { index, field ->
                val line = lines[index + 1]
                require(line.startsWith("$field=")) { "missing $field" }
                line.substring(field.length + 1)
            }
            val runs = values[0].toIntOrNull()
            require(runs != null && values[0] == runs.toString()) { "run count is not a number" }
            val at = try {
                Instant.parse(values[2])
            } catch (e: DateTimeParseException) {
                throw IllegalArgumentException("time is not an instant")
            }
            return ResultEntry(expectedRepoId, runs, values[1], at, values[3])
        }

        private val FIELDS = listOf("runs", "run", "at", "task")
    }
}
