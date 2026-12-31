package org.ungoogled.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.ungoogled.ui.FastestRoute.NavDecision;
import org.ungoogled.ui.FastestRoute.NavRouteSnapshot;
import org.ungoogled.ui.FastestRoute.NavTickInput;
import org.ungoogled.ui.FastestRoute.NavigationEngine;
import org.ungoogled.ui.FastestRoute.PreviewCandidate;
import org.ungoogled.ui.FastestRoute.PreviewSelection;

public class FastestRouteTest {

    // ---- Travel mode filtering ---------------------------------------------

    @Test
    public void supportedTravelModes_carAndTwoWheelerOnly() {
        assertTrue(FastestRoute.isSupportedTravelMode(0));   // DRIVE
        assertTrue(FastestRoute.isSupportedTravelMode(9));   // TWO_WHEELER
        assertFalse(FastestRoute.isSupportedTravelMode(1));  // BICYCLE
        assertFalse(FastestRoute.isSupportedTravelMode(2));  // WALK
        assertFalse(FastestRoute.isSupportedTravelMode(3));  // TRANSIT
        assertFalse(FastestRoute.isSupportedTravelMode(4));  // FLY
        assertFalse(FastestRoute.isSupportedTravelMode(6));  // MIXED

        assertTrue(FastestRoute.isSupportedTravelModeName("DRIVE"));
        assertTrue(FastestRoute.isSupportedTravelModeName("TWO_WHEELER"));
        assertFalse(FastestRoute.isSupportedTravelModeName("WALK"));
        assertFalse(FastestRoute.isSupportedTravelModeName("BICYCLE"));
        assertFalse(FastestRoute.isSupportedTravelModeName("TRANSIT"));
        assertFalse(FastestRoute.isSupportedTravelModeName(null));
    }

    // ---- Route preview selection -------------------------------------------

    @Test
    public void preview_picksFasterAlternateOverEcoDefault() {
        PreviewCandidate[] cands = {
                new PreviewCandidate(0, 1200, 10_000), // default Eco (20 min)
                new PreviewCandidate(1, 960, 12_500),  // faster (16 min)
                new PreviewCandidate(2, 1080, 11_000), // 18 min
        };
        PreviewSelection sel = FastestRoute.selectBestPreview(cands, 0);
        assertTrue(sel.changed);
        assertEquals(1, sel.selectedIndex);
        assertEquals(240, sel.savedSec);
    }

    @Test
    public void preview_tieEtaBreaksByShorterDistance() {
        PreviewCandidate[] cands = {
                new PreviewCandidate(0, 900, 9_500),
                new PreviewCandidate(1, 900, 8_200),
        };
        PreviewSelection sel = FastestRoute.selectBestPreview(cands, 0);
        assertTrue(sel.changed);
        assertEquals(1, sel.selectedIndex);
        assertEquals(0, sel.savedSec);
    }

    @Test
    public void preview_fullTieKeepsDefault() {
        PreviewCandidate[] cands = {
                new PreviewCandidate(0, 900, 8_000),
                new PreviewCandidate(1, 900, 8_000),
        };
        PreviewSelection sel = FastestRoute.selectBestPreview(cands, 0);
        assertFalse(sel.changed);
        assertEquals(0, sel.selectedIndex);
        assertEquals(0, sel.savedSec);
    }

    @Test
    public void preview_tieEtaWithMissingDistanceKeepsDefault() {
        PreviewCandidate[] missingDefault = {
                new PreviewCandidate(0, 900, -1),
                new PreviewCandidate(1, 900, 8_000),
        };
        PreviewSelection sel1 = FastestRoute.selectBestPreview(missingDefault, 0);
        assertFalse(sel1.changed);
        assertEquals(0, sel1.selectedIndex);

        PreviewCandidate[] missingAltFirst = {
                new PreviewCandidate(1, 900, -1),
                new PreviewCandidate(0, 900, 8_000),
        };
        PreviewSelection sel2 = FastestRoute.selectBestPreview(missingAltFirst, 0);
        assertFalse(sel2.changed);
        assertEquals(0, sel2.selectedIndex);

        PreviewCandidate[] slowerDefault = {
                new PreviewCandidate(0, 1000, 8_500),
                new PreviewCandidate(1, 900, -1),
                new PreviewCandidate(2, 900, 8_000),
        };
        PreviewSelection sel3 = FastestRoute.selectBestPreview(slowerDefault, 0);
        assertTrue(sel3.changed);
        assertEquals(2, sel3.selectedIndex);
        assertEquals(100, sel3.savedSec);
    }

    @Test
    public void preview_ignoresInvalidDurationsAndHandlesDegenerateLists() {
        assertFalse(FastestRoute.selectBestPreview(null, 0).changed);
        assertFalse(FastestRoute.selectBestPreview(new PreviewCandidate[0], 0).changed);
        assertFalse(FastestRoute.selectBestPreview(
                new PreviewCandidate[]{new PreviewCandidate(0, 600, 5_000)}, 0).changed);

        PreviewCandidate[] invalidAlt = {
                new PreviewCandidate(0, 900, 8_000),
                new PreviewCandidate(1, 0, 5_000),
                new PreviewCandidate(2, -100, 4_000),
        };
        PreviewSelection sel = FastestRoute.selectBestPreview(invalidAlt, 0);
        assertFalse(sel.changed);
        assertEquals(0, sel.selectedIndex);
    }

    // ---- Active navigation auto-switch -------------------------------------

    private static NavTickInput tick(
            long nowMs,
            boolean supportedMode,
            boolean onRoute,
            boolean completed,
            boolean offlineOrPaused,
            boolean requestInFlight,
            int remainingMeters,
            int nextManeuverMeters,
            double speedMps,
            int currentSec,
            NavRouteSnapshot[] alternates,
            long lastTripUpdateMs,
            long stockIntervalMs) {
        return tick(
                nowMs, supportedMode, onRoute, completed, offlineOrPaused, requestInFlight,
                true, remainingMeters, nextManeuverMeters, speedMps,
                currentSec, alternates, lastTripUpdateMs, stockIntervalMs);
    }

    private static NavTickInput tick(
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
            int currentSec,
            NavRouteSnapshot[] alternates,
            long lastTripUpdateMs,
            long stockIntervalMs) {
        return new NavTickInput(
                nowMs, supportedMode, onRoute, completed, offlineOrPaused, requestInFlight,
                supportsTripUpdates, remainingMeters, nextManeuverMeters, speedMps,
                "curr", currentSec, alternates, lastTripUpdateMs, stockIntervalMs);
    }

    @Test
    public void navSwitch_respectsMinuteThresholds() {
        int[] thresholds = {1, 2, 3, 5};
        for (int min : thresholds) {
            NavigationEngine engine = new NavigationEngine();
            int required = min * 60;
            // Just under threshold -> no switch
            NavDecision below = engine.evaluate(
                    tick(10_000L, true, true, false, false, false,
                            5000, 600, 10.0, 1000,
                            new NavRouteSnapshot[]{new NavRouteSnapshot("alt", 1000 - (required - 1), true)},
                            0L, 300_000L),
                    true, false, min);
            assertNull("Expected no switch below " + min + " min", below.switchToUuid);

            // Exactly at threshold -> switch
            NavDecision at = engine.evaluate(
                    tick(11_000L, true, true, false, false, false,
                            5000, 600, 10.0, 1000,
                            new NavRouteSnapshot[]{new NavRouteSnapshot("alt", 1000 - required, true)},
                            0L, 300_000L),
                    true, false, min);
            assertEquals("alt", at.switchToUuid);
            assertEquals(required, at.savedSec);
        }
    }

    @Test
    public void navSwitch_ignoresInvalidAlternates() {
        NavigationEngine engine = new NavigationEngine();
        NavRouteSnapshot[] invalid = {new NavRouteSnapshot("alt", 600, false)};
        NavDecision d = engine.evaluate(
                tick(10_000L, true, true, false, false, false,
                        5000, 600, 10.0, 1000, invalid, 0L, 300_000L),
                true, false, 2);
        assertNull(d.switchToUuid);
    }

    @Test
    public void navSwitch_anyFasterRequires15sAndTwoTicksWithoutFreshUpdate() {
        NavigationEngine engine = new NavigationEngine();
        NavRouteSnapshot[] tiny = {new NavRouteSnapshot("alt", 986, true)}; // 14s saved
        assertNull(engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, tiny, 0L, 300_000L),
                true, false, 0).switchToUuid);
        assertNull(engine.evaluate(
                tick(11_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, tiny, 0L, 300_000L),
                true, false, 0).switchToUuid);

        NavRouteSnapshot[] valid = {new NavRouteSnapshot("alt", 985, true)}; // 15s saved
        // First tick records streak only
        assertNull(engine.evaluate(
                tick(12_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, valid, 0L, 300_000L),
                true, false, 0).switchToUuid);
        // Second consecutive tick confirms switch
        NavDecision second = engine.evaluate(
                tick(13_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, valid, 0L, 300_000L),
                true, false, 0);
        assertEquals("alt", second.switchToUuid);
        assertEquals(15, second.savedSec);

        // Fresh Trip Update allows immediate single-tick confirmation
        engine.reset();
        engine.recordTripUpdateSuccess(20_000L);
        NavDecision immediate = engine.evaluate(
                tick(21_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, valid, 20_000L, 300_000L),
                true, false, 0);
        assertEquals("alt", immediate.switchToUuid);
    }

    @Test
    public void navSwitch_enforcesCooldownAndGuardrails() {
        NavigationEngine engine = new NavigationEngine();
        NavRouteSnapshot[] faster = {new NavRouteSnapshot("alt1", 600, true)};

        // Blocked by unsupported mode, off-route, completed, near destination, near turn
        assertNull(engine.evaluate(
                tick(10_000L, false, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        assertNull(engine.evaluate(
                tick(10_000L, true, false, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        assertNull(engine.evaluate(
                tick(10_000L, true, true, true, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        assertNull(engine.evaluate(
                tick(10_000L, true, true, false, false, false, 1499, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        assertNull(engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 149, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);

        // First allowed switch
        assertEquals("alt1", engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        engine.recordSwitchSucceeded(10_000L);

        // Cooldown blocks ping-pong before 90s
        NavRouteSnapshot[] faster2 = {new NavRouteSnapshot("alt2", 500, true)};
        assertNull(engine.evaluate(
                tick(99_999L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster2, 0L, 300_000L),
                true, false, 2).switchToUuid);

        // Allowed again at >= 90s
        assertEquals("alt2", engine.evaluate(
                tick(100_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster2, 0L, 300_000L),
                true, false, 2).switchToUuid);
    }

    @Test
    public void navSwitch_failedSwitchEnforces15sCooldownAndDoesNotBlockLongCooldown() {
        NavigationEngine engine = new NavigationEngine();
        NavRouteSnapshot[] faster = {new NavRouteSnapshot("alt1", 600, true)};

        assertEquals("alt1", engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
        engine.recordSwitchFailed(10_000L);
        assertEquals(-1L, engine.getLastSwitchMs());

        // Blocked during 15s failure cooldown
        assertNull(engine.evaluate(
                tick(24_999L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);

        // Eligible again at 15s (not stuck for 90s)
        assertEquals("alt1", engine.evaluate(
                tick(25_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, false, 2).switchToUuid);
    }

    // ---- Proactive silent Trip Update & JamDetector ------------------------

    @Test
    public void proactive_disabledNeverTriggers() {
        NavigationEngine engine = new NavigationEngine();
        NavDecision d = engine.evaluate(
                tick(130_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 300_000L),
                true, false, 2);
        assertFalse(d.triggerProactiveCheck);
    }

    @Test
    public void proactive_skipsUnsupportedRoute() {
        NavigationEngine engine = new NavigationEngine();
        assertFalse(engine.evaluate(
                tick(130_000L, true, true, false, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
    }

    @Test
    public void proactive_periodic120sAndYieldsToStockInterval() {
        NavigationEngine engine = new NavigationEngine();
        assertFalse(engine.evaluate(
                tick(119_999L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        assertTrue(engine.evaluate(
                tick(120_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        // Yield when stock Maps interval is already due
        assertFalse(engine.evaluate(
                tick(300_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
    }

    @Test
    public void proactive_attemptCooldownPrevents1HzSpamWhenTimestampUnchanged() {
        NavigationEngine engine = new NavigationEngine();
        assertTrue(engine.evaluate(
                tick(120_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        // lastTripUpdateMs unchanged (0L) and ETA steady -> must not re-fire at 121s or 239s
        assertFalse(engine.evaluate(
                tick(121_000L, true, true, false, false, false, 5000, 500, 10.0, 999, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        assertFalse(engine.evaluate(
                tick(239_999L, true, true, false, false, false, 5000, 500, 10.0, 880, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        // Allowed again after a full interval (240s)
        assertTrue(engine.evaluate(
                tick(240_000L, true, true, false, false, false, 5000, 500, 10.0, 880, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        // Trip Update success clears lastProactiveAttemptMs so next interval counts from success
        engine.recordTripUpdateSuccess(241_000L);
        assertTrue(engine.evaluate(
                tick(361_000L, true, true, false, false, false, 5000, 500, 10.0, 759, null, 241_000L, 600_000L),
                true, true, 2).triggerProactiveCheck);
    }

    @Test
    public void proactive_speedJamRequiresPriorCruise40sAndHysteresis() {
        NavigationEngine engine = new NavigationEngine();
        // Stationary before trip starts -> no jam -> no trigger at 70s
        assertFalse(engine.evaluate(
                tick(70_000L, true, true, false, false, false, 5000, 500, 0.0, 1000, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);

        // Begin cruising >= 5 m/s
        assertFalse(engine.evaluate(
                tick(75_000L, true, true, false, false, false, 5000, 500, 8.0, 995, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);

        // Slowdown starts at 80s; 35s stop at 115s -> NOT a jam yet (threshold is 40s)
        assertFalse(engine.evaluate(
                tick(80_000L, true, true, false, false, false, 5000, 500, 1.0, 990, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        // Brief GPS jitter to 2.8 m/s (in [2.5, 3.5)) must preserve slowSinceMs
        assertFalse(engine.evaluate(
                tick(100_000L, true, true, false, false, false, 5000, 500, 2.8, 970, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        assertFalse(engine.evaluate(
                tick(115_000L, true, true, false, false, false, 5000, 500, 0.5, 955, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);

        // Sustained >= 40s slowdown at 120s (use 60s lastTripUpdateMs so normal 120s periodic isn't due yet)
        assertTrue(engine.evaluate(
                tick(120_000L, true, true, false, false, false, 5000, 500, 0.5, 950, null, 60_000L, 300_000L),
                true, true, 2).triggerProactiveCheck);

        // Recovery to >= 3.5 m/s clears jam state so 60s cadence no longer triggers
        engine.recordTripUpdateSuccess(121_000L);
        assertFalse(engine.evaluate(
                tick(125_000L, true, true, false, false, false, 5000, 500, 3.5, 945, null, 121_000L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        assertFalse(engine.evaluate(
                tick(181_000L, true, true, false, false, false, 5000, 500, 2.8, 889, null, 121_000L, 300_000L),
                true, true, 2).triggerProactiveCheck);
    }

    @Test
    public void proactive_etaJumpTriggersEarlyCheckAndRespectsGuardrails() {
        NavigationEngine engine = new NavigationEngine();
        // Establish baseline arrival = 10_000 + 600_000 = 610_000
        assertFalse(engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 500, 10.0, 600, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
        // Guardrails block proactive checks without consuming attempt cooldown
        assertFalse(engine.evaluate(
                tick(65_000L, true, true, false, true, false, 5000, 500, 10.0, 640, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck); // offline
        assertFalse(engine.evaluate(
                tick(65_000L, true, true, false, false, true, 5000, 500, 10.0, 640, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck); // in-flight
        assertFalse(engine.evaluate(
                tick(65_000L, true, true, false, false, false, 1400, 500, 10.0, 640, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck); // near destination
        assertFalse(engine.evaluate(
                tick(65_000L, true, true, false, false, false, 5000, 100, 10.0, 640, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck); // near turn
        // Arrival jumps to 65_000 + 640_000 = 705_000 (+95s within 3 min) -> jam!
        assertTrue(engine.evaluate(
                tick(65_000L, true, true, false, false, false, 5000, 500, 10.0, 640, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
    }

    @Test
    public void proactive_failureBackoffAndReset() {
        NavigationEngine engine = new NavigationEngine();
        // First failure -> backoff to 240s
        engine.recordTripUpdateFailure();
        assertFalse(engine.evaluate(
                tick(239_999L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        assertTrue(engine.evaluate(
                tick(240_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);

        // Second failure -> capped at 300s from the previous attempt (240s -> 540s)
        engine.recordTripUpdateFailure();
        assertFalse(engine.evaluate(
                tick(539_999L, true, true, false, false, false, 5000, 500, 10.0, 700, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        assertTrue(engine.evaluate(
                tick(540_000L, true, true, false, false, false, 5000, 500, 10.0, 700, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);

        // Two consecutive failures with no prior attempt -> capped at 300s from lastTripUpdateMs
        NavigationEngine capEngine = new NavigationEngine();
        capEngine.recordTripUpdateFailure();
        capEngine.recordTripUpdateFailure();
        assertFalse(capEngine.evaluate(
                tick(299_999L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);
        assertTrue(capEngine.evaluate(
                tick(300_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, null, 0L, 600_000L),
                true, true, 2).triggerProactiveCheck);

        // Success resets backoff back to 120s
        engine.recordTripUpdateSuccess(540_000L);
        assertEquals(0, engine.getConsecutiveFailures());
        assertTrue(engine.evaluate(
                tick(660_000L, true, true, false, false, false, 5000, 500, 10.0, 580, null, 540_000L, 600_000L),
                true, true, 2).triggerProactiveCheck);

        // Reset clears all state
        engine.recordTripUpdateFailure();
        engine.reset();
        assertEquals(0, engine.getConsecutiveFailures());
        assertEquals(-1L, engine.getLastSwitchMs());
    }

    @Test
    public void proactive_postSwitchQuietWindow() {
        NavigationEngine engine = new NavigationEngine();
        NavRouteSnapshot[] faster = {new NavRouteSnapshot("alt", 600, true)};
        assertNotNull(engine.evaluate(
                tick(10_000L, true, true, false, false, false, 5000, 500, 10.0, 1000, faster, 0L, 300_000L),
                true, true, 2).switchToUuid);
        engine.recordSwitchSucceeded(10_000L);

        // Even though lastTripUpdateMs is old (0L), quiet window blocks proactive check < 60s
        assertFalse(engine.evaluate(
                tick(69_999L, true, true, false, false, false, 5000, 500, 10.0, 600, null, 0L, 300_000L),
                true, true, 2).triggerProactiveCheck);
    }

    // ---- Toast formatting --------------------------------------------------

    @Test
    public void toastFormatting_englishAndVietnamese() {
        assertEquals("Selected faster route (-3 min)", FastestRoute.formatToastMessage(false, 180, false));
        assertEquals("Switched to faster route (-2 min)", FastestRoute.formatToastMessage(true, 125, false));
        assertEquals("Selected faster route (-<1 min)", FastestRoute.formatToastMessage(false, 40, false));
        assertEquals("Switched to faster route (-<1 min)", FastestRoute.formatToastMessage(true, 20, false));

        assertEquals("Đã chọn tuyến nhanh hơn (-3 phút)", FastestRoute.formatToastMessage(false, 180, true));
        assertEquals("Đã chuyển tuyến nhanh hơn (-2 phút)", FastestRoute.formatToastMessage(true, 125, true));
        assertEquals("Đã chọn tuyến nhanh hơn (-<1 phút)", FastestRoute.formatToastMessage(false, 40, true));
        assertEquals("Đã chuyển tuyến nhanh hơn (-<1 phút)", FastestRoute.formatToastMessage(true, 20, true));
    }
    @Test
    public void review_autoSwitchIsSuppressedWhilePaused() {
        NavDecision decision = new NavigationEngine().evaluate(
                tick(10_000L, true, true, false, true, false, 5000, 600, 10.0, 1000,
                        new NavRouteSnapshot[]{new NavRouteSnapshot("alt", 600, true)}, 0L, 300_000L),
                true, false, 2);
        assertNull(decision.switchToUuid);
    }

    @Test
    public void review_autoSwitchIsSuppressedWhileRequestIsPending() {
        NavDecision decision = new NavigationEngine().evaluate(
                tick(10_000L, true, true, false, false, true, 5000, 600, 10.0, 1000,
                        new NavRouteSnapshot[]{new NavRouteSnapshot("alt", 600, true)}, 0L, 300_000L),
                true, false, 2);
        assertNull(decision.switchToUuid);
    }

}
