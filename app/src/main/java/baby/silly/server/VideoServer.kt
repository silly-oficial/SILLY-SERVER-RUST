package baby.silly.server

import fi.iki.elonen.NanoHTTPD
import java.io.Closeable
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class ByteWindow(val start: Long, val end: Long) {
    val length: Long get() = end - start + 1
}

internal fun parseRange(value: String, size: Long): ByteWindow? {
    val match = Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE).matchEntire(value.trim()) ?: return null
    val (first, last) = match.destructured
    if (size <= 0) return null
    if (first.isEmpty()) {
        val suffix = last.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return ByteWindow((size - suffix).coerceAtLeast(0), size - 1)
    }
    val start = first.toLongOrNull()?.takeIf { it < size } ?: return null
    val end = if (last.isEmpty()) size - 1 else (last.toLongOrNull() ?: return null).coerceAtMost(size - 1)
    return if (end >= start) ByteWindow(start, end) else null
}

internal interface VideoSource : Closeable {
    val size: Long
    val body: InputStream
    fun seek(offset: Long)
}

internal const val maxConnectionLimit = 32

internal data class ConnectionStatus(val active: Int = 0, val limit: Int = 8)

internal class StreamConnections(limit: Int = 8) {
    private val mutableStatus = MutableStateFlow(ConnectionStatus(limit = limit.coerceIn(1, maxConnectionLimit)))
    val status = mutableStatus.asStateFlow()

    @Synchronized fun setLimit(limit: Int) {
        mutableStatus.value = status.value.copy(limit = limit.coerceIn(1, maxConnectionLimit))
    }

    @Synchronized fun tryAcquire(): Boolean {
        val current = status.value
        if (current.active >= current.limit) return false
        mutableStatus.value = current.copy(active = current.active + 1)
        return true
    }

    @Synchronized fun release() {
        val current = status.value
        mutableStatus.value = current.copy(active = current.active - 1)
    }
}

internal const val viewerWindowSeconds = 90

internal class RecentViewers(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Client(val ip: String, val agent: String)
    private val seen = LinkedHashMap<Client, Long>(16, .75f, true)

    fun observe(ip: String, agent: String): () -> Unit {
        val client = Client(ip.take(64), agent.take(256))
        var last: Long? = null
        return {
            val now = clock()
            if (last?.let { now - it >= 1_000 } != false) {
                last = now
                record(client, now)
            }
        }
    }

    @Synchronized private fun record(client: Client, time: Long) {
        seen[client] = time
        if (seen.size > 1024) {
            val oldest = seen.keys.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    @Synchronized fun count(): Int {
        val cutoff = clock() - viewerWindowSeconds * 1_000L
        seen.values.removeAll { it <= cutoff }
        return seen.size
    }
}

internal class VideoServer(
    port: Int,
    private val probe: String,
    private val streams: StreamConnections = StreamConnections(),
    internal val viewers: RecentViewers = RecentViewers(),
    private val resolve: (String) -> VideoSource?,
) : NanoHTTPD("127.0.0.1", port) {
    private val paths = Regex("/stream/([1-9][0-9]{0,18}|$legacyVideoIdPattern)[.]mp4")
    private val runner = LimitedRunner(maxConnectionLimit + 2)

    init { setAsyncRunner(runner) }

    override fun useGzipWhenAccepted(response: Response): Boolean = false

    override fun stop() {
        super.stop()
        runner.shutdown()
    }

    override fun serve(session: IHTTPSession): Response {
        fun decorate(response: Response) = response.apply {
            addHeader("Access-Control-Allow-Origin", "*")
            addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
            addHeader("Access-Control-Allow-Headers", "Range, Content-Type")
            addHeader("Access-Control-Expose-Headers", "Accept-Ranges, Content-Range, Content-Length")
            addHeader("Cache-Control", "private, no-store, no-transform")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Referrer-Policy", "no-referrer")
            closeConnection(true)
        }

        fun reply(status: Response.Status) = decorate(newFixedLengthResponse(status, MIME_PLAINTEXT, ""))

        val method = session.method
        if (method == Method.GET && session.uri == "/probe/$probe") {
            return decorate(newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, probe))
        }
        val id = paths.matchEntire(session.uri)?.groupValues?.get(1) ?: return reply(Response.Status.NOT_FOUND)
        if (method == Method.OPTIONS) return reply(Response.Status.NO_CONTENT)
        if (method != Method.GET && method != Method.HEAD) return reply(Response.Status.METHOD_NOT_ALLOWED).apply {
            addHeader("Allow", "GET, HEAD, OPTIONS")
        }
        val usesCapacity = method == Method.GET
        if (usesCapacity && !streams.tryAcquire()) return reply(Response.Status.SERVICE_UNAVAILABLE).apply { addHeader("Retry-After", "2") }

        var source: VideoSource? = null
        var transferred = false
        try {
            val media = resolve(id) ?: return reply(Response.Status.NOT_FOUND)
            source = media
            val size = media.size
            if (size <= 0) return reply(Response.Status.NOT_FOUND)
            val header = session.headers["range"]
            val partial = header?.let { parseRange(it, size) }
            if (header != null && partial == null) return reply(Response.Status.RANGE_NOT_SATISFIABLE).apply {
                addHeader("Content-Range", "bytes */$size")
                addHeader("Accept-Ranges", "bytes")
            }

            val window = partial ?: ByteWindow(0, size - 1)
            val status = if (partial == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
            val stream = if (method == Method.HEAD) ByteArray(0).inputStream() else {
                media.seek(window.start)
                val ip = session.headers["cf-connecting-ip"]?.takeIf { it.isNotBlank() }
                    ?: session.remoteIpAddress.orEmpty()
                LimitedVideoInput(media, window.length, viewers.observe(ip, session.headers["user-agent"].orEmpty()),
                    streams::release)
            }
            val response = decorate(newFixedLengthResponse(status, "video/mp4", stream, window.length)).apply {
                addHeader("Accept-Ranges", "bytes")
                if (partial != null) addHeader("Content-Range", "bytes ${window.start}-${window.end}/$size")
            }
            transferred = method == Method.GET
            return response
        } catch (_: Exception) {
            return reply(Response.Status.NOT_FOUND)
        } finally {
            if (!transferred) {
                try { runCatching { source?.close() } } finally { if (usesCapacity) streams.release() }
            }
        }
    }
}

private class LimitedVideoInput(
    private val source: VideoSource,
    private var remaining: Long,
    private val onBytes: () -> Unit,
    private val release: () -> Unit,
) : InputStream() {
    private var closed = false

    override fun read(): Int {
        if (remaining <= 0) return -1
        val value = source.body.read()
        if (value >= 0) {
            remaining--
            onBytes()
        }
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return -1
        val count = source.body.read(buffer, offset, minOf(remaining, length.toLong()).toInt())
        if (count > 0) {
            remaining -= count
            onBytes()
        }
        return count
    }

    override fun close() {
        if (closed) return
        closed = true
        try { source.close() } finally { release() }
    }
}

private class LimitedRunner(limit: Int) : NanoHTTPD.AsyncRunner {
    private val handlers = ConcurrentHashMap.newKeySet<NanoHTTPD.ClientHandler>()
    private val executor = ThreadPoolExecutor(limit, limit, 10, TimeUnit.SECONDS, ArrayBlockingQueue(16)) { task ->
        Thread(task, "silly-http").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    override fun exec(handler: NanoHTTPD.ClientHandler) {
        handlers.add(handler)
        try {
            executor.execute(handler)
        } catch (_: RejectedExecutionException) {
            handlers.remove(handler)
            handler.close()
        }
    }

    override fun closed(handler: NanoHTTPD.ClientHandler) { handlers.remove(handler) }
    override fun closeAll() { handlers.forEach { it.close() } }
    fun shutdown() { executor.shutdownNow() }
}
