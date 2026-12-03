package gg.aquatic.testimpact.seed.internal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NondeterministicApisTest {

    @Test
    fun `clock reads are nondeterministic`() {
        assertTrue(NondeterministicApis.matches("java.lang.System", "currentTimeMillis"))
        assertTrue(NondeterministicApis.matches("java.lang.System", "nanoTime"))
        assertTrue(NondeterministicApis.matches("java.time.Instant", "now"))
        assertTrue(NondeterministicApis.matches("java.time.LocalDateTime", "now"))
        assertTrue(NondeterministicApis.matches("java.time.Clock", "systemUTC"))
        assertTrue(NondeterministicApis.matches("kotlin.time.TimeSource\$Monotonic", "markNow"))
    }

    @Test
    fun `a date built from the clock is nondeterministic but one built from a value is not`() {
        assertTrue(NondeterministicApis.matches("java.util.Date", "<init>", "()V"))
        assertFalse(NondeterministicApis.matches("java.util.Date", "<init>", "(J)V"))
        assertFalse(NondeterministicApis.matches("java.util.Date", "getTime", "()J"))
        assertFalse(NondeterministicApis.matches("java.util.ArrayList", "<init>", "()V"))
        assertTrue(NondeterministicApis.matches("java.lang.System", "nanoTime", "()J"))
    }

    @Test
    fun `pure java time and system calls are not`() {
        assertFalse(NondeterministicApis.matches("java.lang.System", "lineSeparator"))
        assertFalse(NondeterministicApis.matches("java.time.Instant", "ofEpochSecond"))
        assertFalse(NondeterministicApis.matches("java.time.Duration", "ofSeconds"))
    }

    @Test
    fun `random sources are nondeterministic`() {
        assertTrue(NondeterministicApis.matches("java.util.Random", "nextInt"))
        assertTrue(NondeterministicApis.matches("java.util.concurrent.ThreadLocalRandom", "current"))
        assertTrue(NondeterministicApis.matches("java.security.SecureRandom", "nextBytes"))
        assertTrue(NondeterministicApis.matches("kotlin.random.Random\$Default", "nextInt"))
        assertTrue(NondeterministicApis.matches("java.lang.Math", "random"))
        assertTrue(NondeterministicApis.matches("java.util.UUID", "randomUUID"))
        assertFalse(NondeterministicApis.matches("java.lang.Math", "max"))
        assertFalse(NondeterministicApis.matches("java.util.UUID", "fromString"))
    }

    @Test
    fun `kotlin clocks and calendars read the clock`() {
        assertTrue(NondeterministicApis.matches("kotlin.time.Clock\$System", "now"))
        assertTrue(NondeterministicApis.matches("kotlinx.datetime.Clock\$System", "now"))
        assertTrue(NondeterministicApis.matches("java.util.Calendar", "getInstance"))
        assertTrue(NondeterministicApis.matches("java.util.GregorianCalendar", "<init>", "()V"))
        assertFalse(NondeterministicApis.matches("java.util.GregorianCalendar", "<init>", "(III)V"))
        assertFalse(NondeterministicApis.matches("java.util.Calendar", "getTime"))
        assertFalse(NondeterministicApis.matches("kotlin.time.Clock", "hashCode"))
    }

    @Test
    fun `network and container owners are nondeterministic`() {
        assertTrue(NondeterministicApis.matches("java.net.Socket", "connect"))
        assertTrue(NondeterministicApis.matches("java.net.http.HttpClient", "send"))
        assertTrue(NondeterministicApis.matches("javax.net.ssl.SSLContext", "getDefault"))
        assertTrue(NondeterministicApis.matches("java.nio.channels.SocketChannel", "open"))
        assertTrue(NondeterministicApis.matches("java.nio.channels.ServerSocketChannel", "open"))
        assertTrue(NondeterministicApis.matches("okhttp3.OkHttpClient", "newCall"))
        assertTrue(NondeterministicApis.matches("io.ktor.client.HttpClient", "get"))
        assertTrue(NondeterministicApis.matches("org.apache.http.client.HttpClient", "execute"))
        assertTrue(NondeterministicApis.matches("org.testcontainers.containers.GenericContainer", "start"))
        assertTrue(NondeterministicApis.matches("com.github.dockerjava.core.DockerClientImpl", "createContainerCmd"))
        assertFalse(NondeterministicApis.matches("java.nio.channels.FileChannel", "open"))
        assertFalse(NondeterministicApis.matches("java.io.File", "exists"))
    }
}
