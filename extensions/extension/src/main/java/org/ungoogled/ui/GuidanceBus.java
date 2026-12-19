package org.ungoogled.ui;

import android.util.Log;

/**
 * Dispatches Maps' live guided route updates to independent consumers (Android Auto and TurnPreview)
 * without coupling TurnPreview to Android Auto's Car App Library classes.
 */
public final class GuidanceBus {
    private static final String TAG = "UA-GUIDANCE";

    public interface Listener {
        void onGuidedRoute(Object guidedRoute);
    }

    private static volatile Listener carListener;
    private static volatile Listener turnPreviewListener;
    private static volatile Object lastRoute;
    private static final Object ROUTE_LOCK = new Object();
    private static volatile boolean retainLastRoute;

    private GuidanceBus() { }

    /** Called by Maps' guidance state publisher. */
    public static void publish(Object guidedRoute) {
        if (retainLastRoute || lastRoute != null) {
            synchronized (ROUTE_LOCK) {
                lastRoute = (guidedRoute != null && retainLastRoute) ? guidedRoute : null;
            }
        }
        dispatch(carListener, guidedRoute);
        dispatch(turnPreviewListener, guidedRoute);
    }

    /** Enables or disables retaining the latest guided route for late TurnPreview attachment. */
    public static void setRetainLastRoute(boolean retain) {
        synchronized (ROUTE_LOCK) {
            retainLastRoute = retain;
            if (!retain) {
                lastRoute = null;
            }
        }
    }

    public static void setCarListener(Listener listener) {
        carListener = listener;
    }

    public static void setTurnPreviewListener(Listener listener) {
        turnPreviewListener = listener;
        if (listener != null) {
            dispatch(listener, lastRoute);
        }
    }

    public static void clearTurnPreviewListener(Listener listener) {
        if (turnPreviewListener == listener) {
            turnPreviewListener = null;
        }
    }

    private static void dispatch(Listener listener, Object guidedRoute) {
        if (listener == null) return;
        try {
            listener.onGuidedRoute(guidedRoute);
        } catch (RuntimeException | LinkageError e) {
            Log.w(TAG, "Guidance listener failed", e);
        }
    }
}
