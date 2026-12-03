package baby.silly.server

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

internal val quickUrl = Regex("https://[a-z0-9]+(?:-[a-z0-9]+)*[.]trycloudflare[.]com(?=[^a-zA-Z0-9.-]|$)")

internal class TunnelExited : IllegalStateException("O processo do túnel foi encerrado.")

internal class QuickTunnel(private val binary: File, private val directory: File) {
    private val process = AtomicReference<Process?>()

    suspend fun run(
        port: Int, probe: String, onConnecting: () -> Unit, onOnline: (String) -> Unit,
    ): Nothing = supervisorScope {
        check(binary.isFile && binary.canExecute()) { "O executável do túnel está indisponível neste aparelho." }
        val child = ProcessBuilder(binary.absolutePath, "tunnel", "--no-autoupdate", "--protocol", "http2",
            "--url", "http://127.0.0.1:$port")
            .directory(directory)
            .redirectErrorStream(true)
            .apply {
                // Android 14+ may supply system roots through the Conscrypt APEX.
                val certs = listOf("/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts")
                    .filter { File(it).isDirectory }
                if (certs.isNotEmpty()) environment()["SSL_CERT_DIR"] = certs.joinToString(":")
            }
            .start()
        process.set(child)
        val candidate = AtomicReference<String?>()
        val output = launch(Dispatchers.IO) {
            child.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    quickUrl.find(line)?.value
                        ?.takeUnless { it == "https://api.trycloudflare.com" }
                        ?.let(candidate::set)
                }
            }
        }
        val exited = async(Dispatchers.IO) { runInterruptible { child.waitFor() } }
        val monitor = async {
            suspend fun awaitReady(ms: Long): String {
                return withTimeoutOrNull(ms) {
                    var online: String? = null
                    while (online == null) {
                        if (!child.isAlive) throw TunnelExited()
                        val announced = candidate.get()
                        if (announced != null && checkPublic(announced, probe)) online = announced
                        else delay(1_500)
                    }
                    online
                } ?: error("O túnel não respondeu por HTTPS. Confira a internet e se a rede permite TCP 7844.")
            }

            var address = awaitReady(90_000)
            currentCoroutineContext().ensureActive()
            onOnline(address)
            while (child.isAlive) {
                delay(5_000)
                if (candidate.get() != address || !checkPublic(address, probe)) {
                    onConnecting()
                    address = awaitReady(45_000)
                    onOnline(address)
                }
            }
        }
        try {
            select<Nothing> {
                exited.onAwait { throw TunnelExited() }
                monitor.onAwait { throw TunnelExited() }
            }
        } finally {
            monitor.cancel()
            exited.cancel()
            child.destroy()
            if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly()
            process.compareAndSet(child, null)
            output.cancel()
        }
    }

    fun stop() {
        process.get()?.destroy()
    }

    private fun checkPublic(base: String, probe: String): Boolean {
        val connection = URI("$base/probe/$probe").toURL().openConnection() as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            connection.responseCode == 200 && connection.inputStream.use { input ->
                val actual = ByteArray(probe.length)
                java.io.DataInputStream(input).readFully(actual)
                actual.contentEquals(probe.toByteArray(Charsets.US_ASCII)) && input.read() == -1
            }
        } catch (_: java.io.IOException) {
            false
        } finally {
            connection.disconnect()
        }
    }
}
