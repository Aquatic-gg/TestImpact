package gg.aquatic.testimpact.seed.internal

/**
 * Classifies a called method by owner and name as a read of something outside the class files and their inputs:
 * the clock, a random source, the network or a container runtime. A class that calls one never has a result worth
 * reusing. Owners are binary names (`java.time.Instant`); only the call sites of project classes are looked at, so
 * a library that reads the clock internally stays invisible.
 */
internal object NondeterministicApis {
    /** Bit set by [matches] in the call flags; distinct from the [SeedApis] flags. */
    const val FLAG = 4

    private const val SYSTEM = "java.lang.System"
    private val systemClock = setOf("currentTimeMillis", "nanoTime")
    private val mathOwners = setOf("java.lang.Math", "java.lang.StrictMath")
    private const val JAVA_TIME = "java.time."
    private const val JAVA_CLOCK = "java.time.Clock"
    private val randomOwners = setOf(
        "java.util.Random", "java.util.concurrent.ThreadLocalRandom", "java.security.SecureRandom",
        "java.util.SplittableRandom",
    )
    private const val KOTLIN_RANDOM = "kotlin.random.Random"
    private const val KOTLIN_TIME_SOURCE = "kotlin.time.TimeSource"
    private const val UUID = "java.util.UUID"
    private const val NIO_CHANNELS = "java.nio.channels."
    private val channelSuffixes = listOf("SocketChannel", "DatagramChannel")
    private val networkPrefixes = listOf(
        "java.net.", "javax.net.", "okhttp3.", "io.ktor.client.", "org.apache.http", "org.testcontainers.",
        "com.github.dockerjava.",
    )
    private val kotlinClocks = listOf("kotlin.time.Clock", "kotlinx.datetime.Clock")
    private const val CALENDAR = "java.util.Calendar"

    private val clockConstructors = setOf("java.util.Date", "java.util.GregorianCalendar")
    private const val CONSTRUCTOR = "<init>"
    private const val NO_ARGUMENTS = "()V"

    /** `new Date()` and `new GregorianCalendar()` read the clock; the constructors that take a value do not. */
    fun matches(owner: String, name: String, descriptor: String): Boolean =
        (owner in clockConstructors && name == CONSTRUCTOR && descriptor == NO_ARGUMENTS) || matches(owner, name)

    fun matches(owner: String, name: String): Boolean = when {
        owner == SYSTEM -> name in systemClock
        owner in mathOwners -> name == "random"
        owner == JAVA_CLOCK -> true
        owner.startsWith(JAVA_TIME) -> name == "now"
        owner in randomOwners -> true
        owner.startsWith(KOTLIN_RANDOM) -> true
        owner.startsWith(KOTLIN_TIME_SOURCE) -> true
        owner == UUID -> name == "randomUUID"
        owner == CALENDAR -> name == "getInstance"
        kotlinClocks.any(owner::startsWith) -> name == "now"
        owner.startsWith(NIO_CHANNELS) -> channelSuffixes.any(owner::endsWith)
        else -> networkPrefixes.any(owner::startsWith)
    }
}
