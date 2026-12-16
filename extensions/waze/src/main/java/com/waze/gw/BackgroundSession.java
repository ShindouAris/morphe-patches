package com.waze.gw;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Coordinates Maps-requested headless Waze background sessions: lease renewal,
 * engine ownership, Android Auto car-session takeover, and mute state.
 */
public final class BackgroundSession {
    private static final String TAG = "WazeGW-BgSession";
    static final long LEASE_MS = 25_000L;
    private static final String PREFS = "wazemod_bg_session";
    private static final String KEY_UNTIL = "until";
    private static final String KEY_BOOT = "boot";
    private static final String KEY_MUTE = "mute";
    private static final String KEY_CLIENT_UID = "client_uid";
    private static final int REQUEST_CODE = 0x475753;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<Object> carSessions =
            Collections.newSetFromMap(new WeakHashMap<>());

    private static Context appContext;
    private static long sequence;
    private static long ownerToken;
    private static Runnable shutdownAction;
    private static boolean pendingShutdown;
    private static boolean unsafeCarLifecycle;

    private static volatile boolean muteRequested;
    private static volatile int activeClientUid = -1;
    private static volatile String lastEngineState = "stopped";
    private static volatile boolean engineStarting;

    private static final Runnable EXPIRE = () -> {
        Runnable request;
        synchronized (BackgroundSession.class) {
            if (ownerToken == 0 || shutdownAction == null || pendingShutdown) return;
            if (remainingLeaseMs(appContext) > 0) {
                scheduleExpireLocked();
                return;
            }
            if (BackgroundLifecycleProvider.hasAnyUserActivity() || !carSessions.isEmpty()) {
                adoptLocked();
                return;
            }
            pendingShutdown = true;
            request = shutdownAction;
        }
        try {
            request.run();
        } catch (Throwable failure) {
            Log.w(TAG, "Owned background shutdown failed", failure);
            synchronized (BackgroundSession.class) {
                adoptLocked();
            }
            markStopFailed();
        }
    };

    private BackgroundSession() { }

    static Bundle heartbeat(Context context, int uid, boolean mute, boolean requestStart) {
        Context app = context.getApplicationContext();
        BackgroundLifecycleProvider.install(app);
        synchronized (BackgroundSession.class) {
            appContext = app;
        }

        if (!requestStart) {
            if (uid == activeClientUid || activeClientUid == -1) {
                releaseClient(app, uid);
            }
            Bundle stopped = new Bundle();
            stopped.putInt("version", 1);
            stopped.putString("state", "stopped");
            stopped.putBoolean("muted", false);
            stopped.putBoolean("api_started", isApiOwned());
            stopped.putLong("lease_ms", LEASE_MS);
            return stopped;
        }

        if (!hasLocationPermission(app)) {
            muteRequested = false;
            BackgroundAudioGate.sync(app);
            Bundle denied = new Bundle();
            denied.putInt("version", 1);
            denied.putString("state", "permission_required");
            denied.putBoolean("muted", false);
            denied.putBoolean("api_started", isApiOwned());
            denied.putLong("lease_ms", LEASE_MS);
            return denied;
        }

        Gateway.clearBackgroundSessionShutdown();
        renewLease(app, uid, mute);
        BackgroundAudioGate.sync(app);

        String state;
        boolean includeStart = true;
        try {
            boolean running = WazeHeadlessStartup.isEngineRunning();
            if (running) {
                state = "running";
            } else {
                String previous = lastEngineState;
                if ("start_blocked".equals(previous) || "error".equals(previous)) {
                    state = previous;
                } else if (engineStarting) {
                    state = "starting";
                } else {
                    state = "stopped";
                }
            }
        } catch (WazeHeadlessStartup.IncompatibleAbiException error) {
            Log.w(TAG, "Waze headless startup ABI mismatch", error);
            state = "incompatible";
            includeStart = false;
        } catch (RuntimeException error) {
            Log.w(TAG, "Checking Waze engine state failed", error);
            state = "error";
        }

        Bundle response = new Bundle();
        response.putInt("version", 1);
        response.putString("state", state);
        response.putBoolean("muted", shouldMuteAudio(app));
        response.putBoolean("api_started", isApiOwned());
        response.putLong("lease_ms", LEASE_MS);
        if (includeStart) {
            Intent engineIntent = new Intent(app, BackgroundEngineService.class);
            PendingIntent start = PendingIntent.getForegroundService(
                    app, REQUEST_CODE, engineIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            response.putParcelable("start", start);
        }
        return response;
    }

    static void onClientRevoked(Context context, int uid) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (uid < 0 || uid == activeClientUid) {
            releaseClient(app, uid);
        }
    }

    private static void releaseClient(Context context, int uid) {
        synchronized (BackgroundSession.class) {
            appContext = context.getApplicationContext();
            if (uid < 0 || uid == activeClientUid || activeClientUid == -1) {
                activeClientUid = -1;
                muteRequested = false;
                clearLease(appContext);
                if (ownerToken != 0 && shutdownAction != null && !pendingShutdown) {
                    MAIN.removeCallbacks(EXPIRE);
                    MAIN.post(EXPIRE);
                }
            }
        }
        BackgroundAudioGate.sync(context);
    }

    private static void renewLease(Context context, int uid, boolean mute) {
        int boot = bootCount(context);
        long until = SystemClock.elapsedRealtime() + LEASE_MS;
        prefs(context).edit()
                .putLong(KEY_UNTIL, until)
                .putInt(KEY_BOOT, boot)
                .putBoolean(KEY_MUTE, mute)
                .putInt(KEY_CLIENT_UID, uid)
                .apply();
        synchronized (BackgroundSession.class) {
            appContext = context.getApplicationContext();
            activeClientUid = uid;
            muteRequested = mute;
            scheduleExpireLocked();
        }
    }

    private static void clearLease(Context context) {
        if (context == null) return;
        prefs(context).edit()
                .remove(KEY_UNTIL)
                .putBoolean(KEY_MUTE, false)
                .remove(KEY_CLIENT_UID)
                .apply();
    }

    static boolean isLeased(Context context) {
        return remainingLeaseMs(context) > 0;
    }

    private static long remainingLeaseMs(Context context) {
        Context safe = context != null ? context.getApplicationContext() : appContext;
        if (safe == null) return 0L;
        SharedPreferences p = prefs(safe);
        long remaining = p.getLong(KEY_UNTIL, 0L) - SystemClock.elapsedRealtime();
        if (remaining <= 0L || remaining > LEASE_MS) return 0L;
        return p.getInt(KEY_BOOT, -2) == bootCount(safe) ? remaining : 0L;
    }

    static boolean shouldMuteAudio(Context context) {
        Context safe = context != null ? context.getApplicationContext() : appContext;
        if (safe == null) return false;
        boolean mute = activeClientUid != -1 ? muteRequested : prefs(safe).getBoolean(KEY_MUTE, false);
        if (!mute) return false;
        if (!(isLeased(safe) || isStopping())) return false;
        if (BackgroundLifecycleProvider.hasForegroundUserActivity()) return false;
        synchronized (BackgroundSession.class) {
            return carSessions.isEmpty();
        }
    }

    static synchronized long claimOwnership(boolean alreadyRunning) {
        if (ownerToken == 0 && !alreadyRunning && !unsafeCarLifecycle
                && !BackgroundLifecycleProvider.hasAnyUserActivity() && carSessions.isEmpty()) {
            ownerToken = ++sequence;
        }
        return ownerToken;
    }

    static synchronized void watchOwnership(long token, Runnable request) {
        if (token == 0 || token != ownerToken) return;
        shutdownAction = request;
        scheduleExpireLocked();
    }

    static void shutdownIfExpired(final long token, final Runnable action) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> shutdownIfExpired(token, action));
            return;
        }
        synchronized (BackgroundSession.class) {
            if (token == 0 || token != ownerToken) return;
            pendingShutdown = false;
            if (remainingLeaseMs(appContext) > 0
                    || BackgroundLifecycleProvider.hasAnyUserActivity()
                    || !carSessions.isEmpty()) {
                scheduleExpireLocked();
                return;
            }
            try {
                action.run();
            } catch (RuntimeException failure) {
                Log.w(TAG, "Owned native shutdown failed", failure);
                markStopFailed();
            } finally {
                adoptLocked();
            }
        }
    }

    static synchronized void onUserTakeover() {
        Gateway.clearBackgroundSessionShutdown();
        adoptLocked();
    }

    static synchronized boolean isStopping() {
        return ownerToken != 0 && pendingShutdown;
    }

    static synchronized boolean isApiOwned() {
        return ownerToken != 0;
    }

    static void setEngineStarting(boolean starting) {
        engineStarting = starting;
    }

    static void setEngineState(String state) {
        lastEngineState = state;
    }

    static void markStopFailed() {
        lastEngineState = "error";
    }

    /** Hooked at WazeCarAppService.onCreateSession(SessionInfo) return to detect Android Auto takeover. */
    public static void observeCarSession(Object session) {
        if (session == null) return;
        try {
            Object lifecycle = session.getClass().getMethod("getLifecycle").invoke(session);
            ClassLoader loader = session.getClass().getClassLoader();
            Class<?> eventObserver = Class.forName("androidx.lifecycle.LifecycleEventObserver", false, loader);
            Class<?> lifecycleObserver = Class.forName("androidx.lifecycle.LifecycleObserver", false, loader);
            Object proxy = Proxy.newProxyInstance(
                    loader,
                    new Class<?>[]{eventObserver},
                    (self, method, args) -> {
                        switch (method.getName()) {
                            case "onStateChanged":
                                onCarLifecycleEvent(session, String.valueOf(args[1]));
                                return null;
                            case "hashCode":
                                return System.identityHashCode(self);
                            case "equals":
                                return self == args[0];
                            case "toString":
                                return "WazeModCarOwnership";
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
            lifecycle.getClass().getMethod("addObserver", lifecycleObserver).invoke(lifecycle, proxy);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            synchronized (BackgroundSession.class) {
                unsafeCarLifecycle = true;
                adoptLocked();
            }
            Log.w(TAG, "Cannot observe Waze car session lifecycle", failure);
        }
    }

    private static void onCarLifecycleEvent(Object session, String event) {
        synchronized (BackgroundSession.class) {
            if ("ON_START".equals(event) || "ON_RESUME".equals(event)) {
                carSessions.add(session);
                Gateway.clearBackgroundSessionShutdown();
                adoptLocked();
            } else if ("ON_STOP".equals(event) || "ON_DESTROY".equals(event)) {
                carSessions.remove(session);
            }
        }
        BackgroundAudioGate.sync(appContext);
    }

    private static void scheduleExpireLocked() {
        MAIN.removeCallbacks(EXPIRE);
        long delay = remainingLeaseMs(appContext);
        if (ownerToken != 0 && shutdownAction != null && !pendingShutdown) {
            MAIN.postDelayed(EXPIRE, Math.max(0L, delay));
        }
    }

    private static void adoptLocked() {
        ownerToken = 0;
        shutdownAction = null;
        pendingShutdown = false;
        MAIN.removeCallbacks(EXPIRE);
    }

    static boolean hasLocationPermission(Context context) {
        if (context == null) return false;
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
