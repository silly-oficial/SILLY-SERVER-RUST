package baby.silly.server

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as SillyApp
    private val videos get() = app.videos
    private val batteryExempt = MutableStateFlow(true)
    private val notices = kotlinx.coroutines.flow.MutableStateFlow("")
    private val picker = registerForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }, ::select)
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { startServer() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val documents by videos.items.collectAsStateWithLifecycle()
            val status by ServerService.status.collectAsStateWithLifecycle()
            val viewers by ServerService.recentViewers.collectAsStateWithLifecycle()
            val connections by app.connections.status.collectAsStateWithLifecycle()
            val missing by videos.missing.collectAsStateWithLifecycle()
            val batteryAllowed by batteryExempt.collectAsStateWithLifecycle()
            val notice by notices.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            LaunchedEffect(notice) {
                if (notice.isNotEmpty()) {
                    snackbar.showSnackbar(notice)
                    notices.compareAndSet(notice, "")
                }
            }
            MaterialTheme(colorScheme = serverColors, typography = serverTypography) {
                Box(Modifier.fillMaxSize()) {
                    SkyBackdrop()
                    Scaffold(
                        containerColor = Color.Transparent,
                        snackbarHost = { SnackbarHost(snackbar) },
                        bottomBar = { ServerActions(status, ::toggle) { picker.launch(arrayOf("video/mp4")) } },
                    ) { insets ->
                        ServerScreen(status, documents, missing, connections, viewers, batteryAllowed, insets,
                            ::requestBatteryExemption, app::setConnectionLimit, ::copy, ::remove)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batteryExempt.value = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        lifecycleScope.launch(Dispatchers.IO) { videos.validateFiles() }
    }

    private fun requestBatteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: android.content.ActivityNotFoundException) {
            notices.value = "O Android não disponibilizou a tela de otimização de bateria."
        }
    }

    private fun select(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            var added = 0
            var problem: String? = null
            withContext(Dispatchers.IO) {
                uris.distinct().forEach { uri ->
                    try { if (videos.add(uri)) added++ }
                    catch (failure: Exception) {
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        problem = if (failure is IllegalStateException) failure.message else "O Android não conseguiu abrir este arquivo."
                    }
                }
            }
            notices.value = when {
                problem != null && added == 0 -> problem.orEmpty()
                problem != null -> "$added adicionado(s). ${problem.orEmpty()}"
                added > 0 -> "MP4 adicionado."
                else -> "Os arquivos já estão na lista."
            }
        }
    }

    private fun remove(id: Long) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { videos.remove(id) }
                notices.value = "Removido da lista."
            } catch (failure: IllegalStateException) {
                notices.value = failure.message.orEmpty()
            }
        }
    }

    private fun toggle() {
        when (ServerService.status.value) {
            ServerStatus.Connecting, is ServerStatus.Online -> stopService(Intent(this, ServerService::class.java))
            else -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else startServer()
            }
        }
    }

    private fun startServer() {
        startForegroundService(Intent(this, ServerService::class.java))
    }

    private fun copy(link: String) {
        val clip = ClipData.newPlainText("Link MP4", link)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        notices.value = "Link MP4 copiado."
    }
}
