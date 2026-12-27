package io.github.nulldrf.bellerophon;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.CopyOnWriteArraySet;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Registers the libxposed service listener once per process, matching libxposed/example.
 */
public class BellerophonApp extends Application implements XposedServiceHelper.OnServiceListener {

    public interface ServiceStateListener {
        void onServiceStateChanged(@Nullable XposedService service);
    }

    private static volatile XposedService activeService;
    private static final CopyOnWriteArraySet<ServiceStateListener> listeners = new CopyOnWriteArraySet<>();

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Nullable
    public static XposedService getActiveService() {
        return activeService;
    }

    public static void addServiceStateListener(@NonNull ServiceStateListener listener, boolean notifyImmediately) {
        listeners.add(listener);
        if (notifyImmediately) {
            listener.onServiceStateChanged(activeService);
        }
    }

    public static void removeServiceStateListener(@NonNull ServiceStateListener listener) {
        listeners.remove(listener);
    }

    private static void notifyListeners(@Nullable XposedService service) {
        for (ServiceStateListener listener : listeners) {
            listener.onServiceStateChanged(service);
        }
    }

    @Override
    public void onServiceBind(@NonNull XposedService service) {
        activeService = service;
        notifyListeners(service);
    }

    @Override
    public void onServiceDied(@NonNull XposedService service) {
        if (activeService == service) {
            activeService = null;
            notifyListeners(null);
        }
    }
}
