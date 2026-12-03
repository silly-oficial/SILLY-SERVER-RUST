package baby.silly.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import org.json.JSONObject;

/** Android foreground-service and power-management adapter. */
public final class ServerService extends Service {
    private static final String STOP = "baby.silly.server.STOP";
    private static final int ID = 17;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wifi;
    private boolean running;
    private String last = "";
    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (!running) return;
            JSONObject state = NativeBridge.serviceState();
            String status = state.optString("state");
            if ("error".equals(status) || "offline".equals(status)) { stopSelf(); return; }
            String message = "online".equals(status) ? "Seus vídeos estão disponíveis" : "Preparando o acesso pela internet…";
            if (!message.equals(last)) {
                getSystemService(NotificationManager.class).notify(ID, notification(message)); last = message;
            }
            handler.postDelayed(this, 1000);
        }
    };
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        if (!NativeBridge.isReady()) { stopSelf(); return START_NOT_STICKY; }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("server","Compartilhamento de vídeos",NotificationManager.IMPORTANCE_LOW));
        Notification n = notification("Preparando o acesso pela internet…");
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID,n);
        try {
            cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"SillyServer:stream");
            cpu.acquire();
            WifiManager manager = getApplicationContext().getSystemService(WifiManager.class);
            if (manager != null) {
                wifi = manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"SillyServer:stream");
                wifi.acquire();
            }
            running = NativeBridge.start();
            if (!running) stopSelf(); else handler.post(update);
        } catch (RuntimeException e) {
            android.util.Log.e("SillyServer","Não foi possível iniciar o serviço",e);
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    private Notification notification(String message) {
        PendingIntent open = PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this,2,new Intent(this,ServerService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"server").setContentTitle("SILLY SERVER")
                .setContentText(message).setSmallIcon(R.drawable.silly_notification).setContentIntent(open)
                .setOngoing(true).addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"Desligar",stop).build()).build();
    }
    @Override public void onDestroy() {
        running=false;handler.removeCallbacks(update);if(NativeBridge.isReady())NativeBridge.stop();
        if (wifi!=null && wifi.isHeld()) wifi.release();
        if (cpu!=null && cpu.isHeld()) cpu.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
