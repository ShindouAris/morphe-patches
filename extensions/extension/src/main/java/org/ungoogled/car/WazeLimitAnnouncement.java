package org.ungoogled.car;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import org.ungoogled.ui.NavMute;
import org.ungoogled.ui.Vi;

import java.util.Locale;

/** Reads changes to Waze's current speed limit in the Maps phone and car sessions. */
public final class WazeLimitAnnouncement {
    private static final String KEY = "announce_waze_speed_limit";
    static final long STABLE_MS = 1_500L;
    private static final long SPEECH_MAX_AGE_MS = 3_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LimitChanges CHANGES = new LimitChanges();
    private static Object owner;
    private static String source;
    private static TextToSpeech speech;
    private static boolean ready;
    private static int generation;
    private static int pending;
    private static long pendingAt;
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
    static void update(Context app, Object client, String pkg, int limit) {
        if (!WazeModSource.isWaze(pkg) || !enabled(app)) return;
        long receivedAt = SystemClock.elapsedRealtime();
        MAIN.post(() -> {
            if (!enabled(app) || SystemClock.elapsedRealtime() - receivedAt > SPEECH_MAX_AGE_MS) return;
            if (!pkg.equals(source)) {
                reset();
                source = pkg;
            }
            owner = client;
            if (pending != limit) pending = 0;
            if (!CHANGES.observe(limit, receivedAt)) return;
            cancelConfirmation();
            if (CHANGES.candidate == 0) return;
            confirmation = () -> {
                confirmation = null;
                int changed = CHANGES.confirm();
                if (changed == 0 || !enabled(app) || NavMute.muted()) return;
                pending = changed;
                pendingAt = SystemClock.elapsedRealtime();
                if (speech == null) startSpeech(app);
                else if (ready) speak();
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

    private static void startSpeech(Context app) {
        int attempt = ++generation;
        try {
            speech = new TextToSpeech(app, status -> MAIN.post(() -> {
                if (attempt != generation || speech == null) return;
                if (status != TextToSpeech.SUCCESS || !enabled(app)) {
                    shutdownSpeech();
                    return;
                }
                try {
                    Locale language = Vi.on() ? Locale.forLanguageTag("vi-VN") : Locale.ENGLISH;
                    int supported = speech.setLanguage(language);
                    if (supported < TextToSpeech.LANG_AVAILABLE) {
                        shutdownSpeech();
                        return;
                    }
                    speech.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                    ready = true;
                    speak();
                } catch (RuntimeException failure) {
                    Log.w("UA-WAZE", "Configuring speed limit speech", failure);
                    shutdownSpeech();
                }
            }));
        } catch (RuntimeException failure) {
            Log.w("UA-WAZE", "Cannot initialize speed limit speech", failure);
            shutdownSpeech();
        }
    }

    private static void speak() {
        int limit = pending;
        pending = 0;
        if (limit == 0 || SystemClock.elapsedRealtime() - pendingAt > SPEECH_MAX_AGE_MS
                || NavMute.muted()) return;
        String message = Vi.on()
                ? "Giới hạn tốc độ " + limit + " ki lô mét trên giờ"
                : "Speed limit " + limit + " kilometers per hour";
        try {
            // Avoid clearing guidance already queued by the host or accumulating old limits.
            if (!speech.isSpeaking()) {
                speech.speak(message, TextToSpeech.QUEUE_ADD, null, "waze-limit-" + pendingAt);
            }
        } catch (RuntimeException failure) {
            Log.w("UA-WAZE", "Speaking speed limit", failure);
            shutdownSpeech();
        }
    }

    private static void reset() {
        cancelConfirmation();
        CHANGES.reset();
        source = null;
        owner = null;
        shutdownSpeech();
    }

    private static void cancelConfirmation() {
        if (confirmation != null) {
            MAIN.removeCallbacks(confirmation);
            confirmation = null;
        }
    }

    private static void shutdownSpeech() {
        generation++;
        pending = 0;
        ready = false;
        if (speech != null) {
            try {
                speech.shutdown();
            } catch (RuntimeException failure) {
                Log.w("UA-WAZE", "Closing speed limit speech", failure);
            } finally {
                speech = null;
            }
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
