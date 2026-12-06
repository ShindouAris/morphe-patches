package org.ungoogled.car;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** The Waze Mod install used for the overlay and its permission checks. */
public final class WazeModSource {
    static final String ACTION_BIND = "com.wazemod.api.action.BIND";
    private static final String WYN = "com.wynauto.wyn";
    public static final String WYN_TEST = "com.wynauto.wyt";
    static final String[] PACKAGES = {"com.waze", "com.chisadin.wazemod", "com.chisadin.linhtinh"};
    static final String KEY = "package";

    private WazeModSource() { }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("ungoogled_waze_source", Context.MODE_PRIVATE);
    }

    /** Empty means automatic selection in the original package order. */
    public static String selected(Context context) {
        return preferences(context).getString(KEY, "");
    }

    public static void select(Context context, String pkg) {
        preferences(context).edit().putString(KEY, pkg).apply();
    }

    public static List<String> available(Context context) {
        List<String> packages = new ArrayList<>();
        for (String pkg : PACKAGES) {
            if (offersDataApi(context, pkg)) packages.add(pkg);
        }
        if (offersDataApi(context, WYN)) packages.add(WYN);
        if (offersDataApi(context, WYN_TEST)) packages.add(WYN_TEST);
        return packages;
    }

    static String host(Context context) {
        String selected = selected(context);
        if (!selected.isEmpty()) return offersDataApi(context, selected) ? selected : null;
        for (String pkg : PACKAGES) {
            if (offersDataApi(context, pkg)) return pkg;
        }
        return null;
    }

    private static boolean offersDataApi(Context context, String pkg) {
        try {
            return !context.getPackageManager().queryIntentServices(bind(pkg), 0).isEmpty();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static Intent bind(String pkg) {
        return new Intent(sharesAlerts(pkg) ? pkg + ".sharealerts.BIND" : ACTION_BIND).setPackage(pkg);
    }

    static Intent requestAccess(String pkg) {
        String action = sharesAlerts(pkg) ? pkg + ".sharealerts.REQUEST_ACCESS" : "com.wazemod.api.action.REQUEST_ACCESS";
        return new Intent(action).setPackage(pkg);
    }

    private static boolean sharesAlerts(String pkg) {
        return isWyn(pkg);
    }

    public static boolean isWyn(String pkg) {
        return WYN.equals(pkg) || WYN_TEST.equals(pkg);
    }
}
