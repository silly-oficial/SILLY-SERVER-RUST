package baby.silly.server

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class VideoServerTest {
    private val id = "1"
    private val legacyId = "2347aa4b-645f-4c6f-bfac-a06e27a020ff"
    private val probe = "d1124aa2-645f-4c6f-bfac-a06e27a020ff"

    @Test fun parsesLargeAndInvalidRanges() {
        val size = 5_000_000_000L
        assertEquals(ByteWindow(4_999_999_998, 4_999_999_999), parseRange("bytes=-2", size))
        assertEquals(ByteWindow(4_500_000_000, 4_999_999_999), parseRange("bytes=4500000000-", size))
        assertEquals(ByteWindow(0, size - 1), parseRange("bytes=-9000000000", size))
        for (value in listOf("bytes=-0", "bytes=3-2", "bytes=5000000000-", "bytes=0-1,3-4", "bytes=-", "bits=0-4"))
            assertNull(value, parseRange(value, size))
    }

    @Test fun streamsFullAndPartialVideoAndHandlesHeadAndCors() = withServer { base, _, _ ->
        val url = "$base/stream/$id.mp4"
        request(url, "GET") {
            assertEquals(200, responseCode)
            assertEquals("video/mp4", contentType)
            assertEquals(10, contentLength)
            assertEquals("bytes", getHeaderField("Accept-Ranges"))
            assertEquals("0123456789", inputStream.bufferedReader().use { it.readText() })
        }
        request(url, "GET", "bytes=2-4") {
            assertEquals(206, responseCode)
            assertEquals(3, contentLength)
            assertEquals("bytes 2-4/10", getHeaderField("Content-Range"))
            assertEquals("234", inputStream.bufferedReader().use { it.readText() })
        }
        request(url, "HEAD", "bytes=-3") {
            assertEquals(206, responseCode)
            assertEquals(3, contentLength)
            assertEquals("bytes 7-9/10", getHeaderField("Content-Range"))
            assertEquals(-1, inputStream.use { it.read() })
        }
        request(url, "OPTIONS") { assertEquals(204, responseCode) }
        request(url, "GET", "bytes=10-") {
            assertEquals(416, responseCode)
            assertEquals("bytes */10", getHeaderField("Content-Range"))
        }
        request(url, "POST") { assertEquals(405, responseCode) }
        request("$base/stream/$legacyId.mp4", "HEAD") { assertEquals(200, responseCode) }
        request("$base/stream/01.mp4", "GET") { assertEquals(404, responseCode) }
        request("$base/stream/not-an-item.mp4", "GET") { assertEquals(404, responseCode) }
        request("$base/probe/$probe", "GET") { assertEquals(probe, inputStream.bufferedReader().use { it.readText() }) }
    }

    @Test fun streamsPastFourGiBAndClosesCancelledSource() = withServer(size = 5_000_000_000L) { base, file, live ->
        RandomAccessFile(file, "rw").use { it.seek(file.length() - 3); it.writeBytes("end") }
        val url = "$base/stream/$id.mp4"
        request(url, "HEAD") { assertEquals(file.length(), contentLengthLong) }
        request(url, "GET", "bytes=4999999997-") {
            assertEquals(206, responseCode)
            assertEquals("end", inputStream.bufferedReader().use { it.readText() })
        }
        request(url, "GET") {
            assertEquals(200, responseCode)
            assertEquals(0, inputStream.read())
        }
        val deadline = System.nanoTime() + 3_000_000_000
        while (live.get() > 0 && System.nanoTime() < deadline) Thread.sleep(15)
        assertEquals(0, live.get())
    }

    @Test fun servesConcurrentRanges() = withServer { base, _, _ ->
        val workers = Executors.newFixedThreadPool(4)
        try {
            val results = workers.invokeAll((1..80).map {
                Callable {
                    request("$base/stream/$id.mp4", "GET", "bytes=1-7") {
                        assertEquals(206, responseCode)
                        assertEquals("1234567", inputStream.bufferedReader().use { it.readText() })
                    }
                }
            })
            results.forEach { it.get() }
        } finally { workers.shutdownNow() }
    }

    @Test fun rejectsExcessStreamsAndAppliesLimitChangesImmediately() {
        val connections = StreamConnections(1)
        withServer(size = 5_000_000_000L, connections = connections) { base, _, _ ->
            val url = "$base/stream/$id.mp4"
            request(url, "GET") {
                assertEquals(200, responseCode)
                assertEquals(0, inputStream.read())
                assertEquals(1, connections.status.value.active)
                request(url, "GET", "bytes=0-0") { assertEquals(503, responseCode) }
                request(url, "HEAD") { assertEquals(200, responseCode) }
                connections.setLimit(2)
                request(url, "GET", "bytes=0-0") {
                    assertEquals(206, responseCode)
                    inputStream.use { assertEquals(0, it.read()) }
                }
            }
            val deadline = System.nanoTime() + 3_000_000_000
            while (connections.status.value.active > 0 && System.nanoTime() < deadline) Thread.sleep(15)
            assertEquals(ConnectionStatus(active = 0, limit = 2), connections.status.value)
        }
    }

    @Test fun countsRecentViewersBetweenRangeRequestsAndExpiresThem() {
        var now = 0L
        val viewers = RecentViewers { now }
        val connections = StreamConnections()
        withServer(connections = connections, viewers = viewers) { base, _, _ ->
            val url = "$base/stream/$id.mp4"
            request(url, "HEAD") { assertEquals(200, responseCode) }
            assertEquals(0, viewers.count())
            repeat(2) {
                request(url, "GET", "bytes=0-0", ip = "192.0.2.5") {
                    assertEquals(206, responseCode)
                    inputStream.use { assertEquals('0'.code, it.read()) }
                }
            }
            assertEquals(1, viewers.count())
            now = 30_000
            request(url, "GET", "bytes=0-0", ip = "192.0.2.6") {
                inputStream.use { assertEquals('0'.code, it.read()) }
            }
            assertEquals(2, viewers.count())
            now = 90_000
            assertEquals(1, viewers.count())
            now = 120_000
            assertEquals(0, viewers.count())
        }
    }

    @Test fun acceptsOnlyQuickTunnelHostnamesFromLogs() {
        assertEquals("https://some-random-site.trycloudflare.com",
            quickUrl.find("INF | https://some-random-site.trycloudflare.com |")?.value)
        assertNull(quickUrl.find("https://real.trycloudflare.com.attacker.example"))
        assertNull(quickUrl.find("http://real.trycloudflare.com"))
    }

    private fun withServer(size: Long? = null, connections: StreamConnections = StreamConnections(), viewers: RecentViewers = RecentViewers(), run: (String, File, AtomicInteger) -> Unit) {
        val file = File.createTempFile("silly-video-test", ".mp4")
        if (size == null) file.writeText("0123456789") else RandomAccessFile(file, "rw").use { it.setLength(size) }
        val live = AtomicInteger()
        val server = VideoServer(0, probe, connections, viewers) { requested ->
            if (requested != id && requested != legacyId) return@VideoServer null
            val handle = RandomAccessFile(file, "r")
            live.incrementAndGet()
            object : VideoSource {
                override val size = handle.length()
                override val body = object : InputStream() {
                    override fun read() = handle.read()
                    override fun read(buffer: ByteArray, offset: Int, length: Int) = handle.read(buffer, offset, length)
                }
                override fun seek(offset: Long) = handle.seek(offset)
                override fun close() {
                    try { handle.close() } finally { live.decrementAndGet() }
                }
            }
        }
        try {
            server.start(3000, true)
            run("http://127.0.0.1:${server.listeningPort}", file, live)
        } finally {
            server.stop()
            file.delete()
        }
    }

    private fun request(url: String, method: String, range: String? = null, ip: String? = null, run: HttpURLConnection.() -> Unit) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            connection.setRequestProperty("Connection", "close")
            range?.let { connection.setRequestProperty("Range", it) }
            ip?.let { connection.setRequestProperty("CF-Connecting-IP", it) }
            connection.run()
            assertEquals("*", connection.getHeaderField("Access-Control-Allow-Origin"))
            assertEquals("GET, HEAD, OPTIONS", connection.getHeaderField("Access-Control-Allow-Methods"))
            assertEquals("Range, Content-Type", connection.getHeaderField("Access-Control-Allow-Headers"))
        } finally { connection.disconnect() }
    }
}
