package org.ungoogled.ui;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.widget.FrameLayout;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Installs and manages the visual navigation turn-preview overlay inside Maps' phone window. */
public final class TurnPreview implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    static final String KEY_ENABLED = "turn_preview";
    static final String KEY_STYLE = "turn_preview_style";
    public static final int STYLE_V1 = 1;
    public static final int STYLE_V2 = 2;
    static final int[] STYLES = {STYLE_V1, STYLE_V2};
    static final String[] STYLE_LABELS = {"Junction diagram (V1)", "Map snapshot (V2, online tiles)"};
    static final String MAPS_PREFS = "settings_preference";
    static final String KEY_DISTANCE_UNITS = "distance_units";
    static final String KEY_DARK_MODE = "dark_mode";

    private static boolean installed;
    private Activity maps;
    private TurnPreviewOverlay session;
    volatile boolean temporaryStock;
    private volatile boolean activeSession;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicLong seq = new AtomicLong();
    private long lastAppliedSeq;
    private boolean listening;
    private volatile int unitMode;
    private volatile int nightOverride;
    private volatile int style = STYLE_V1;
    private String lastLocaleTag = "";

    private final GuidanceBus.Listener guidanceListener = this::onGuidedRoute;

    private TurnPreview() { }

    public static boolean enabled(Context context) {
        return Shapes.turnPreviewPatched()
                && context.getSharedPreferences(Shapes.PREFS, Context.MODE_PRIVATE)
                        .getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean on) {
        context.getSharedPreferences(Shapes.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, on).apply();
        GuidanceBus.setRetainLastRoute(on && Shapes.turnPreviewPatched());
    }

    static int styleIndex(int style) {
        return style == STYLE_V2 ? 1 : 0;
    }

    public static int style(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(Shapes.PREFS, Context.MODE_PRIVATE);
        try {
            return prefs.getInt(KEY_STYLE, STYLE_V1) == STYLE_V2 ? STYLE_V2 : STYLE_V1;
        } catch (ClassCastException e) {
            return STYLE_V1;
        }
    }

    public static void setStyle(Context context, int style) {
        int normalized = style == STYLE_V2 ? STYLE_V2 : STYLE_V1;
        context.getSharedPreferences(Shapes.PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_STYLE, normalized).apply();
    }

    static int readDistanceUnit(Context context) {
        String value = null;
        try {
            value = context.getSharedPreferences(MAPS_PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_DISTANCE_UNITS, "REGIONAL");
        } catch (ClassCastException e) {
            value = null;
        }
        String country = Locale.getDefault().getCountry();
        if ("KILOMETERS".equals(value)) {
            return TurnPreviewData.UNIT_METRIC;
        }
        if ("MILES_YARDS".equals(value)) {
            return TurnPreviewData.UNIT_IMPERIAL_YARDS;
        }
        if ("MILES".equals(value)) {
            return "GB".equals(country) ? TurnPreviewData.UNIT_IMPERIAL_YARDS : TurnPreviewData.UNIT_IMPERIAL_FEET;
        }
        if ("GB".equals(country)) {
            return TurnPreviewData.UNIT_IMPERIAL_YARDS;
        }
        if ("US".equals(country) || "LR".equals(country) || "MM".equals(country)) {
            return TurnPreviewData.UNIT_IMPERIAL_FEET;
        }
        return TurnPreviewData.UNIT_METRIC;
    }

    boolean refreshMapsSettings(Context context, boolean replay) {
        int newUnit = readDistanceUnit(context);
        int newNight = Shapes.mapsNightMode(context);
        int newStyle = style(context);
        String localeTag = Locale.getDefault().toLanguageTag();
        boolean changed = newUnit != unitMode || newStyle != style || !localeTag.equals(lastLocaleTag);
        unitMode = newUnit;
        nightOverride = newNight;
        style = newStyle;
        lastLocaleTag = localeTag;
        if (replay && changed && listening) {
            GuidanceBus.setTurnPreviewListener(guidanceListener);
        }
        return changed;
    }

    void onPreferenceDisabled() {
        temporaryStock = false;
        GuidanceBus.setRetainLastRoute(false);
        detachGuidanceListener();
    }

    void onPreferenceEnabled(Context context) {
        GuidanceBus.setRetainLastRoute(true);
        refreshMapsSettings(context, false);
        attachGuidanceListener();
    }

    void onStyleChanged(int newStyle) {
        style = newStyle;
        if (listening) GuidanceBus.setTurnPreviewListener(guidanceListener);
    }

    boolean isMapsInPiP() {
        return maps != null && maps.isInPictureInPictureMode();
    }

    private void attachGuidanceListener() {
        listening = true;
        GuidanceBus.setTurnPreviewListener(guidanceListener);
    }

    private void detachGuidanceListener() {
        listening = false;
        GuidanceBus.clearTurnPreviewListener(guidanceListener);
        lastAppliedSeq = seq.incrementAndGet();
        main.removeCallbacksAndMessages(null);
    }

    private void onGuidedRoute(Object guidedRoute) {
        final long id = seq.incrementAndGet();
        if (!activeSession) {
            if (!temporaryStock || !TurnPreviewData.isEnded(guidedRoute)) {
                return;
            }
            main.post(() -> {
                if (!listening || id < lastAppliedSeq) return;
                lastAppliedSeq = id;
                temporaryStock = false;
            });
            return;
        }
        final boolean includeMap = style == STYLE_V2;
        final TurnPreviewData.Snapshot snap = TurnPreviewData.read(guidedRoute, unitMode, includeMap);
        main.post(() -> {
            if (!listening || id < lastAppliedSeq) return;
            lastAppliedSeq = id;
            if (snap.ended) temporaryStock = false;
            if (session != null) session.onSnapshot(snap.data);
        });
    }

    public static void install(Context context) {
        if (installed) return;
        Context app = context.getApplicationContext();
        if (app instanceof Application) {
            GuidanceBus.setRetainLastRoute(enabled(app));
            ((Application) app).registerActivityLifecycleCallbacks(new TurnPreview());
            installed = true;
        }
    }

    private void closeSession() {
        activeSession = false;
        if (session != null) {
            session.close();
            session = null;
        }
        maps = null;
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())
                || activity.getWindowManager().getDefaultDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) {
            return;
        }
        boolean settingsChanged = refreshMapsSettings(activity, false);
        if (!enabled(activity)) {
            temporaryStock = false;
            GuidanceBus.setRetainLastRoute(false);
            detachGuidanceListener();
            closeSession();
            return;
        }
        GuidanceBus.setRetainLastRoute(true);
        if (activity.isInPictureInPictureMode()) {
            if (!listening) attachGuidanceListener();
            closeSession();
            return;
        }
        if (maps == activity && session != null) {
            session.onHostResumed(nightOverride);
            if (!listening) attachGuidanceListener();
            else if (settingsChanged) GuidanceBus.setTurnPreviewListener(guidanceListener);
            return;
        }
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof FrameLayout)) return;
        closeSession();
        maps = activity;
        session = new TurnPreviewOverlay(this, activity.getWindow(), (FrameLayout) decor, nightOverride);
        activeSession = true;
        attachGuidanceListener();
    }

    @Override public void onActivityPaused(Activity activity) {
        if (activity != maps) return;
        if (session != null) session.onWindowFocusLost();
        if (activity.isInPictureInPictureMode()) closeSession();
    }

    @Override public void onActivityStopped(Activity activity) {
        if (activity == maps) closeSession();
    }

    @Override public void onActivityDestroyed(Activity activity) {
        if (activity == maps) closeSession();
    }

    @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
}
