package baby.silly.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID

internal sealed interface ServerStatus {
    data object Offline : ServerStatus
    data object Connecting : ServerStatus
    data class Online(val address: String) : ServerStatus
    data class Error(val message: String) : ServerStatus
}

class ServerService : Service() {
    companion object {
        internal val status = MutableStateFlow<ServerStatus>(ServerStatus.Offline)
        internal val recentViewers = MutableStateFlow(0)
        private const val STOP = "baby.silly.server.STOP"
        private const val NOTIFICATION_ID = 17
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null
    @Volatile private var tunnel: QuickTunnel? = null
    @Volatile private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive == true) return START_NOT_STICKY
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("server", "Servidor MP4", NotificationManager.IMPORTANCE_LOW))
        val notification = notification("Conectando ao túnel HTTPS…")
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, notification)
        status.value = ServerStatus.Connecting
        work = scope.launch {
            try {
                serve(notifications)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    if (!destroyed) {
                        val message = (failure as? IllegalStateException)?.message
                            ?: "Falha ao iniciar o servidor ou abrir o túnel."
                        status.value = ServerStatus.Error(message)
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun serve(notifications: NotificationManager) {
        val app = application as SillyApp
        val probe = UUID.randomUUID().toString()
        val http = VideoServer(0, probe, app.connections, resolve = app.videos::open)
        val cpu = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SillyServer:stream")
        @Suppress("DEPRECATION")
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SillyServer:stream")
        val worker = QuickTunnel(File(applicationInfo.nativeLibraryDir, "libcloudflared.so"), noBackupFilesDir)
        tunnel = worker
        try {
            @Suppress("WakelockTimeout")
            cpu.acquire()
            wifi.acquire()
            http.start(10_000, false)
            currentCoroutineContext().ensureActive()
            scope.launch { app.videos.validateFiles() }
            scope.launch(Dispatchers.Main.immediate) {
                while (isActive) {
                    recentViewers.value = http.viewers.count()
                    delay(1_000)
                }
            }
            val connecting = {
                if (!destroyed) {
                    status.value = ServerStatus.Connecting
                    notifications.notify(NOTIFICATION_ID, notification("Reconectando ao túnel HTTPS…"))
                }
            }
            while (currentCoroutineContext().isActive) {
                try {
                    worker.run(http.listeningPort, probe, onConnecting = connecting) { address ->
                        if (!destroyed) {
                            status.value = ServerStatus.Online(address)
                            notifications.notify(NOTIFICATION_ID, notification("Servidor HTTPS online"))
                        }
                    }
                } catch (_: TunnelExited) {
                    currentCoroutineContext().ensureActive()
                    connecting()
                    delay(3_000)
                }
            }
        } finally {
            worker.stop()
            tunnel = null
            try {
                http.stop()
            } finally {
                if (wifi.isHeld) wifi.release()
                if (cpu.isHeld) cpu.release()
            }
        }
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, ServerService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "server")
            .setContentTitle("Silly Server").setContentText(message)
            .setSmallIcon(R.drawable.silly_notification).setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Parar", stop).build()).build()
    }

    override fun onDestroy() {
        destroyed = true
        scope.cancel()
        recentViewers.value = 0
        tunnel?.stop()
        if (status.value !is ServerStatus.Error) status.value = ServerStatus.Offline
        super.onDestroy()
    }
}
