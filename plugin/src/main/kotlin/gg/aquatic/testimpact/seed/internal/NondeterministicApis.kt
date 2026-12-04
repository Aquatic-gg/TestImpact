package gg.aquatic.testimpact.seed.internal

/**
 * Classifies a called method by owner, name and descriptor as a read of something outside the class files and their
 * inputs, in one of the groups [DURATION], [CLOCK], [RANDOM], [NETWORK] and [CONTAINER]. Owners are binary names
 * (`java.time.Instant`); only the call sites of project classes are looked at, so a library that reads the clock
 * internally stays invisible.
 *
 * What counts is what a result can depend on: measuring a duration does not decide an outcome (a test that asserts on
 * a timing is the exception, and the policy treats test classes strictly), a seeded random source repeats, and
 * building a `java.net.URI` touches no network.
 */
internal object NondeterministicApis {
    const val DURATION = 1
    const val CLOCK = 2
    const val RANDOM = 4
    const val NETWORK = 8
    const val CONTAINER = 16

    /** Every group bit. */
    const val GROUPS = DURATION or CLOCK or RANDOM or NETWORK or CONTAINER

    /** Not a group: a random source built from a seed, which repeats unless the seed comes from the clock. */
    const val SEEDED = 32

    private val names = listOf(DURATION to "duration", CLOCK to "clock", RANDOM to "random", NETWORK to "network", CONTAINER to "container")

    private const val SYSTEM = "java.lang.System"
    private val mathOwners = setOf("java.lang.Math", "java.lang.StrictMath")
    private const val JAVA_TIME = "java.time."
    private const val JAVA_CLOCK = "java.time.Clock"
    private val seedableOwners = setOf("java.util.Random", "java.util.SplittableRandom")
    private const val SECURE_RANDOM = "java.security.SecureRandom"
    private const val THREAD_LOCAL_RANDOM = "java.util.concurrent.ThreadLocalRandom"
    private const val KOTLIN_RANDOM = "kotlin.random.Random"
    private const val KOTLIN_RANDOM_FUNCTIONS = "kotlin.random.RandomKt"
    private const val KOTLIN_TIME_SOURCE = "kotlin.time.TimeSource"
    private const val COLLECTIONS = "java.util.Collections"
    private const val SHUFFLE_LIST = "(Ljava/util/List;)V"
    private const val KOTLIN_COLLECTIONS = "kotlin.collections."
    private val randomHelperOwners = setOf("kotlin.ranges.RangesKt", "kotlin.text.StringsKt", "kotlin.sequences.SequencesKt")
    private val randomHelpers = setOf("random", "randomOrNull", "shuffled", "shuffle")
    private const val RANDOM_GENERATOR = "java.util.random.RandomGenerator"
    private const val RANDOM_GENERATOR_FACTORY = "java.util.random.RandomGeneratorFactory"
    private const val UUID = "java.util.UUID"
    private const val NIO_CHANNELS = "java.nio.channels."
    private val channelSuffixes = listOf("SocketChannel", "DatagramChannel")
    private val networkPrefixes = listOf("java.net.", "javax.net.", "okhttp3.", "io.ktor.client.", "org.apache.http")
    private val containerPrefixes = listOf("org.testcontainers.", "com.github.dockerjava.")
    private val pureNetOwners = setOf(
        "java.net.URI", "java.net.URLEncoder", "java.net.URLDecoder", "java.net.IDN", "java.net.URISyntaxException",
        "java.net.MalformedURLException",
    )
    private const val URL = "java.net.URL"
    private val urlReaches = setOf("openConnection", "openStream", "getContent", "equals", "hashCode")
    private val kotlinClocks = listOf("kotlin.time.Clock", "kotlinx.datetime.Clock")
    private const val CALENDAR = "java.util.Calendar"

    private val clockConstructors = setOf("java.util.Date", "java.util.GregorianCalendar")
    private const val CONSTRUCTOR = "<init>"
    private const val NO_ARGUMENTS = "()V"
    private const val NO_ARGUMENTS_CALL = "()"

    /** The group bits of [bits] by name, in the order duration, clock, random, network, container. */
    fun names(bits: Int): List<String> = names.filter { bits and it.first != 0 }.map { it.second }

    /** The bit of a group name, or 0. */
    fun bitOf(group: String): Int = names.firstOrNull { it.second == group }?.first ?: 0

    /** The group of a read of a static field, 0 for an ordinary one: the shared unseeded `Random.Default`. */
    fun classifyField(owner: String, name: String): Int =
        if (owner == KOTLIN_RANDOM && name == "Default") RANDOM else 0

    private fun takesRandom(descriptor: String): Boolean =
        descriptor.contains("Lkotlin/random/Random;") || descriptor.contains("Ljava/util/Random;")

    /** The groups of one call as bits, plus [SEEDED] for a random source built from a seed; 0 for an ordinary call. */
    fun classify(owner: String, name: String, descriptor: String): Int = when {
        owner == SYSTEM -> when (name) {
            "currentTimeMillis" -> CLOCK
            "nanoTime" -> DURATION
            else -> 0
        }
        owner in mathOwners -> if (name == "random") RANDOM else 0
        owner == JAVA_CLOCK -> CLOCK
        owner.startsWith(JAVA_TIME) -> if (name == "now") CLOCK else 0
        owner in seedableOwners -> if (name == CONSTRUCTOR) (if (descriptor == NO_ARGUMENTS) RANDOM else SEEDED) else 0
        owner == SECURE_RANDOM -> RANDOM
        owner == THREAD_LOCAL_RANDOM -> if (name == "current") RANDOM else 0
        owner == KOTLIN_RANDOM_FUNCTIONS -> if (name == "Random") SEEDED else 0
        owner.startsWith(KOTLIN_RANDOM) -> if (owner.length == KOTLIN_RANDOM.length) 0 else RANDOM
        owner.startsWith(KOTLIN_TIME_SOURCE) -> DURATION
        owner == COLLECTIONS -> if (name == "shuffle" && descriptor == SHUFFLE_LIST) RANDOM else 0
        owner in randomHelperOwners || (owner.startsWith(KOTLIN_COLLECTIONS) && owner.endsWith("Kt")) -> if (name in randomHelpers && !takesRandom(descriptor)) RANDOM else 0
        owner == RANDOM_GENERATOR -> if (name == "getDefault" || name == "of") RANDOM else 0
        owner == RANDOM_GENERATOR_FACTORY -> if (name == "create") (if (descriptor.startsWith(NO_ARGUMENTS_CALL)) RANDOM else SEEDED) else 0
        owner == UUID -> if (name == "randomUUID") RANDOM else 0
        owner == CALENDAR -> if (name == "getInstance") CLOCK else 0
        owner in clockConstructors -> if (name == CONSTRUCTOR && descriptor == NO_ARGUMENTS) CLOCK else 0
        kotlinClocks.any(owner::startsWith) -> if (name == "now") CLOCK else 0
        owner.startsWith(NIO_CHANNELS) -> if (channelSuffixes.any(owner::endsWith)) NETWORK else 0
        containerPrefixes.any(owner::startsWith) -> CONTAINER
        owner in pureNetOwners -> 0
        owner == URL -> if (name in urlReaches) NETWORK else 0
        networkPrefixes.any(owner::startsWith) -> NETWORK
        else -> 0
    }
}
