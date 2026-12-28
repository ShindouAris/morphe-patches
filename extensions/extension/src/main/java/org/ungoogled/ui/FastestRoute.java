package org.ungoogled.ui;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.ungoogled.car.CarVehicle;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;

/**
 * Runtime half of the "Fastest route" patch (phone only, DRIVE + TWO_WHEELER).
 *
 * Keeps a pure Java decision engine (preview selection, active navigation auto-switch,
 * jam detection, and bounded proactive Trip Update scheduling) separated from the cached
 * reflection bridge into Maps' obfuscated classes so the rules are fully unit-testable on JVM.
 *
 * Never statically references j$.* or obfuscated Maps types.
 */
public final class FastestRoute {
    private static final String TAG = "UA-FASTEST";

    public static final String KEY_ENABLED = "fastest_route_enabled";
    public static final String KEY_MIN_SAVINGS_MIN = "fastest_route_min_savings_min";
    public static final String KEY_PROACTIVE_CHECK = "fastest_route_proactive_check";

    public static final int DEFAULT_MIN_SAVINGS_MIN = 2;
    public static final int[] MIN_SAVINGS_VALUES = {0, 1, 2, 3, 5};
    public static final String[] MIN_SAVINGS_LABELS = {"Any faster", "1 min", "2 min", "3 min", "5 min"};

    static final int MODE_DRIVE = 0;
    static final int MODE_MIXED = 6;
    static final int MODE_TWO_WHEELER = 9;

    static final int MIN_REMAINING_METERS = 1500;
    static final int MIN_NEXT_MANEUVER_METERS = 150;
    static final long SWITCH_COOLDOWN_MS = 90_000L;
    static final long FAILED_SWITCH_COOLDOWN_MS = 15_000L;
    static final long POST_SWITCH_PROACTIVE_QUIET_MS = 60_000L;
    static final long PERIODIC_CHECK_MS = 120_000L;
    static final long JAM_CHECK_MS = 60_000L;
    static final long MAX_BACKOFF_MS = 300_000L;
    static final int ANY_MIN_SAVINGS_SEC = 15;
    static final long FRESH_TRIP_UPDATE_WINDOW_MS = 5_000L;

    static final double JAM_CRUISE_SPEED_MPS = 5.0;
    static final double JAM_SLOW_SPEED_MPS = 2.5;
    static final double JAM_RECOVERY_SPEED_MPS = 3.5;
    static final long JAM_SLOW_DURATION_MS = 40_000L;
    static final long JAM_ETA_JUMP_MS = 90_000L;
    static final long JAM_ETA_WINDOW_MS = 180_000L;

    private static volatile Context appContext;
    private static volatile boolean enabled;
    private static volatile int minSavingsMinutes = DEFAULT_MIN_SAVINGS_MIN;
    private static volatile boolean proactiveCheck;

    private static final Object NAV_LOCK = new Object();
    private static final NavigationEngine NAV_ENGINE = new NavigationEngine();

    private static volatile PreviewBridge previewBridge;
    private static volatile NavBridge navBridge;
    private static volatile boolean previewReflectFailed;
    private static volatile boolean navReflectFailed;

    private FastestRoute() {}

    // ---- preferences & configuration ---------------------------------------

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(Shapes.PREFS, Context.MODE_PRIVATE);
    }

    public static void init(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        appContext = app != null ? app : c;
        SharedPreferences p = prefs(appContext);
        enabled = Shapes.fastestRoutePatched() && p.getBoolean(KEY_ENABLED, false);
        minSavingsMinutes = sanitizeMinSavings(p.getInt(KEY_MIN_SAVINGS_MIN, DEFAULT_MIN_SAVINGS_MIN));
        proactiveCheck = p.getBoolean(KEY_PROACTIVE_CHECK, false);
    }

    public static boolean enabled(Context c) {
        if (!Shapes.fastestRoutePatched()) return false;
        boolean v = prefs(c).getBoolean(KEY_ENABLED, false);
        enabled = v;
        return v;
    }

    public static void setEnabled(Context c, boolean on) {
        Context app = c.getApplicationContext();
        if (app != null) appContext = app;
        prefs(c).edit().putBoolean(KEY_ENABLED, on).commit();
        enabled = Shapes.fastestRoutePatched() && on;
        if (!on) {
            synchronized (NAV_LOCK) {
                NAV_ENGINE.reset();
            }
        }
    }

    public static int minSavingsMinutes(Context c) {
        int v = sanitizeMinSavings(prefs(c).getInt(KEY_MIN_SAVINGS_MIN, DEFAULT_MIN_SAVINGS_MIN));
        minSavingsMinutes = v;
        return v;
    }

    public static void setMinSavingsMinutes(Context c, int minutes) {
        Context app = c.getApplicationContext();
        if (app != null) appContext = app;
        int v = sanitizeMinSavings(minutes);
        prefs(c).edit().putInt(KEY_MIN_SAVINGS_MIN, v).commit();
        minSavingsMinutes = v;
    }

    public static int minSavingsIndex(int minutes) {
        for (int i = 0; i < MIN_SAVINGS_VALUES.length; i++) {
            if (MIN_SAVINGS_VALUES[i] == minutes) return i;
        }
        return 2; // 2 min default
    }

    public static boolean proactiveCheck(Context c) {
        boolean v = prefs(c).getBoolean(KEY_PROACTIVE_CHECK, false);
        proactiveCheck = v;
        return v;
    }

    public static void setProactiveCheck(Context c, boolean on) {
        Context app = c.getApplicationContext();
        if (app != null) appContext = app;
        prefs(c).edit().putBoolean(KEY_PROACTIVE_CHECK, on).commit();
        proactiveCheck = on;
    }

    private static int sanitizeMinSavings(int minutes) {
        for (int allowed : MIN_SAVINGS_VALUES) {
            if (allowed == minutes) return minutes;
        }
        return DEFAULT_MIN_SAVINGS_MIN;
    }

    private static boolean isCarProjectionActive() {
        try {
            if (CarVehicle.mode() != 0) return true;
        } catch (Throwable ignored) {}
        try {
            Context c = appContext;
            if (c != null) {
                UiModeManager um = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
                if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_CAR) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isActiveOnPhone() {
        return Shapes.fastestRoutePatched() && enabled && !isCarProjectionActive();
    }

    // ---- pure testable rules -----------------------------------------------

    static boolean isSupportedTravelMode(int protoValue) {
        return protoValue == MODE_DRIVE || protoValue == MODE_TWO_WHEELER;
    }

    static boolean isSupportedTravelModeName(String enumName) {
        return "DRIVE".equals(enumName) || "TWO_WHEELER".equals(enumName);
    }

    static final class PreviewCandidate {
        final int tripIndex;
        final int durationSec;
        final int distanceMeters;

        PreviewCandidate(int tripIndex, int durationSec, int distanceMeters) {
            this.tripIndex = tripIndex;
            this.durationSec = durationSec;
            this.distanceMeters = distanceMeters;
        }
    }

    static final class PreviewSelection {
        final int selectedIndex;
        final int savedSec;
        final boolean changed;

        PreviewSelection(int selectedIndex, int savedSec, boolean changed) {
            this.selectedIndex = selectedIndex;
            this.savedSec = savedSec;
            this.changed = changed;
        }
    }

    static PreviewSelection selectBestPreview(PreviewCandidate[] candidates, int defaultIndex) {
        if (candidates == null || candidates.length < 2) {
            return new PreviewSelection(defaultIndex, 0, false);
        }
        PreviewCandidate defaultCand = null;
        for (PreviewCandidate c : candidates) {
            if (c != null && c.tripIndex == defaultIndex) {
                defaultCand = c;
                break;
            }
        }

        PreviewCandidate best = null;
        for (PreviewCandidate c : candidates) {
            if (c == null || c.durationSec <= 0) continue;
            if (best == null || isBetterPreviewCandidate(c, best, defaultIndex)) {
                best = c;
            }
        }

        if (best == null || best.tripIndex == defaultIndex) {
            return new PreviewSelection(defaultIndex, 0, false);
        }
        int savedSec = 0;
        if (defaultCand != null && defaultCand.durationSec > best.durationSec) {
            savedSec = defaultCand.durationSec - best.durationSec;
        }
        return new PreviewSelection(best.tripIndex, savedSec, true);
    }

    private static boolean isBetterPreviewCandidate(
            PreviewCandidate cand, PreviewCandidate best, int defaultIndex) {
        if (cand.durationSec != best.durationSec) {
            return cand.durationSec < best.durationSec;
        }
        if (cand.distanceMeters > 0 && best.distanceMeters > 0
                && cand.distanceMeters != best.distanceMeters) {
            return cand.distanceMeters < best.distanceMeters;
        }
        if (cand.tripIndex == defaultIndex) return true;
        if (best.tripIndex == defaultIndex) return false;
        return cand.distanceMeters > 0 && best.distanceMeters <= 0;
    }

    static final class NavRouteSnapshot {
        final String uuid;
        final int remainingSec;
        final boolean valid;

        NavRouteSnapshot(String uuid, int remainingSec, boolean valid) {
            this.uuid = uuid;
            this.remainingSec = remainingSec;
            this.valid = valid;
        }
    }

    static final class NavTickInput {
        final long nowMs;
        final boolean supportedMode;
        final boolean onRoute;
        final boolean completed;
        final boolean offlineOrPaused;
        final boolean requestInFlight;
        final boolean supportsTripUpdates;
        final int remainingMeters;
        final int nextManeuverMeters;
        final double speedMps;
        final String currentUuid;
        final int currentRemainingSec;
        final NavRouteSnapshot[] alternates;
        final long lastTripUpdateMs;
        final long stockIntervalMs;

        NavTickInput(
                long nowMs,
                boolean supportedMode,
                boolean onRoute,
                boolean completed,
                boolean offlineOrPaused,
                boolean requestInFlight,
                boolean supportsTripUpdates,
                int remainingMeters,
                int nextManeuverMeters,
                double speedMps,
                String currentUuid,
                int currentRemainingSec,
                NavRouteSnapshot[] alternates,
                long lastTripUpdateMs,
                long stockIntervalMs) {
            this.nowMs = nowMs;
            this.supportedMode = supportedMode;
            this.onRoute = onRoute;
            this.completed = completed;
            this.offlineOrPaused = offlineOrPaused;
            this.requestInFlight = requestInFlight;
            this.supportsTripUpdates = supportsTripUpdates;
            this.remainingMeters = remainingMeters;
            this.nextManeuverMeters = nextManeuverMeters;
            this.speedMps = speedMps;
            this.currentUuid = currentUuid;
            this.currentRemainingSec = currentRemainingSec;
            this.alternates = alternates;
            this.lastTripUpdateMs = lastTripUpdateMs;
            this.stockIntervalMs = stockIntervalMs;
        }
    }

    static final class NavDecision {
        static final NavDecision NONE = new NavDecision(null, 0, false);

        final String switchToUuid;
        final int savedSec;
        final boolean triggerProactiveCheck;

        NavDecision(String switchToUuid, int savedSec, boolean triggerProactiveCheck) {
            this.switchToUuid = switchToUuid;
            this.savedSec = savedSec;
            this.triggerProactiveCheck = triggerProactiveCheck;
        }
    }

    static final class JamDetector {
        private boolean everMovedFast;
        private long slowSinceMs = -1L;
        private long etaWindowStartMs = -1L;
        private long etaBaselineArrivalMs = -1L;

        void reset() {
            everMovedFast = false;
            slowSinceMs = -1L;
            etaWindowStartMs = -1L;
            etaBaselineArrivalMs = -1L;
        }

        void resetEtaBaseline() {
            etaWindowStartMs = -1L;
            etaBaselineArrivalMs = -1L;
        }

        boolean update(long nowMs, double speedMps, int remainingSec) {
            boolean speedJam = false;
            if (!Double.isNaN(speedMps)) {
                if (speedMps >= JAM_CRUISE_SPEED_MPS) {
                    everMovedFast = true;
                    slowSinceMs = -1L;
                } else if (everMovedFast) {
                    if (speedMps < JAM_SLOW_SPEED_MPS) {
                        if (slowSinceMs < 0L) {
                            slowSinceMs = nowMs;
                        }
                    } else if (speedMps >= JAM_RECOVERY_SPEED_MPS) {
                        slowSinceMs = -1L;
                    }
                    // Speeds in [2.5, 3.5) keep any active slowSinceMs without starting a new timer.
                    if (slowSinceMs >= 0L && nowMs - slowSinceMs >= JAM_SLOW_DURATION_MS) {
                        speedJam = true;
                    }
                }
            }

            boolean etaJam = false;
            if (remainingSec > 0) {
                long arrivalMs = nowMs + remainingSec * 1000L;
                if (etaBaselineArrivalMs < 0L
                        || etaWindowStartMs < 0L
                        || nowMs - etaWindowStartMs > JAM_ETA_WINDOW_MS
                        || arrivalMs < etaBaselineArrivalMs) {
                    etaBaselineArrivalMs = arrivalMs;
                    etaWindowStartMs = nowMs;
                } else if (arrivalMs - etaBaselineArrivalMs >= JAM_ETA_JUMP_MS) {
                    etaJam = true;
                }
            }

            return speedJam || etaJam;
        }
    }

    static final class NavigationEngine {
        private long lastSwitchMs = -1L;
        private long lastFailedSwitchMs = -1L;
        private long lastProactiveAttemptMs = -1L;
        private int consecutiveFailures;
        private long freshTripUpdateAtMs = -1L;
        private String pendingAnyUuid;
        private int pendingAnyStreak;
        private final JamDetector jamDetector = new JamDetector();

        void reset() {
            lastSwitchMs = -1L;
            lastFailedSwitchMs = -1L;
            lastProactiveAttemptMs = -1L;
            consecutiveFailures = 0;
            freshTripUpdateAtMs = -1L;
            pendingAnyUuid = null;
            pendingAnyStreak = 0;
            jamDetector.reset();
        }

        void recordTripUpdateSuccess(long nowMs) {
            consecutiveFailures = 0;
            freshTripUpdateAtMs = nowMs;
            lastProactiveAttemptMs = -1L;
        }

        void recordTripUpdateFailure() {
            if (consecutiveFailures < 10) {
                consecutiveFailures++;
            }
        }

        void recordSwitchSucceeded(long nowMs) {
            lastSwitchMs = nowMs;
            lastFailedSwitchMs = -1L;
            pendingAnyUuid = null;
            pendingAnyStreak = 0;
            jamDetector.resetEtaBaseline();
        }

        void recordSwitchFailed(long nowMs) {
            lastFailedSwitchMs = nowMs;
            pendingAnyUuid = null;
            pendingAnyStreak = 0;
        }

        long getLastSwitchMs() {
            return lastSwitchMs;
        }

        int getConsecutiveFailures() {
            return consecutiveFailures;
        }

        NavDecision evaluate(
                NavTickInput in,
                boolean isEnabled,
                boolean isProactiveEnabled,
                int minSavingsMin) {
            if (!isEnabled || !in.supportedMode || !in.onRoute || in.completed || in.currentRemainingSec <= 0) {
                pendingAnyUuid = null;
                pendingAnyStreak = 0;
                return NavDecision.NONE;
            }

            boolean jamDetected = jamDetector.update(in.nowMs, in.speedMps, in.currentRemainingSec);

            if (in.remainingMeters >= MIN_REMAINING_METERS
                    && in.nextManeuverMeters >= MIN_NEXT_MANEUVER_METERS
                    && (lastSwitchMs < 0L || in.nowMs - lastSwitchMs >= SWITCH_COOLDOWN_MS)
                    && (lastFailedSwitchMs < 0L || in.nowMs - lastFailedSwitchMs >= FAILED_SWITCH_COOLDOWN_MS)
                    && in.alternates != null
                    && in.alternates.length > 0) {
                NavRouteSnapshot bestAlt = null;
                int bestSavedSec = 0;
                for (NavRouteSnapshot alt : in.alternates) {
                    if (alt == null || !alt.valid || alt.remainingSec <= 0
                            || alt.uuid == null || alt.uuid.isEmpty()
                            || alt.uuid.equals(in.currentUuid)) {
                        continue;
                    }
                    int saved = in.currentRemainingSec - alt.remainingSec;
                    if (saved > bestSavedSec) {
                        bestSavedSec = saved;
                        bestAlt = alt;
                    }
                }

                int requiredSec = minSavingsMin <= 0 ? ANY_MIN_SAVINGS_SEC : minSavingsMin * 60;
                if (bestAlt != null && bestSavedSec >= requiredSec) {
                    if (minSavingsMin <= 0) {
                        boolean freshUpdate = freshTripUpdateAtMs >= 0L
                                && in.nowMs - freshTripUpdateAtMs <= FRESH_TRIP_UPDATE_WINDOW_MS;
                        boolean sustained = bestAlt.uuid.equals(pendingAnyUuid) && pendingAnyStreak >= 1;
                        if (!freshUpdate && !sustained) {
                            pendingAnyUuid = bestAlt.uuid;
                            pendingAnyStreak = 1;
                            return maybeProactiveCheck(in, isProactiveEnabled, jamDetected);
                        }
                    }
                    pendingAnyUuid = null;
                    pendingAnyStreak = 0;
                    // Commit lastSwitchMs and reset ETA baseline only after Lbmcb.A succeeds.
                    return new NavDecision(bestAlt.uuid, bestSavedSec, false);
                } else {
                    pendingAnyUuid = null;
                    pendingAnyStreak = 0;
                }
            } else {
                pendingAnyUuid = null;
                pendingAnyStreak = 0;
            }

            return maybeProactiveCheck(in, isProactiveEnabled, jamDetected);
        }

        private NavDecision maybeProactiveCheck(NavTickInput in, boolean isProactiveEnabled, boolean jamDetected) {
            if (!isProactiveEnabled
                    || !in.supportsTripUpdates
                    || in.offlineOrPaused
                    || in.requestInFlight
                    || in.remainingMeters < MIN_REMAINING_METERS
                    || in.nextManeuverMeters < MIN_NEXT_MANEUVER_METERS
                    || (lastSwitchMs >= 0L && in.nowMs - lastSwitchMs < POST_SWITCH_PROACTIVE_QUIET_MS)
                    || in.lastTripUpdateMs < 0L) {
                return NavDecision.NONE;
            }

            long effectiveInterval;
            if (consecutiveFailures > 0) {
                effectiveInterval = Math.min(MAX_BACKOFF_MS, PERIODIC_CHECK_MS << Math.min(consecutiveFailures, 2));
            } else {
                effectiveInterval = jamDetected ? JAM_CHECK_MS : PERIODIC_CHECK_MS;
            }

            long elapsed = in.nowMs - in.lastTripUpdateMs;
            if (elapsed >= effectiveInterval
                    && (in.stockIntervalMs <= 0L || elapsed < in.stockIntervalMs)
                    && (lastProactiveAttemptMs < 0L || in.nowMs - lastProactiveAttemptMs >= effectiveInterval)) {
                lastProactiveAttemptMs = in.nowMs;
                return new NavDecision(null, 0, true);
            }
            return NavDecision.NONE;
        }
    }

    static String formatToastMessage(boolean isSwitch, int savedSec, boolean vietnamese) {
        if (savedSec >= 60) {
            int mins = Math.max(1, Math.round(savedSec / 60f));
            if (vietnamese) {
                return (isSwitch ? "Đã chuyển tuyến nhanh hơn (-" : "Đã chọn tuyến nhanh hơn (-")
                        + mins + " phút)";
            }
            return (isSwitch ? "Switched to faster route (-" : "Selected faster route (-")
                    + mins + " min)";
        }
        if (vietnamese) {
            return isSwitch ? "Đã chuyển tuyến nhanh hơn (-<1 phút)" : "Đã chọn tuyến nhanh hơn (-<1 phút)";
        }
        return isSwitch ? "Switched to faster route (-<1 min)" : "Selected faster route (-<1 min)";
    }

    // ---- bytecode hook entrypoints -----------------------------------------

    /** Hooked at start of Lyfk.i(Layje)Z. */
    public static boolean shouldDisableEcoRouting() {
        return isActiveOnPhone();
    }

    /** Hooked right after Lwww.b.contains(Lwwt.e) in Laeac.bS(Lcqlj, Lwww)V. */
    public static boolean filterEcoFlag(boolean original) {
        return isActiveOnPhone() ? false : original;
    }

    /** Hooked right after Lwtz.f(Lwvp, Map) in Lwuu.k(...). */
    public static void onDirectionsPreview(Object lwvp, Object lwveList) {
        if (!isActiveOnPhone() || lwvp == null || lwveList == null) return;
        try {
            PreviewBridge b = previewBridge();
            if (b == null) return;
            Object lybn = b.lwvpGetResponse.invoke(lwvp);
            if (lybn == null) return;
            int tripCount = (Integer) b.lybnTripCount.invoke(lybn);
            if (tripCount < 2) return;

            int requestedMode = -1;
            try {
                Object req = b.lwvpGetRequest.invoke(lwvp);
                if (req != null) {
                    Object modeWrap = b.cqjzModeInfo.get(req);
                    if (modeWrap != null) {
                        requestedMode = b.cjfoMode.getInt(modeWrap);
                    }
                }
            } catch (Throwable ignored) {}

            int toastSavedSec = 0;
            for (Object lwve : (Iterable<?>) lwveList) {
                if (lwve == null) continue;
                try {
                    List<?> indices = readCandidateIndices(b, lwve);
                    if (indices == null || indices.size() < 2) continue;

                    int defaultIdx = b.lwveDefaultIdx.getInt(lwve);
                    List<PreviewCandidate> candidates = new ArrayList<>(indices.size());
                    int groupMode = -1;
                    boolean groupUnsupported = false;

                    for (Object item : indices) {
                        if (!(item instanceof Integer)) continue;
                        int tripIdx = (Integer) item;
                        if (tripIdx < 0 || tripIdx >= tripCount) continue;
                        Object trip = b.lybnGetTrip.invoke(lybn, tripIdx);
                        if (trip == null) continue;
                        Object summary = b.cqslSummary.invoke(trip);
                        if (summary == null) continue;
                        int mode = b.cjdwMode.getInt(summary);
                        if (!isSupportedTravelMode(mode)) {
                            groupUnsupported = true;
                            break;
                        }
                        groupMode = mode;

                        Object durObj = b.liveDuration.invoke(null, trip);
                        int durSec = durObj != null ? b.cbolSeconds.getInt(durObj) : -1;
                        int distMeters = -1;
                        Object distObj = b.cjdwDistance.get(summary);
                        if (distObj != null) {
                            distMeters = b.ciznMeters.getInt(distObj);
                        }
                        candidates.add(new PreviewCandidate(tripIdx, durSec, distMeters));
                    }

                    if (groupUnsupported || candidates.size() < 2) continue;

                    PreviewSelection sel = selectBestPreview(
                            candidates.toArray(new PreviewCandidate[0]), defaultIdx);
                    if (sel.changed) {
                        b.lwveSetSelectedIdx.invoke(lwve, sel.selectedIndex);
                        Log.i(TAG, "Preview auto-selected trip " + sel.selectedIndex
                                + " (was " + defaultIdx + ", saved " + sel.savedSec + "s, mode=" + groupMode + ")");
                        if (sel.savedSec > 0
                                && (groupMode == requestedMode
                                    || (requestedMode == MODE_MIXED && toastSavedSec == 0)
                                    || (requestedMode < 0 && toastSavedSec == 0))) {
                            toastSavedSec = sel.savedSec;
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Preview group selection failed", t);
                }
            }

            if (toastSavedSec > 0) {
                showToast(formatToastMessage(false, toastSavedSec, Vi.on()));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Preview route selection failed", t);
        }
    }

    /** Hooked at start of Lbmcb.z(Lycm, Lcnaq, Z)Z. */
    public static void onNavigationStart() {
        synchronized (NAV_LOCK) {
            NAV_ENGINE.reset();
        }
    }

    /** Hooked at start of Lbmcb.c(Z)V. */
    public static void onNavigationStop() {
        synchronized (NAV_LOCK) {
            NAV_ENGINE.reset();
        }
    }

    /** Hooked at start of Lbmca.a(Throwable)V and "Trip update failed" branch of Lbmca.b(Object)V. */
    public static void onTripUpdateFailed() {
        synchronized (NAV_LOCK) {
            NAV_ENGINE.recordTripUpdateFailure();
        }
    }

    /** Hooked right after Trip Update succeeds in Lbmca.b(Object)V. */
    public static void onTripUpdateSuccess(Object lbmcb) {
        if (lbmcb == null) return;
        try {
            NavBridge b = navBridge();
            if (b == null) return;
            long nowMs = readClockMs(b, lbmcb);
            synchronized (NAV_LOCK) {
                NAV_ENGINE.recordTripUpdateSuccess(nowMs);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Trip update success handler failed", t);
        }
    }

    /** Hooked at start of Lbmcb.q(Lajeb)V (runs on Laypq.p NavigationInternal thread). */
    public static void onNavigationTick(Object lbmcb, Object location) {
        if (!isActiveOnPhone() || lbmcb == null || location == null) return;
        try {
            NavBridge b = navBridge();
            if (b == null) return;
            evaluateAndApplyNav(b, lbmcb, location);
        } catch (Throwable t) {
            Log.w(TAG, "Navigation tick handler failed", t);
        }
    }

    private static void evaluateAndApplyNav(NavBridge b, Object lbmcb, Object location)
            throws Exception {
        Object state = b.lbmcbGetState.invoke(lbmcb);
        if (state == null) return;

        // Guard before Lbmgt.d(), which indexes this.c without checking emptiness.
        List<?> allProgress = (List<?>) b.lbmgtAll.get(state);
        if (allProgress == null || allProgress.isEmpty()) return;

        Object currentProgress = b.lbmgtCurrent.invoke(state);
        if (currentProgress == null) return;

        Object currentRoute = b.blvbRoute.get(currentProgress);
        if (currentRoute == null) return;

        Object modeEnum = b.ycjMode.get(currentRoute);
        boolean supportedMode = modeEnum instanceof Enum<?> && isSupportedTravelModeName(((Enum<?>) modeEnum).name());
        boolean supportsTripUpdates = false;
        try {
            supportsTripUpdates = Boolean.TRUE.equals(b.ycjSupportsTripUpdates.invoke(currentRoute));
        } catch (Throwable ignored) {}
        boolean onRoute = b.blvbOnRoute.getBoolean(currentProgress);
        boolean completed = b.blvbCompleted.getBoolean(currentProgress);
        int remainingMeters = b.blvbRemainingMeters.getInt(currentProgress);
        int nextMeters = b.blvbNextStepMeters.getInt(currentProgress);
        String currentUuid = (String) b.ycjUuid.get(currentRoute);
        int currentSec = readRemainingSeconds(b, currentProgress);

        NavRouteSnapshot[] alternates = null;
        if (allProgress.size() > 1) {
            List<NavRouteSnapshot> alts = new ArrayList<>(allProgress.size() - 1);
            for (Object p : allProgress) {
                if (p == null || p == currentProgress) continue;
                Object r = b.blvbRoute.get(p);
                if (r == null) continue;
                boolean altOnRoute = b.blvbOnRoute.getBoolean(p);
                boolean altCompleted = b.blvbCompleted.getBoolean(p);
                int altRemainingMeters = b.blvbRemainingMeters.getInt(p);
                Object altModeEnum = b.ycjMode.get(r);
                boolean altModeSupported = altModeEnum instanceof Enum<?>
                        && isSupportedTravelModeName(((Enum<?>) altModeEnum).name());
                String uuid = (String) b.ycjUuid.get(r);
                int sec = readRemainingSeconds(b, p);
                boolean valid = altOnRoute && !altCompleted && altRemainingMeters > 0
                        && altModeSupported && sec > 0;
                if (valid && uuid != null && !uuid.isEmpty()) {
                    alts.add(new NavRouteSnapshot(uuid, sec, true));
                }
            }
            alternates = alts.toArray(new NavRouteSnapshot[0]);
        }

        long nowMs = readClockMs(b, lbmcb);
        long lastTripUpdateMs = b.lbmcbLastTripUpdateMs.getLong(lbmcb);
        long stockIntervalMs = b.lbmcbStockIntervalMs.getLong(lbmcb);
        boolean offlineOrPaused = b.lbmcbOfflineOrPaused.getBoolean(lbmcb);
        boolean inFlight = isFuturePending(b.lbmcbRerouteFuture.get(lbmcb))
                || isFuturePending(b.lbmcbTripUpdateFuture.get(lbmcb));
        double speedMps = readSpeedMps(b, location);

        NavTickInput input = new NavTickInput(
                nowMs,
                supportedMode,
                onRoute,
                completed,
                offlineOrPaused,
                inFlight,
                supportsTripUpdates,
                remainingMeters,
                nextMeters,
                speedMps,
                currentUuid,
                currentSec,
                alternates,
                lastTripUpdateMs,
                stockIntervalMs);

        NavDecision decision;
        synchronized (NAV_LOCK) {
            decision = NAV_ENGINE.evaluate(input, isActiveOnPhone(), proactiveCheck, minSavingsMinutes);
        }

        if (decision.switchToUuid != null) {
            boolean switched = false;
            try {
                Object result = b.lbmcbSwitchRoute.invoke(lbmcb, decision.switchToUuid);
                switched = Boolean.TRUE.equals(result);
            } catch (Throwable t) {
                Log.w(TAG, "Switch route call failed for " + decision.switchToUuid, t);
            }
            if (switched) {
                synchronized (NAV_LOCK) {
                    NAV_ENGINE.recordSwitchSucceeded(nowMs);
                }
                Log.i(TAG, "Switched active route to " + decision.switchToUuid
                        + " (saved " + decision.savedSec + "s)");
                showToast(formatToastMessage(true, decision.savedSec, Vi.on()));
            } else {
                synchronized (NAV_LOCK) {
                    NAV_ENGINE.recordSwitchFailed(nowMs);
                }
            }
        } else if (decision.triggerProactiveCheck && location != null) {
            try {
                b.lbmcbTripUpdate.invoke(lbmcb, location, null);
                Log.i(TAG, "Triggered silent proactive Trip Update (remaining=" + remainingMeters + "m)");
            } catch (Throwable t) {
                Log.w(TAG, "Proactive Trip Update call failed", t);
            }
        }
    }

    private static List<?> readCandidateIndices(PreviewBridge b, Object lwve) throws Exception {
        Object builder = b.lwveBuilderIndices.get(lwve);
        if (builder != null) {
            if (b.immutableListBuilderBuild == null) {
                b.immutableListBuilderBuild = method(builder.getClass(), "h");
            }
            Object built = b.immutableListBuilderBuild.invoke(builder);
            if (built instanceof List<?>) return (List<?>) built;
        }
        Object list = b.lwveIndices.get(lwve);
        return list instanceof List<?> ? (List<?>) list : null;
    }

    private static boolean isFuturePending(Object maybeFuture) {
        return maybeFuture instanceof Future<?> && !((Future<?>) maybeFuture).isDone();
    }

    private static long readClockMs(NavBridge b, Object lbmcb) throws Exception {
        Object clock = b.lbmcbClock.get(lbmcb);
        if (clock == null) return System.currentTimeMillis();
        if (b.clockMillis == null) {
            b.clockMillis = method(clock.getClass(), "a");
        }
        return (Long) b.clockMillis.invoke(clock);
    }

    private static int readRemainingSeconds(NavBridge b, Object blvb) throws Exception {
        Object pair = b.blvbRemainingDuration.get(blvb);
        if (pair == null) return -1;
        if (b.lybmDuration == null) {
            b.lybmDuration = method(pair.getClass(), "a");
        }
        Object duration = b.lybmDuration.invoke(pair);
        if (duration == null) return -1;
        if (b.durationGetSeconds == null) {
            b.durationGetSeconds = method(duration.getClass(), "getSeconds");
        }
        long sec = (Long) b.durationGetSeconds.invoke(duration);
        return sec > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sec;
    }

    private static double readSpeedMps(NavBridge b, Object location) {
        if (location == null) return Double.NaN;
        try {
            if (b.lajebSpeed == null) {
                b.lajebSpeed = field(location.getClass(), "j");
            }
            Object opt = b.lajebSpeed.get(location);
            if (opt == null) return Double.NaN;
            if (b.optDoublePresent == null) {
                Class<?> optClass = opt.getClass();
                b.optDoublePresent = method(optClass, "isPresent");
                b.optDoubleGet = method(optClass, "getAsDouble");
            }
            if (!Boolean.TRUE.equals(b.optDoublePresent.invoke(opt))) return Double.NaN;
            return (Double) b.optDoubleGet.invoke(opt);
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    private static void showToast(String message) {
        Context c = appContext;
        if (c == null || message == null || message.isEmpty()) return;
        Runnable task = () -> {
            try {
                Toast.makeText(c, message, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Log.w(TAG, "Toast failed", t);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            new Handler(Looper.getMainLooper()).post(task);
        }
    }

    // ---- cached reflection bridges -----------------------------------------

    private static PreviewBridge previewBridge() {
        PreviewBridge b = previewBridge;
        if (b != null) return b;
        if (previewReflectFailed) return null;
        synchronized (FastestRoute.class) {
            if (previewBridge != null) return previewBridge;
            if (previewReflectFailed) return null;
            try {
                previewBridge = new PreviewBridge();
                return previewBridge;
            } catch (Throwable t) {
                previewReflectFailed = true;
                Log.w(TAG, "Failed to initialize preview reflection bridge", t);
                return null;
            }
        }
    }

    private static NavBridge navBridge() {
        NavBridge b = navBridge;
        if (b != null) return b;
        if (navReflectFailed) return null;
        synchronized (FastestRoute.class) {
            if (navBridge != null) return navBridge;
            if (navReflectFailed) return null;
            try {
                navBridge = new NavBridge();
                return navBridge;
            } catch (Throwable t) {
                navReflectFailed = true;
                Log.w(TAG, "Failed to initialize navigation reflection bridge", t);
                return null;
            }
        }
    }

    private static final class PreviewBridge {
        final Method lwvpGetResponse;
        final Method lwvpGetRequest;
        final Field cqjzModeInfo;
        final Field cjfoMode;
        final Field lwveDefaultIdx;
        final Field lwveBuilderIndices;
        final Field lwveIndices;
        final Method lwveSetSelectedIdx;
        final Method lybnTripCount;
        final Method lybnGetTrip;
        final Method cqslSummary;
        final Field cjdwMode;
        final Field cjdwDistance;
        final Field ciznMeters;
        final Method liveDuration;
        final Field cbolSeconds;
        volatile Method immutableListBuilderBuild;

        PreviewBridge() throws Exception {
            ClassLoader cl = FastestRoute.class.getClassLoader();
            Class<?> lwvp = Class.forName("wvp", false, cl);
            Class<?> cqjz = Class.forName("cqjz", false, cl);
            Class<?> cjfo = Class.forName("cjfo", false, cl);
            Class<?> lwve = Class.forName("wve", false, cl);
            Class<?> lybn = Class.forName("ybn", false, cl);
            Class<?> lcqsl = Class.forName("cqsl", false, cl);
            Class<?> lcjdw = Class.forName("cjdw", false, cl);
            Class<?> lcizn = Class.forName("cizn", false, cl);
            Class<?> laatb = Class.forName("aatb", false, cl);
            Class<?> lcbol = Class.forName("cbol", false, cl);

            lwvpGetResponse = method(lwvp, "b");
            lwvpGetRequest = method(lwvp, "n");
            cqjzModeInfo = field(cqjz, "f");
            cjfoMode = field(cjfo, "c");
            lwveDefaultIdx = field(lwve, "c");
            lwveBuilderIndices = field(lwve, "e");
            lwveIndices = field(lwve, "f");
            lwveSetSelectedIdx = method(lwve, "k", int.class);
            lybnTripCount = method(lybn, "c");
            lybnGetTrip = method(lybn, "x", int.class);
            cqslSummary = method(lcqsl, "A");
            cjdwMode = field(lcjdw, "c");
            cjdwDistance = field(lcjdw, "e");
            ciznMeters = field(lcizn, "c");
            liveDuration = method(laatb, "bO", lcqsl);
            cbolSeconds = field(lcbol, "c");
        }
    }

    private static final class NavBridge {
        final Method lbmcbGetState;
        final Method lbmcbSwitchRoute;
        final Method lbmcbTripUpdate;
        final Field lbmcbClock;
        final Field lbmcbLastTripUpdateMs;
        final Field lbmcbStockIntervalMs;
        final Field lbmcbOfflineOrPaused;
        final Field lbmcbRerouteFuture;
        final Field lbmcbTripUpdateFuture;
        final Method lbmgtCurrent;
        final Field lbmgtAll;
        final Field blvbRoute;
        final Field blvbNextStepMeters;
        final Field blvbRemainingMeters;
        final Field blvbRemainingDuration;
        final Field blvbOnRoute;
        final Field blvbCompleted;
        final Field ycjUuid;
        final Field ycjMode;
        final Method ycjSupportsTripUpdates;
        volatile Method clockMillis;
        volatile Method lybmDuration;
        volatile Method durationGetSeconds;
        volatile Field lajebSpeed;
        volatile Method optDoublePresent;
        volatile Method optDoubleGet;

        NavBridge() throws Exception {
            ClassLoader cl = FastestRoute.class.getClassLoader();
            Class<?> lbmcb = Class.forName("bmcb", false, cl);
            Class<?> lbmgt = Class.forName("bmgt", false, cl);
            Class<?> lblvb = Class.forName("blvb", false, cl);
            Class<?> lycj = Class.forName("ycj", false, cl);
            Class<?> lajeb = Class.forName("ajeb", false, cl);
            Class<?> lbmaz = Class.forName("bmaz", false, cl);

            lbmcbGetState = method(lbmcb, "g");
            lbmcbSwitchRoute = method(lbmcb, "A", String.class);
            lbmcbTripUpdate = method(lbmcb, "p", lajeb, lbmaz);
            lbmcbClock = field(lbmcb, "c");
            lbmcbLastTripUpdateMs = field(lbmcb, "v");
            lbmcbStockIntervalMs = field(lbmcb, "u");
            lbmcbOfflineOrPaused = field(lbmcb, "N");
            lbmcbRerouteFuture = field(lbmcb, "s");
            lbmcbTripUpdateFuture = field(lbmcb, "t");
            lbmgtCurrent = method(lbmgt, "d");
            lbmgtAll = field(lbmgt, "c");
            blvbRoute = field(lblvb, "b");
            blvbNextStepMeters = field(lblvb, "i");
            blvbRemainingMeters = field(lblvb, "m");
            blvbRemainingDuration = field(lblvb, "o");
            blvbOnRoute = field(lblvb, "q");
            blvbCompleted = field(lblvb, "s");
            ycjUuid = field(lycj, "aa");
            ycjMode = field(lycj, "g");
            ycjSupportsTripUpdates = method(lycj, "aB");
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Method method(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException {
        Method m = type.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }
}
