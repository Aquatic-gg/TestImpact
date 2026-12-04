package gg.aquatic.testimpact.seed.internal

import kotlin.test.Test
import kotlin.test.assertEquals

class NondeterministicApisTest {

    private fun group(owner: String, name: String, descriptor: String = "()V") =
        NondeterministicApis.classify(owner, name, descriptor)

    @Test
    fun `clock reads are the clock group`() {
        assertEquals(NondeterministicApis.CLOCK, group("java.lang.System", "currentTimeMillis", "()J"))
        assertEquals(NondeterministicApis.CLOCK, group("java.time.Instant", "now"))
        assertEquals(NondeterministicApis.CLOCK, group("java.time.LocalDateTime", "now"))
        assertEquals(NondeterministicApis.CLOCK, group("java.time.Clock", "systemUTC"))
        assertEquals(NondeterministicApis.CLOCK, group("java.util.Date", "<init>", "()V"))
        assertEquals(NondeterministicApis.CLOCK, group("java.util.Calendar", "getInstance"))
        assertEquals(NondeterministicApis.CLOCK, group("java.util.GregorianCalendar", "<init>", "()V"))
        assertEquals(NondeterministicApis.CLOCK, group("kotlin.time.Clock\$System", "now"))
        assertEquals(NondeterministicApis.CLOCK, group("kotlinx.datetime.Clock\$System", "now"))
    }

    @Test
    fun `a duration measurement is the duration group, not the clock`() {
        assertEquals(NondeterministicApis.DURATION, group("java.lang.System", "nanoTime", "()J"))
        assertEquals(NondeterministicApis.DURATION, group("kotlin.time.TimeSource\$Monotonic", "markNow"))
    }

    @Test
    fun `calls that read nothing outside their inputs are not classified`() {
        assertEquals(0, group("java.util.Date", "<init>", "(J)V"))
        assertEquals(0, group("java.util.Date", "getTime", "()J"))
        assertEquals(0, group("java.util.ArrayList", "<init>"))
        assertEquals(0, group("java.lang.System", "lineSeparator"))
        assertEquals(0, group("java.time.Instant", "ofEpochSecond"))
        assertEquals(0, group("java.time.Duration", "ofSeconds"))
        assertEquals(0, group("java.util.GregorianCalendar", "<init>", "(III)V"))
        assertEquals(0, group("java.util.Calendar", "getTime"))
        assertEquals(0, group("kotlin.time.Clock", "hashCode"))
        assertEquals(0, group("java.lang.Math", "max"))
        assertEquals(0, group("java.util.UUID", "fromString"))
    }

    @Test
    fun `unseeded random sources are the random group`() {
        assertEquals(NondeterministicApis.RANDOM, group("java.util.Random", "<init>", "()V"))
        assertEquals(NondeterministicApis.RANDOM, group("java.util.SplittableRandom", "<init>", "()V"))
        assertEquals(NondeterministicApis.RANDOM, group("java.util.concurrent.ThreadLocalRandom", "current"))
        assertEquals(NondeterministicApis.RANDOM, group("java.security.SecureRandom", "nextBytes"))
        assertEquals(NondeterministicApis.RANDOM, group("kotlin.random.Random\$Default", "nextInt"))
        assertEquals(NondeterministicApis.RANDOM, group("java.lang.Math", "random"))
        assertEquals(NondeterministicApis.RANDOM, group("java.util.UUID", "randomUUID"))
    }

    @Test
    fun `a java util random generator fetched without a seed is the random group`() {
        val generator = "Ljava/util/random/RandomGenerator;"
        assertEquals(NondeterministicApis.RANDOM, group("java.util.random.RandomGenerator", "getDefault", "()$generator"))
        assertEquals(NondeterministicApis.RANDOM, group("java.util.random.RandomGenerator", "of", "(Ljava/lang/String;)$generator"))
        assertEquals(NondeterministicApis.RANDOM, group("java.util.random.RandomGeneratorFactory", "create", "()$generator"))
        assertEquals(NondeterministicApis.SEEDED, group("java.util.random.RandomGeneratorFactory", "create", "(J)$generator"))
        assertEquals(NondeterministicApis.SEEDED, group("java.util.random.RandomGeneratorFactory", "create", "([B)$generator"))
        assertEquals(0, group("java.util.random.RandomGenerator", "nextInt", "()I"))
    }

    @Test
    fun `a seeded random source is marked seeded and not flagged`() {
        assertEquals(NondeterministicApis.SEEDED, group("java.util.Random", "<init>", "(J)V"))
        assertEquals(NondeterministicApis.SEEDED, group("java.util.SplittableRandom", "<init>", "(J)V"))
        assertEquals(NondeterministicApis.SEEDED, group("kotlin.random.RandomKt", "Random", "(I)Lkotlin/random/Random;"))
        assertEquals(NondeterministicApis.SEEDED, group("kotlin.random.RandomKt", "Random", "(J)Lkotlin/random/Random;"))
        assertEquals(0, group("java.util.Random", "nextInt", "()I"))
        assertEquals(0, group("kotlin.random.Random", "nextInt", "()I"))
        assertEquals(0, group("kotlin.random.RandomKt", "nextLong", "()J"))
    }

    @Test
    fun `random helpers without a Random argument are the random group`() {
        assertEquals(NondeterministicApis.RANDOM, group("java.util.Collections", "shuffle", "(Ljava/util/List;)V"))
        assertEquals(0, group("java.util.Collections", "shuffle", "(Ljava/util/List;Ljava/util/Random;)V"))
        assertEquals(NondeterministicApis.RANDOM, group("kotlin.collections.CollectionsKt", "random", "(Ljava/util/Collection;)Ljava/lang/Object;"))
        assertEquals(0, group("kotlin.collections.CollectionsKt", "random", "(Ljava/util/Collection;Lkotlin/random/Random;)Ljava/lang/Object;"))
        assertEquals(NondeterministicApis.RANDOM, group("kotlin.collections.CollectionsKt", "shuffled", "(Ljava/lang/Iterable;)Ljava/util/List;"))
        assertEquals(0, group("kotlin.collections.CollectionsKt", "shuffled", "(Ljava/lang/Iterable;Ljava/util/Random;)Ljava/util/List;"))
        assertEquals(NondeterministicApis.RANDOM, group("kotlin.ranges.RangesKt", "random", "(Lkotlin/ranges/IntRange;)I"))
        assertEquals(NondeterministicApis.RANDOM, group("kotlin.text.StringsKt", "random", "(Ljava/lang/CharSequence;)C"))
        assertEquals(0, group("kotlin.collections.CollectionsKt", "first", "(Ljava/util/List;)Ljava/lang/Object;"))
    }

    @Test
    fun `a read of Random Default is the random group and no other field is`() {
        assertEquals(NondeterministicApis.RANDOM, NondeterministicApis.classifyField("kotlin.random.Random", "Default"))
        assertEquals(0, NondeterministicApis.classifyField("kotlin.random.Random", "Companion"))
        assertEquals(0, NondeterministicApis.classifyField("java.lang.System", "out"))
    }

    @Test
    fun `sockets and http clients are the network group`() {
        assertEquals(NondeterministicApis.NETWORK, group("java.net.Socket", "connect"))
        assertEquals(NondeterministicApis.NETWORK, group("java.net.http.HttpClient", "send"))
        assertEquals(NondeterministicApis.NETWORK, group("javax.net.ssl.SSLContext", "getDefault"))
        assertEquals(NondeterministicApis.NETWORK, group("java.nio.channels.SocketChannel", "open"))
        assertEquals(NondeterministicApis.NETWORK, group("java.nio.channels.ServerSocketChannel", "open"))
        assertEquals(NondeterministicApis.NETWORK, group("okhttp3.OkHttpClient", "newCall"))
        assertEquals(NondeterministicApis.NETWORK, group("io.ktor.client.HttpClient", "get"))
        assertEquals(NondeterministicApis.NETWORK, group("org.apache.http.client.HttpClient", "execute"))
        assertEquals(NondeterministicApis.NETWORK, group("java.net.URL", "openStream"))
        assertEquals(NondeterministicApis.NETWORK, group("java.net.URL", "openConnection"))
        assertEquals(0, group("java.nio.channels.FileChannel", "open"))
        assertEquals(0, group("java.io.File", "exists"))
    }

    @Test
    fun `pure java net types read no network`() {
        assertEquals(0, group("java.net.URI", "<init>", "(Ljava/lang/String;)V"))
        assertEquals(0, group("java.net.URI", "create"))
        assertEquals(0, group("java.net.URLEncoder", "encode"))
        assertEquals(0, group("java.net.URLDecoder", "decode"))
        assertEquals(0, group("java.net.IDN", "toASCII"))
        assertEquals(0, group("java.net.URISyntaxException", "getReason"))
        assertEquals(0, group("java.net.MalformedURLException", "<init>"))
        assertEquals(0, group("java.net.URL", "getHost"))
    }

    @Test
    fun `container runtimes are the container group`() {
        assertEquals(NondeterministicApis.CONTAINER, group("org.testcontainers.containers.GenericContainer", "start"))
        assertEquals(NondeterministicApis.CONTAINER, group("com.github.dockerjava.core.DockerClientImpl", "createContainerCmd"))
    }

    @Test
    fun `group names and bits map both ways`() {
        val all = NondeterministicApis.DURATION or NondeterministicApis.CLOCK or NondeterministicApis.RANDOM or
            NondeterministicApis.NETWORK or NondeterministicApis.CONTAINER
        assertEquals(listOf("duration", "clock", "random", "network", "container"), NondeterministicApis.names(all))
        assertEquals(listOf("clock"), NondeterministicApis.names(NondeterministicApis.CLOCK))
        assertEquals(NondeterministicApis.RANDOM, NondeterministicApis.bitOf("random"))
        assertEquals(0, NondeterministicApis.bitOf("other"))
    }
}
