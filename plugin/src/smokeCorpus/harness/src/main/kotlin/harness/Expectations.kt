package harness

/** Harness code in the main source set, as Waves keeps its smoke harness: on the smoke classpath as a class directory, loaded by the test, never by the plugin. */
object Expectations {
    fun module(): String = "extra:[mod]"
}
