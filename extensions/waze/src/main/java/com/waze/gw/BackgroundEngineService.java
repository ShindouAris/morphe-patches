package com.waze.gw;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;
import java.util.Locale;

/**
 * Private foreground location service entered only via a Waze-owned PendingIntent
 * sent by an authorized receiving map. Starts Waze headlessly, keeps GPS fresh in the
 * background, and releases ownership when the client's lease expires.
 */
public final class BackgroundEngineService extends Service implements LocationListener {
    private static final String TAG = "WazeGW-BgEngine";
    private static final String CHANNEL_ID = "wazemod_bg_engine";
    private static final int NOTIFICATION_ID = 0x475753;
    private static final long TICK_INTERVAL_MS = 5_000L;
    private static final long NATIVE_STALE_MS = 15_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private LocationManager locationManager;
    private boolean fallbackLocationActive;
    private long lastFallbackLogMs;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!BackgroundSession.isLeased(BackgroundEngineService.this)) {
                if (BackgroundSession.isStopping()) {
                    main.postDelayed(this, 1_000L);
                    return;
                }
                stopFallbackLocation();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return;
            }
            try {
                boolean running = WazeHeadlessStartup.isEngineRunning();
                BackgroundSession.setEngineState(running ? "running" : "starting");
                if (running
                        && !BackgroundLifecycleProvider.hasForegroundUserActivity()
                        && (!fallbackLocationActive && Gateway.wazeLocationAgeMs() >= NATIVE_STALE_MS)) {
                    startFallbackLocation();
                }
            } catch (RuntimeException error) {
                BackgroundSession.setEngineState("error");
            }
            main.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        BackgroundLifecycleProvider.install(this);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        main.removeCallbacks(tick);
        if (!BackgroundSession.isLeased(this) || !BackgroundSession.hasLocationPermission(this)) {
            String deniedState = BackgroundSession.hasLocationPermission(this) ? "stopped" : "permission_required";
            BackgroundSession.setEngineState(deniedState);
            BackgroundSession.setEngineStarting(false);
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to enter location foreground", error);
            boolean blocked = error instanceof SecurityException
                    || "ForegroundServiceStartNotAllowedException".equals(error.getClass().getSimpleName());
            BackgroundSession.setEngineState(blocked ? "start_blocked" : "error");
            BackgroundSession.setEngineStarting(false);
            stopSelf();
            return START_NOT_STICKY;
        }

        // Sync mute state before initializing the native engine so boot-time prompts honor mute.
        BackgroundAudioGate.sync(this);

        try {
            boolean running = WazeHeadlessStartup.isEngineRunning();
            boolean nativePresent = isNativeServicePresent();
            final long ownership = BackgroundSession.claimOwnership(running || nativePresent);
            BackgroundSession.setEngineStarting(!running);
            BackgroundSession.setEngineState(running ? "running" : "starting");
            BackgroundSession.watchOwnership(ownership, () -> {
                try {
                    WazeHeadlessStartup.shutdownOwned(ownership, () ->
                            BackgroundSession.shutdownIfExpired(ownership, () -> {
                                main.removeCallbacks(tick);
                                stopFallbackLocation();
                                stopForeground(STOP_FOREGROUND_REMOVE);
                                stopSelf();
                                Gateway.beginBackgroundSessionShutdown();
                                WazeHeadlessStartup.invokeNativeShutdown();
                            }));
                } catch (ReflectiveOperationException error) {
                    throw new WazeHeadlessStartup.IncompatibleAbiException(error);
                }
            });
            if (!running) {
                WazeHeadlessStartup.initialize(getApplication());
            }
            main.post(tick);
            // Maps owns recovery; Android must not resurrect an expired headless session.
            return START_NOT_STICKY;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Headless Waze startup failed", error);
            BackgroundSession.setEngineState(error instanceof WazeHeadlessStartup.IncompatibleAbiException ? "incompatible" : "error");
            BackgroundSession.setEngineStarting(false);
            stopFallbackLocation();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        stopFallbackLocation();
        BackgroundSession.setEngineStarting(false);
        String state = null;
        try {
            state = WazeHeadlessStartup.isEngineRunning() ? "running" : "stopped";
        } catch (RuntimeException ignored) {
            // Keep existing error/start_blocked state when ABI check fails.
        }
        if (state != null) {
            BackgroundSession.setEngineState(state);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean isNativeServicePresent() {
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            if (am == null) return true;
            List<ActivityManager.RunningServiceInfo> services = am.getRunningServices(128);
            if (services == null) return true;
            for (ActivityManager.RunningServiceInfo service : services) {
                if (service.service != null && "com.waze.WazeAppService".equals(service.service.getClassName())) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    @SuppressWarnings("MissingPermission")
    private void startFallbackLocation() {
        if (fallbackLocationActive || locationManager == null || !BackgroundSession.hasLocationPermission(this)) {
            return;
        }
        boolean registered = false;
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    && locationManager.getProvider(LocationManager.GPS_PROVIDER) != null) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 1_000L, 0f, this, Looper.getMainLooper());
                registered = true;
            }
            if (locationManager.getProvider(LocationManager.NETWORK_PROVIDER) != null) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 3_000L, 0f, this, Looper.getMainLooper());
                registered = true;
            }
            fallbackLocationActive = registered;
            if (registered) {
                Log.i(TAG, "Background fallback location listener started");
            }
        } catch (Throwable error) {
            try {
                locationManager.removeUpdates(this);
            } catch (Throwable ignored) { }
            fallbackLocationActive = false;
            Log.w(TAG, "Unable to start fallback location", error);
        }
    }

    private void stopFallbackLocation() {
        if (!fallbackLocationActive || locationManager == null) return;
        try {
            locationManager.removeUpdates(this);
        } catch (Throwable error) {
            Log.w(TAG, "Unable to remove fallback location", error);
        } finally {
            fallbackLocationActive = false;
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null || !fallbackLocationActive || !BackgroundSession.isLeased(this)) return;
        boolean forwarded = WazeLocationBridge.publish(location);
        if (!forwarded) {
            Gateway.onKeepAliveLocation(location);
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastFallbackLogMs >= 30_000L) {
            lastFallbackLogMs = now;
            Log.i(TAG, "Background GPS fix provider=" + location.getProvider() + " forwarded=" + forwarded);
        }
    }

    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        boolean vi = isVietnamese();
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                vi ? "Waze Mod chạy ngầm" : "Waze Mod background service",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(vi
                ? "Cung cấp dữ liệu tốc độ và cảnh báo ngầm cho Google Maps"
                : "Supplies speed and alert data in the background for Google Maps");
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        boolean vi = isVietnamese();
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent content = null;
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            content = PendingIntent.getActivity(
                    this, NOTIFICATION_ID, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        int icon = getResources().getIdentifier("notification", "drawable", getPackageName());
        if (icon == 0) icon = getResources().getIdentifier("notification", "drawable", "com.waze");
        if (icon == 0) icon = android.R.drawable.ic_menu_mylocation;

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(icon)
                .setContentTitle(vi ? "Waze Mod đang chạy ngầm" : "Waze Mod is running in background")
                .setContentText(vi
                        ? "Đang chia sẻ tốc độ & cảnh báo cho Google Maps"
                        : "Sharing speed & alerts with Google Maps")
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (content != null) {
            builder.setContentIntent(content);
        }
        if (Build.VERSION.SDK_INT < 26) {
            builder.setPriority(Notification.PRIORITY_LOW);
        }
        return builder.build();
    }

    private boolean isVietnamese() {
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        return locale != null && "vi".equals(locale.getLanguage());
    }
}
