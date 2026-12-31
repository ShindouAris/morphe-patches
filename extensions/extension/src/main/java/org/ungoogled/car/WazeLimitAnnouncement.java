package org.ungoogled.car;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.ungoogled.ui.NavMute;

import java.lang.ref.WeakReference;

/** Reads Waze's current and upcoming speed limits in the Maps phone and car sessions. */
public final class WazeLimitAnnouncement {
    private static final String KEY = "announce_waze_speed_limit";
    static final long STABLE_MS = 1_500L;
    private static final long SPEECH_MAX_AGE_MS = 3_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LimitChanges CHANGES = new LimitChanges();
    private static final UpcomingLimitChanges UPCOMING = new UpcomingLimitChanges();
    private static Object owner;
    private static String source;
    private static volatile WeakReference<Object> guidanceAudio = new WeakReference<>(null);
    private static volatile int queueToken;
    private static volatile long queuedAt;
    private static Runnable confirmation;

    private WazeLimitAnnouncement() { }

    public static boolean enabled(Context context) {
        return WazeModSource.preferences(context).getBoolean(KEY, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        WazeModSource.preferences(context).edit().putBoolean(KEY, enabled).apply();
        if (!enabled) MAIN.post(WazeLimitAnnouncement::reset);
    }

    /** Called on the client's worker in the same order as its disconnect events. */
    static void update(Context app, Object client, String pkg, int limit, int nextLimit) {
        if (!WazeModSource.isWaze(pkg) || !enabled(app)) return;
        long receivedAt = SystemClock.elapsedRealtime();
        MAIN.post(() -> {
            if (!enabled(app) || SystemClock.elapsedRealtime() - receivedAt > SPEECH_MAX_AGE_MS) return;
            if (!pkg.equals(source)) {
                reset();
                source = pkg;
            }
            owner = client;
            boolean currentChanged = CHANGES.observe(limit, receivedAt);
            boolean upcomingChanged = UPCOMING.observe(nextLimit);
            if (!currentChanged && !upcomingChanged) return;
            cancelConfirmation();
            invalidateQueuedSpeech();
            if (CHANGES.candidate == 0 && !UPCOMING.hasPendingChange()) return;
            confirmation = () -> {
                confirmation = null;
                int changed = CHANGES.confirm();
                int upcoming = UPCOMING.confirm();
                if ((changed == 0 && upcoming == 0) || !enabled(app) || NavMute.muted()) return;
                speak(app, changed, upcoming);
            };
            // The Data API publishes on changes. An unchanged limit need not send another sample.
            MAIN.postDelayed(confirmation, STABLE_MS);
        });
    }

    static void disconnected(Object client) {
        MAIN.post(() -> {
            if (owner == client) reset();
        });
    }

    /** Injected after Maps constructs its own voice guidance controller. */
    public static void onGuidanceAudio(Object controller) {
        guidanceAudio = new WeakReference<>(controller);
    }

    /** Replaced by the patch with a call into the stock voice queue. */
    public static void enqueue(Object controller, String text, int token) { }

    /** Called on Maps' serial audio executor just before a queued message would play. */
    public static boolean allowQueuedSpeech(int token) {
        return token == queueToken && SystemClock.elapsedRealtime() - queuedAt <= SPEECH_MAX_AGE_MS
                && !NavMute.muted();
    }

    private static void speak(Context context, int limit, int nextLimit) {
        Object controller = guidanceAudio.get();
        if (controller == null) return;
        try {
            String message = limit == 0 ? "" : format(context, "ua_waze_limit_current", limit);
            if (nextLimit != 0) {
                if (limit != 0) message += ". ";
                message += format(context, "ua_waze_limit_ahead", nextLimit);
            }
            queuedAt = SystemClock.elapsedRealtime();
            int token = invalidateQueuedSpeech();
            enqueue(controller, message, token);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("UA-WAZE", "Queuing speed limit in Maps voice guidance", failure);
        }
    }

    private static String format(Context context, String name, int limit) {
        int id = context.getResources().getIdentifier(name, "string", context.getPackageName());
        return context.getString(id, limit);
    }

    private static int invalidateQueuedSpeech() {
        // Token zero is reserved for unmodified Maps messages.
        int next = queueToken + 1;
        queueToken = next == 0 ? 1 : next;
        return queueToken;
    }

    private static void reset() {
        cancelConfirmation();
        CHANGES.reset();
        UPCOMING.reset();
        source = null;
        owner = null;
        invalidateQueuedSpeech();
    }

    private static void cancelConfirmation() {
        if (confirmation != null) {
            MAIN.removeCallbacks(confirmation);
            confirmation = null;
        }
    }

    static final class UpcomingLimitChanges {
        private int confirmed, candidate;

        boolean observe(int limit) {
            if (candidate == limit) return false;
            candidate = limit;
            return true;
        }

        boolean hasPendingChange() {
            return confirmed != candidate;
        }

        int confirm() {
            if (!hasPendingChange()) return 0;
            confirmed = candidate;
            return confirmed;
        }

        void reset() {
            confirmed = candidate = 0;
        }
    }

    static final class LimitChanges {
        private int current, candidate;
        private long unknownSince = -1;

        /** True when the caller needs to replace or cancel the confirmation timer. */
        boolean observe(int limit, long now) {
            int next = 0;
            if (limit < 10 || limit > 160) {
                if (unknownSince < 0) unknownSince = now;
            } else {
                if (unknownSince >= 0 && now - unknownSince >= 10_000L) current = 0;
                unknownSince = -1;
                if (limit != current) next = limit;
            }
            if (next == candidate) return false;
            candidate = next;
            return true;
        }

        /** Zero means silent, including the first stable reading after a feed starts. */
        int confirm() {
            if (candidate == 0) return 0;
            int previous = current;
            current = candidate;
            candidate = 0;
            return previous == 0 ? 0 : current;
        }

        void reset() {
            current = 0;
            candidate = 0;
            unknownSince = -1;
        }
    }
}
