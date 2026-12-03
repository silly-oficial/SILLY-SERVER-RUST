package baby.silly.server;

import android.app.Application;

public final class SillyApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        NativeBridge.setup(this);
    }
}
