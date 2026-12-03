package baby.silly.server;

import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** Android API adapter. Catalog, limits, HTTP, tunnel supervision and state live in Rust. */
final class NativeBridge {
    private static volatile boolean ready;
    private static volatile String setupError = "Inicializando o servidor…";
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static Application context;
    static void setup(Application app) {
        context = app;
        try {
            System.loadLibrary("silly_server");
            String legacy = new JSONObject(app.getSharedPreferences("selected_mp4", Context.MODE_PRIVATE).getAll()).toString();
            int limit = app.getSharedPreferences("server_settings", Context.MODE_PRIVATE).getInt("connection_limit", 8);
            String error = init(app.getNoBackupFilesDir().getAbsolutePath(),
                    new File(app.getApplicationInfo().nativeLibraryDir, "libcloudflared.so").getAbsolutePath(), legacy, limit);
            if (error == null || !error.isEmpty()) {
                setupError = "Não foi possível abrir o catálogo. Os vídeos não foram apagados.";
                android.util.Log.e("SillyServer","Falha na inicialização do catálogo");
                return;
            }
            ready = true;
            setupError = "";
        } catch (LinkageError | RuntimeException e) {
            setupError = "Não foi possível inicializar o servidor nativo (" + e.getClass().getSimpleName() + ").";
            android.util.Log.e("SillyServer","Falha ao inicializar o núcleo nativo",e);
        }
    }
    static boolean isReady() { return ready; }
    static String initializationError() { return setupError; }
    private static native String init(String dir, String binary, String legacy, int limit);
    static native String snapshot();
    private static native String serviceSnapshot();
    static JSONObject serviceState() {
        if (!ready) return state();
        try { return new JSONObject(serviceSnapshot()); } catch (LinkageError | Exception e) { return state(); }
    }
    static native String add(String uri);
    static native String remove(long id);
    static native String setLimit(int value);
    static native void validate();
    static native boolean start();
    static native void stop();

    // Called by Rust through JNI. The detached FD belongs exclusively to Rust.
    static int openFd(String value) {
        try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(Uri.parse(value), "r")) {
            return fd == null ? -1 : fd.detachFd();
        } catch (Exception e) { return -1; }
    }
    static String takeDocument(String value) {
        Uri uri = Uri.parse(value);
        if (!"content".equals(uri.getScheme())) return null;
        ContentResolver resolver = context.getContentResolver();
        String type = resolver.getType(uri);
        if (type != null && !type.equals("video/mp4") && !type.equals("application/octet-stream")) return null;
        String name = "Vídeo MP4";
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String candidate = cursor.getString(0);
                if (candidate != null && !candidate.trim().isEmpty()) name = candidate.substring(0, Math.min(candidate.length(), 250));
            }
        }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return name;
    }
    static String releaseDocument(String value) {
        try { context.getContentResolver().releasePersistableUriPermission(Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (Exception ignored) {}
        return "";
    }
    // Android platform trust store; no cleartext, redirect, or certificate bypass.
    static boolean checkProbe(String address, String token) {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL(address + "/probe/" + token).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4000); connection.setReadTimeout(4000);
            connection.setUseCaches(false);
            if (connection.getResponseCode() != 200) return false;
            byte[] expected = token.getBytes(StandardCharsets.US_ASCII);
            try (InputStream in = connection.getInputStream()) {
                byte[] actual = new byte[expected.length];
                new java.io.DataInputStream(in).readFully(actual);
                return Arrays.equals(actual, expected) && in.read() == -1;
            }
        } catch (Exception e) { return false; }
        finally { if (connection != null) connection.disconnect(); }
    }
    static JSONObject state() {
        try {
            if (ready) return new JSONObject(snapshot());
            return new JSONObject().put("state","error").put("detail",setupError).put("limit",8);
        } catch (LinkageError | Exception e) {
            JSONObject state = new JSONObject();
            try {state.put("state","error").put("detail","Falha ao consultar o servidor.");} catch (Exception ignored) {}
            return state;
        }
    }
}
