package org.ungoogled.car;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.widget.FrameLayout;

/** Shows Waze Mod's speedometer and upcoming alerts in Maps' foreground window. */
public final class PhoneSpeedLimit implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String ENABLED = "phone_speed_limit";
    private static final String POSITION = "phone_speed_limit_position";
    private static final String STYLE = "phone_speed_limit_style";
    private static final String SIZE = "phone_speed_limit_size";
    private static final String ALERT_RAIL = "phone_alert_rail";
    private static final String ALERT_SCALE = "phone_alert_scale";
    public static final int STYLE_STACK_VERTICAL = 10;
    public static final int STYLE_PILL_VERTICAL = 11;
    public static final int STYLE_ARC_OVERLAP = 12;
    public static final int STYLE_PILL_HORIZONTAL = 13;
    public static final int STYLE_CAP_COMPACT = 14;
    public static final int[] STYLES = {
            OverlaySettings.STYLE_SIGNS,
            OverlaySettings.STYLE_BADGE,
            OverlaySettings.STYLE_DIAL,
            OverlaySettings.STYLE_INTEGRATED,
            STYLE_PILL_VERTICAL,
            STYLE_STACK_VERTICAL,
            STYLE_ARC_OVERLAP,
            STYLE_PILL_HORIZONTAL,
            STYLE_CAP_COMPACT,
    };
    public static final String[] STYLE_LABELS = {
            "Signs only",
            "Small speed badge on the sign",
            "Speed dial beside the sign",
            "Speedometer with alerts (V3)",
            "Vertical pill (unified)",
            "Vertical stack (limit over speed)",
            "Arc dial with overlapping limit",
            "Horizontal pill (unified)",
            "Compact ring with top limit cap",
    };
    public static final String[] POSITION_LABELS = {"Top left", "Top right", "Bottom left", "Bottom right"};
    private static boolean installed;
    private Activity maps;
    private PhoneOverlay session;

    private PhoneSpeedLimit() { }

    public static boolean enabled(Context context) {
        return WazeModSource.preferences(context).getBoolean(ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        WazeModSource.preferences(context).edit().putBoolean(ENABLED, enabled).apply();
    }

    public static int position(Context context) {
        int value = WazeModSource.preferences(context).getInt(POSITION, 0);
        return value >= 0 && value < POSITION_LABELS.length ? value : 0;
    }

    public static void setPosition(Context context, int value) {
        PhoneOverlay.resetSpeedPosition(WazeModSource.preferences(context).edit().putInt(POSITION, value)).apply();
    }

    public static int style(Context context) {
        int value = WazeModSource.preferences(context).getInt(STYLE, OverlaySettings.STYLE_SIGNS);
        for (int candidate : STYLES) {
            if (candidate == value) return value;
        }
        return OverlaySettings.STYLE_SIGNS;
    }

    static boolean showsSpeed(int style) {
        return style != OverlaySettings.STYLE_SIGNS;
    }

    public static void setStyle(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(STYLE, value).apply();
    }

    public static int size(Context context) {
        int[] sizes = OverlaySettings.SCALES;
        int value = WazeModSource.preferences(context).getInt(SIZE, 100);
        return Math.max(sizes[0], Math.min(sizes[sizes.length - 1], value));
    }

    public static void setSize(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(SIZE, value).apply();
    }

    public static boolean alertRail(Context context) {
        return WazeModSource.preferences(context).getBoolean(ALERT_RAIL, true);
    }

    public static void setAlertRail(Context context, boolean enabled) {
        WazeModSource.preferences(context).edit().putBoolean(ALERT_RAIL, enabled).apply();
    }

    public static int alertScale(Context context) {
        return OverlaySettings.clampAlertScale(WazeModSource.preferences(context)
                .getInt(ALERT_SCALE, OverlaySettings.DEFAULT_ALERT_SCALE));
    }

    public static void setAlertScale(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(ALERT_SCALE, OverlaySettings.clampAlertScale(value)).apply();
    }

    public static void install(Context context) {
        if (installed) return;
        if (context.getApplicationContext() instanceof Application) {
            Application app = (Application) context.getApplicationContext();
            app.registerActivityLifecycleCallbacks(new PhoneSpeedLimit());
            installed = true;
        }
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || !enabled(activity)
                || activity.getWindowManager().getDefaultDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) return;
        if (maps == activity) return;
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof FrameLayout)) return;
        if (session != null) session.close();
        maps = activity;
        session = new PhoneOverlay((FrameLayout) decor);
    }

    @Override public void onActivityPaused(Activity activity) {
        if (activity != maps) return;
        session.close();
        session = null;
        maps = null;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { onActivityPaused(activity); }
}
