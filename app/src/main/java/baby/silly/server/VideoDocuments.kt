package baby.silly.server

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileNotFoundException
import org.json.JSONObject
import java.io.InputStream

class SillyApp : Application() {
    internal val videos by lazy { VideoDocuments(this) }
    private val settings by lazy { getSharedPreferences("server_settings", Context.MODE_PRIVATE) }
    internal val connections by lazy { StreamConnections(settings.getInt("connection_limit", 8)) }

    internal fun setConnectionLimit(limit: Int) {
        connections.setLimit(limit)
        settings.edit().putInt("connection_limit", connections.status.value.limit).apply()
    }
}

internal const val legacyVideoIdPattern = "[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"
private const val lastVideoIdKey = "last_video_id"

internal data class VideoDocument(
    val id: Long, val uri: Uri, val name: String, val legacyId: String? = null,
)

internal class VideoDocuments(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val storage = context.getSharedPreferences("selected_mp4", Context.MODE_PRIVATE)
    private var lastId = storage.getLong(lastVideoIdKey, 0L)
    private val mutableItems = MutableStateFlow(load())
    val items = mutableItems.asStateFlow()
    private val validation = Mutex()
    private val mutableMissing = MutableStateFlow(emptySet<Long>())
    val missing = mutableMissing.asStateFlow()

    suspend fun validateFiles() = validation.withLock {
        val absent = items.value.filter { video ->
            try {
                resolver.openFileDescriptor(video.uri, "r")?.use { false } ?: true
            } catch (_: FileNotFoundException) {
                true
            } catch (_: SecurityException) {
                true
            } catch (_: IllegalArgumentException) {
                true
            } catch (_: java.io.IOException) {
                video.id in missing.value
            }
        }.mapTo(mutableSetOf()) { it.id }
        mutableMissing.value = absent.intersect(items.value.map { it.id }.toSet())
    }

    private fun load(): List<VideoDocument> {
        val records = storage.all.entries
            .mapNotNull { (key, value) ->
                if (value !is String) return@mapNotNull null
                runCatching { key to JSONObject(value) }.getOrNull()
            }
            .sortedBy { it.first }
        lastId = records.fold(lastId) { max, (key, _) -> maxOf(max, key.toLongOrNull() ?: 0L) }
        val migration = storage.edit()
        val legacyPattern = Regex(legacyVideoIdPattern)
        var migrated = false
        val documents = records.mapNotNull { (key, record) ->
            val uri = record.optString("uri").takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: return@mapNotNull null
            val name = record.optString("name", "Vídeo MP4")
            val numericId = key.toLongOrNull()
            if (numericId != null && numericId > 0) {
                VideoDocument(numericId, uri, name, record.optString("legacyId").takeIf(legacyPattern::matches))
            } else if (legacyPattern.matches(key)) {
                val id = Math.incrementExact(lastId)
                migration.remove(key).putString(id.toString(), record.put("legacyId", key).toString())
                lastId = id
                migrated = true
                VideoDocument(id, uri, name, key)
            } else null
        }
        if (migrated) {
            check(migration.putLong(lastVideoIdKey, lastId).commit()) { "Não foi possível atualizar a lista de vídeos." }
        }
        return documents.sortedBy { it.name.lowercase() }
    }

    @Synchronized fun add(uri: Uri): Boolean {
        check(uri.scheme == "content") { "Selecione um arquivo pelo seletor do Android." }
        if (items.value.any { it.uri == uri }) return false
        val mimeType = resolver.getType(uri)
        check(mimeType == null || mimeType == "video/mp4" || mimeType == "application/octet-stream") {
            "Selecione um vídeo MP4."
        }
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.takeIf { it.isNotBlank() }?.take(250) ?: "Vídeo MP4"
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            val document = VideoDocument(Math.incrementExact(lastId), uri, name)
            open(document).close()
            val data = JSONObject().put("uri", uri.toString()).put("name", name).toString()
            check(storage.edit().putString(document.id.toString(), data).putLong(lastVideoIdKey, document.id).commit()) { "Não foi possível salvar o vídeo na lista." }
            lastId = document.id
            mutableItems.value = (items.value + document).sortedBy { it.name.lowercase() }
            return true
        } catch (failure: Exception) {
            runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            throw failure
        }
    }

    @Synchronized fun remove(id: Long) {
        val video = items.value.firstOrNull { it.id == id } ?: return
        check(storage.edit().remove(id.toString()).commit()) { "Não foi possível remover o vídeo da lista." }
        mutableItems.value = items.value.filterNot { it.id == id }
        mutableMissing.update { it - id }
        runCatching { resolver.releasePersistableUriPermission(video.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun open(id: String): VideoSource? {
        val video = items.value.firstOrNull { it.id.toString() == id || it.legacyId == id } ?: return null
        return open(video)
    }

    private fun open(video: VideoDocument): VideoSource {
        val fd = resolver.openFileDescriptor(video.uri, "r") ?: error("O arquivo está indisponível.")
        val stream = ParcelFileDescriptor.AutoCloseInputStream(fd)
        try {
            val size = try {
                Os.lseek(fd.fileDescriptor, 0, OsConstants.SEEK_END)
            } catch (_: android.system.ErrnoException) {
                error("Esse provedor não permite avançar no vídeo. Selecione um arquivo salvo no aparelho.")
            }
            check(size > 0) { "O arquivo está vazio." }
            return object : VideoSource {
                override val size = size
                override val body: InputStream = stream
                override fun seek(offset: Long) { Os.lseek(fd.fileDescriptor, offset, OsConstants.SEEK_SET) }
                override fun close() { stream.close() }
            }
        } catch (failure: Exception) {
            stream.close()
            throw failure
        }
    }
}
