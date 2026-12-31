package org.ungoogled.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Executor;

public class CleanNavTest {

    private static final class FakeBridge implements CleanNav.Bridge {
        int buildCalls;
        int setPoiCalls;
        boolean lastPoiOn;
        Object lastPoiCtrl;
        int createDeboostCalls;
        int deactivateCalls;
        int lastDeactivatedCount;
        int replayCalls;
        boolean lastReplayEnable;
        boolean lastReplayRestoreStock;
        boolean throwOnSetPoi;
        boolean throwOnReplayEnable;
        boolean returnNullPoiRestriction;
        int throwOnDeboostIndex = -1;
        boolean throwOnRoadExecute;
        long nowMs = 1000L;
        Runnable onBeforeReplayEnable;
        Runnable onCreateDeboosts;
        final List<String> logs = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final Map<Object, Integer> activeDeboosts = new IdentityHashMap<>();
        final Queue<Runnable> queuedRoadTasks = new LinkedList<>();
        boolean deferRoadExecution;
        final Executor directExecutor = task -> {
            if (deferRoadExecution) queuedRoadTasks.add(task);
            else task.run();
        };

        void drainRoadTasks() {
            while (!queuedRoadTasks.isEmpty()) {
                queuedRoadTasks.poll().run();
            }
        }

        @Override
        public Object buildPoiRestriction(Class<?> mapClass) {
            buildCalls++;
            return returnNullPoiRestriction ? null : new Object();
        }

        @Override
        public void setPoi(Object mapController, boolean on, Object restriction) {
            if (throwOnSetPoi) throw new IllegalStateException("GeoXP not ready");
            setPoiCalls++;
            lastPoiCtrl = mapController;
            lastPoiOn = on;
        }

        @Override
        public Executor roadExecutor(Object roadController) {
            if (throwOnRoadExecute) throw new IllegalStateException("executor unavailable");
            return directExecutor;
        }

        @Override
        public void createCleanDeboosts(Object roadController, List<Object> out) {
            createDeboostCalls++;
            int count = 0;
            for (int i = 0; i < 5; i++) {
                if (throwOnDeboostIndex == i) {
                    if (count > 0) activeDeboosts.put(roadController, count);
                    throw new IllegalStateException("makeDeboost failed at " + i);
                }
                out.add(new Object());
                count++;
            }
            activeDeboosts.put(roadController, count);
            if (onCreateDeboosts != null) {
                Runnable r = onCreateDeboosts;
                onCreateDeboosts = null;
                r.run();
            }
        }

        @Override
        public void deactivateAnnotations(Object roadController, List<?> annotations) {
            deactivateCalls++;
            lastDeactivatedCount = annotations == null ? 0 : annotations.size();
            Integer cur = activeDeboosts.get(roadController);
            if (cur != null) {
                int remaining = cur - lastDeactivatedCount;
                if (remaining <= 0) activeDeboosts.remove(roadController);
                else activeDeboosts.put(roadController, remaining);
            }
        }

        @Override
        public void replayRoadBoost(Object roadController, boolean enable, boolean restoreStock) {
            if (enable && onBeforeReplayEnable != null) {
                Runnable r = onBeforeReplayEnable;
                onBeforeReplayEnable = null;
                r.run();
            }
            if (enable && throwOnReplayEnable) {
                throw new IllegalStateException("replay failed");
            }
            replayCalls++;
            lastReplayEnable = enable;
            lastReplayRestoreStock = restoreStock;
        }

        @Override
        public long nowMs() {
            return nowMs;
        }

        @Override
        public void runOnMain(Runnable task) {
            task.run();
        }

        @Override
        public void log(String message) {
            logs.add(message);
        }

        @Override
        public void logError(String message) {
            errors.add(message);
        }
    }

    private static CleanNav.Engine newEngine(FakeBridge bridge) {
        return new CleanNav.Engine(bridge);
    }

    @Test
    public void disabledFeature_neverFiltersAndHidesNavButton() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        Object road = new Object();
        e.registerMapController(map);
        e.registerRoadController(road);

        e.setPatched(false);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.setNavLive(true);
        assertFalse(e.navButton());
        assertFalse(e.shouldFilter());
        assertEquals(0, b.setPoiCalls);

        e.setPatched(true);
        e.setFeatureEnabled(false);
        assertFalse(e.navButton());
        assertFalse(e.shouldFilter());
        assertFalse(e.shouldEnableRoadController(false));
        assertTrue(e.shouldEnableRoadController(true));
        assertFalse(e.allowRoadDeclutter(false));
        assertTrue(e.allowRoadDeclutter(true));
        assertEquals(0, b.setPoiCalls);
    }

    @Test
    public void enabledInactive_exposesButtonAndKeepsStockDeclutterDecision() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(false);
        e.setNavLive(true);

        assertTrue(e.navButton());
        assertFalse(e.shouldFilter());
        assertTrue(e.shouldEnableRoadController(false));
        assertFalse(e.allowRoadDeclutter(false));
        assertTrue(e.allowRoadDeclutter(true));
        assertEquals(0, b.setPoiCalls);
        assertEquals(0, b.createDeboostCalls);
    }

    @Test
    public void exploreMode_neverFiltersEvenWhenActive() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerMapController(new Object());
        e.registerRoadController(new Object());

        assertFalse(e.shouldFilter());
        assertEquals(0, b.setPoiCalls);
        assertEquals(0, b.createDeboostCalls);
    }

    @Test
    public void navigationLifecycle_appliesIdempotentlyRestoresOnExitAndRemembersToggle() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerMapController(map);
        e.registerRoadController(road);

        // Start navigation
        e.setNavLive(true);
        assertTrue(e.shouldFilter());
        assertEquals(1, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertEquals(Integer.valueOf(5), b.activeDeboosts.get(road));

        // Repeated navLive=true / sync is idempotent
        e.setNavLive(true);
        e.sync();
        assertEquals(1, b.setPoiCalls);
        assertEquals(1, b.createDeboostCalls);

        // Toggle OFF mid-navigation -> restores POI and road labels (and stock declutter if enabled)
        e.setActive(false);
        assertFalse(e.shouldFilter());
        assertEquals(2, b.setPoiCalls);
        assertFalse(b.lastPoiOn);
        assertEquals(1, b.deactivateCalls);
        assertEquals(2, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertTrue(b.lastReplayRestoreStock);
        assertFalse(b.activeDeboosts.containsKey(road));

        // Toggle ON mid-navigation -> re-applies cleanly
        e.setActive(true);
        assertTrue(e.shouldFilter());
        assertEquals(3, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertEquals(2, b.createDeboostCalls);
        assertEquals(3, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertFalse(b.lastReplayRestoreStock);

        // Navigation ends -> restores map labels while remembering active=true (no stock replay needed)
        e.setNavLive(false);
        assertFalse(e.shouldFilter());
        assertTrue(e.active);
        assertEquals(4, b.setPoiCalls);
        assertFalse(b.lastPoiOn);
        assertEquals(2, b.deactivateCalls);
        assertEquals(4, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertFalse(b.lastReplayRestoreStock);

        // Second navigation session -> auto-applies remembered active state
        e.setNavLive(true);
        assertTrue(e.shouldFilter());
        assertEquals(5, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertEquals(3, b.createDeboostCalls);
    }

    @Test
    public void lateControllerRegistration_appliesImmediatelyWhenFiltering() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.setNavLive(true);

        Object map = new Object();
        Object road = new Object();
        e.registerMapController(map);
        e.registerRoadController(road);

        assertEquals(1, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertTrue(b.lastReplayEnable);
    }

    @Test
    public void deferredGeoXpFailure_retriesOnNextOnStartOrHeartbeatAfterBackoff() {
        FakeBridge b = new FakeBridge();
        b.throwOnSetPoi = true;
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.setNavLive(true);
        e.registerMapController(map);

        assertEquals(0, b.setPoiCalls);
        CleanNav.MapState st = e.mapControllers.get(map);
        assertFalse(st != null && st.applied);

        // GeoXP initializes and onStart (registerMapController) fires -> resets backoff & retries immediately
        b.throwOnSetPoi = false;
        e.registerMapController(map);
        assertEquals(1, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertTrue(e.mapControllers.get(map).applied);
    }

    @Test
    public void poiFailure_appliesExponentialBackoffAndStopsRetryStormUntilExplicitReset() {
        FakeBridge b = new FakeBridge();
        b.throwOnSetPoi = true;
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerMapController(map);

        b.nowMs = 1000L;
        e.setNavLive(true); // attempt 1 fails -> nextRetry = 1000 + 1000 = 2000
        assertEquals(1, b.errors.size());
        assertEquals(1, e.mapControllers.get(map).failCount);

        // Rapid heartbeats during backoff window must NOT retry
        b.nowMs = 1150L;
        e.setNavLive(true);
        b.nowMs = 1999L;
        e.setNavLive(true);
        assertEquals(1, b.errors.size());

        // At 2000ms -> attempt 2 fails -> nextRetry = 2000 + 2000 = 4000
        b.nowMs = 2000L;
        e.setNavLive(true);
        assertEquals(2, b.errors.size());
        assertEquals(2, e.mapControllers.get(map).failCount);

        b.nowMs = 3999L;
        e.setNavLive(true);
        assertEquals(2, b.errors.size());

        // At 4000ms -> attempt 3 (MAX_RETRIES) fails -> stops retrying on heartbeats
        b.nowMs = 4000L;
        e.setNavLive(true);
        assertEquals(3, b.errors.size());
        assertEquals(CleanNav.MAX_RETRIES, e.mapControllers.get(map).failCount);

        b.nowMs = 60_000L;
        e.setNavLive(true);
        assertEquals(3, b.errors.size());

        // Explicit toggle or new session resets retry budget
        b.throwOnSetPoi = false;
        e.setActive(false);
        e.setActive(true);
        assertEquals(1, b.setPoiCalls);
        assertTrue(e.mapControllers.get(map).applied);
    }

    @Test
    public void concurrentRoadSync_serializesInFlightAndNeverLeaksAnnotations() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        // While createCleanDeboosts is in flight: trigger a redundant sync and then flip active=false.
        b.onCreateDeboosts = () -> {
            e.sync();
            e.setActive(false);
        };
        e.setNavLive(true);

        // createCleanDeboosts ran once, saw !shouldFilter() while navLive=true,
        // deactivated immediately and restored stock declutter instead of replay(true).
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.deactivateCalls);
        assertEquals(1, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertTrue(b.lastReplayRestoreStock);
        assertFalse(b.activeDeboosts.containsKey(road));
        assertFalse(e.roadControllers.get(road).inFlight);
        assertFalse(e.roadControllers.get(road).scheduled);
        assertFalse(e.roadControllers.get(road).applied);

        // Next, test duplicate sync coalescing while a task is already queued on executor:
        b.deferRoadExecution = true;
        e.setActive(true); // queues 1 RoadSyncTask
        assertEquals(1, b.queuedRoadTasks.size());
        e.sync();          // coalesced because scheduled == true
        assertEquals(1, b.queuedRoadTasks.size());
        b.drainRoadTasks();
        assertEquals(2, b.createDeboostCalls);
        assertEquals(2, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertFalse(e.roadControllers.get(road).scheduled);
        assertTrue(e.roadControllers.get(road).applied);
    }

    @Test
    public void replayRoadBoostFailure_deactivatesCreatedDeboostsAndAllowsRetry() {
        FakeBridge b = new FakeBridge();
        b.throwOnReplayEnable = true;
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        b.nowMs = 1000L;
        e.setNavLive(true);
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.deactivateCalls);
        assertEquals(0, b.replayCalls);
        assertFalse(b.activeDeboosts.containsKey(road));
        assertFalse(e.roadControllers.get(road).applied);
        assertEquals(1, e.roadControllers.get(road).failCount);

        // Retry after 1s backoff succeeds
        b.throwOnReplayEnable = false;
        b.nowMs = 2000L;
        e.setNavLive(true);
        assertEquals(2, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertTrue(e.roadControllers.get(road).applied);
        assertEquals(Integer.valueOf(5), b.activeDeboosts.get(road));
    }

    @Test
    public void roadTeardownMidFlight_deactivatesCreatedDeboostsWithoutStoring() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        b.onBeforeReplayEnable = () -> e.onRoadControllerTeardown(road);
        e.setNavLive(true);

        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertEquals(1, b.deactivateCalls);
        assertFalse(b.activeDeboosts.containsKey(road));
        assertFalse(e.roadControllers.get(road).applied);
    }

    @Test
    public void roadTeardownAndFeatureDisable_cleanUpAnnotationsAndState() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.setNavLive(true);
        e.registerMapController(map);
        e.registerRoadController(road);

        // Teardown (e.g. g()/d()) deactivates synthetic deboosts and resets state
        e.onRoadControllerTeardown(road);
        assertEquals(1, b.deactivateCalls);
        assertFalse(e.roadControllers.get(road).applied);

        // Turning Customization switch OFF restores map POI & road state
        e.setFeatureEnabled(false);
        assertFalse(e.shouldFilter());
        assertEquals(2, b.setPoiCalls);
        assertFalse(b.lastPoiOn);
    }

    @Test
    public void densityAndOnRouteRemoval_followShouldFilterState() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object origDensity = new Object();
        Object noCross = new Object();
        e.setNoCrossStreetsDensity(noCross);
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);

        // Explore mode (navLive=false): return originals untouched
        assertEquals(origDensity, e.cleanDensity(origDensity));
        assertTrue(e.cleanOnRouteRemoval(true));
        assertFalse(e.cleanOnRouteRemoval(false));

        // Navigation live: force NO_CROSS_STREETS and disable route-road removal
        e.setNavLive(true);
        assertEquals(noCross, e.cleanDensity(origDensity));
        assertFalse(e.cleanOnRouteRemoval(true));
        assertFalse(e.cleanOnRouteRemoval(false));

        // Toggle off: restore originals
        e.setActive(false);
        assertEquals(origDensity, e.cleanDensity(origDensity));
        assertTrue(e.cleanOnRouteRemoval(true));
    }

    @Test
    public void positionDefaultsToBottomRightAndNormalizesInvalidValues() {
        assertEquals(CleanNav.POS_BOTTOM_RIGHT, CleanNav.position());
        assertEquals(CleanNav.POS_BOTTOM_RIGHT, CleanNav.normalizePosition(-1));
        assertEquals(CleanNav.POS_BOTTOM_RIGHT, CleanNav.normalizePosition(4));
        assertEquals(CleanNav.POS_BOTTOM_RIGHT, CleanNav.normalizePosition(99));
        assertEquals(CleanNav.POS_BOTTOM_RIGHT, CleanNav.normalizePosition(CleanNav.POS_BOTTOM_RIGHT));
        assertEquals(CleanNav.POS_BOTTOM_LEFT, CleanNav.normalizePosition(CleanNav.POS_BOTTOM_LEFT));
        assertEquals(CleanNav.POS_TOP_LEFT, CleanNav.normalizePosition(CleanNav.POS_TOP_LEFT));
        assertEquals(CleanNav.POS_TOP_RIGHT, CleanNav.normalizePosition(CleanNav.POS_TOP_RIGHT));
    }

    @Test
    public void floatingOrigin_bottomRightStacksAboveNavButtonsInPortraitAndMovesBesideInLandscape() {
        float d = 3.0f;
        int side = Math.round(68f * d); // 204
        int pad = Math.round(6f * d);   // 18
        int step = Math.round((Shapes.FACE_DP + 21f) * d); // 231

        // Portrait: sits one step directly above Maps' topmost right-hand FAB (cx = 1080 - 48dp = 936)
        int[] portrait = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 1080, 2400, 0, 120, 0, 60,
                side, pad, d, 936, 1500, true, true, 0, -1);
        assertEquals(936 - side / 2, portrait[0]);
        assertEquals(1500 - step - side / 2, portrait[1]);

        // Landscape where stack top is near status bar (y < minTop): moves beside stack
        int[] landscapeNoTiles = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 2400, 1080, 0, 90, 0, 48,
                side, pad, d, 2256, 246, true, false, 0, -1);
        assertEquals(2256 - step - side / 2, landscapeNoTiles[0]);
        assertEquals(246 - side / 2, landscapeNoTiles[1]);

        int[] landscapeWithTiles = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 2400, 1080, 0, 90, 0, 48,
                side, pad, d, 2256, 246, true, true, 0, -1);
        assertEquals(2256 - 2 * step - side / 2, landscapeWithTiles[0]);
        assertEquals(246 - side / 2, landscapeWithTiles[1]);
    }

    @Test
    public void floatingOrigin_bottomRightPortraitAvoidsTopObstacle() {
        float d = 3.0f;
        int side = Math.round(68f * d); // 204
        int pad = Math.round(6f * d);   // 18
        int topGap = Math.round(12f * d); // 36
        int step = Math.round((Shapes.FACE_DP + 21f) * d); // 231

        int[] portraitBlocked = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 1080, 1920, 0, 90, 0, 60,
                side, pad, d, 936, 620, true, false, 460, -1);
        assertEquals(936 - step - side / 2, portraitBlocked[0]);
        assertTrue("top must stay below topObstacleBottom + gap", portraitBlocked[1] >= 460 + topGap - pad);
        assertEquals(620 - side / 2, portraitBlocked[1]);
    }

    @Test
    public void floatingOrigin_topCornersAvoidTopCardAndClampWithinBounds() {
        float d = 3.0f;
        int side = Math.round(68f * d);
        int pad = Math.round(6f * d);
        int topGap = Math.round(12f * d);
        int inTop = 100;

        // Top left with Turn Preview card ending at y=580 -> pushed below card
        int[] topLeftBlocked = CleanNav.computeFloatingOrigin(
                CleanNav.POS_TOP_LEFT, 1080, 2400, 0, inTop, 0, 60,
                side, pad, d, 0, 0, false, false, 580, -1);
        assertEquals(Math.round(16f * d) - pad, topLeftBlocked[0]);
        assertEquals(580 + topGap - pad, topLeftBlocked[1]);

        // Top right with clear top-right space (obstacle bottom = 0) -> high near status bar
        int[] topRightClear = CleanNav.computeFloatingOrigin(
                CleanNav.POS_TOP_RIGHT, 1080, 2400, 0, inTop, 0, 60,
                side, pad, d, 0, 0, false, false, 0, -1);
        assertEquals(1080 - Math.round(20f * d) + pad - side, topRightClear[0]);
        assertEquals(inTop + topGap - pad, topRightClear[1]);

        // Huge obstacle still clamps safely above the bottom ETA sheet
        int[] clamped = CleanNav.computeFloatingOrigin(
                CleanNav.POS_TOP_LEFT, 1080, 2400, 0, inTop, 0, 60,
                side, pad, d, 0, 0, false, false, 2350, -1);
        assertEquals(2400 - 60 - side - Math.round(80f * d), clamped[1]);
    }

    @Test
    public void buildPoiRestrictionReturnsNull_appliesBackoffAndStopsRetryStorm() {
        FakeBridge b = new FakeBridge();
        b.returnNullPoiRestriction = true;
        CleanNav.Engine e = newEngine(b);
        Object map = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerMapController(map);

        b.nowMs = 1000L;
        e.setNavLive(true); // attempt 1 returns null -> nextRetry = 2000
        assertEquals(1, b.buildCalls);
        assertEquals(0, b.setPoiCalls);
        assertEquals(1, e.mapControllers.get(map).failCount);
        assertEquals(1, b.errors.size());

        // Heartbeats inside backoff window must not retry
        b.nowMs = 1150L;
        e.setNavLive(true);
        b.nowMs = 1999L;
        e.setNavLive(true);
        assertEquals(1, b.buildCalls);

        // Attempt 2 at 2000ms -> nextRetry = 4000
        b.nowMs = 2000L;
        e.setNavLive(true);
        assertEquals(2, b.buildCalls);
        assertEquals(2, e.mapControllers.get(map).failCount);

        // Attempt 3 at 4000ms -> MAX_RETRIES reached
        b.nowMs = 4000L;
        e.setNavLive(true);
        assertEquals(3, b.buildCalls);
        assertEquals(CleanNav.MAX_RETRIES, e.mapControllers.get(map).failCount);

        b.nowMs = 60_000L;
        e.setNavLive(true);
        assertEquals(3, b.buildCalls);

        // Explicit reset allows retry and applies POI once buildPoiRestriction succeeds
        b.returnNullPoiRestriction = false;
        e.setActive(false);
        e.setActive(true);
        assertEquals(4, b.buildCalls);
        assertEquals(1, b.setPoiCalls);
        assertTrue(b.lastPoiOn);
        assertTrue(e.mapControllers.get(map).applied);
    }

    @Test
    public void partialCreateDeboostsFailure_deactivatesAlreadyActivatedAnnotations() {
        FakeBridge b = new FakeBridge();
        b.throwOnDeboostIndex = 2;
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        b.nowMs = 1000L;
        e.setNavLive(true);
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.deactivateCalls);
        assertEquals(2, b.lastDeactivatedCount);
        assertFalse(b.activeDeboosts.containsKey(road));
        assertFalse(e.roadControllers.get(road).applied);
        assertEquals(1, e.roadControllers.get(road).failCount);
        assertEquals(0, b.replayCalls);

        // Succeeds cleanly after backoff once makeDeboost stops throwing
        b.throwOnDeboostIndex = -1;
        b.nowMs = 2000L;
        e.setNavLive(true);
        assertEquals(2, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertEquals(Integer.valueOf(5), b.activeDeboosts.get(road));
        assertTrue(e.roadControllers.get(road).applied);
    }

    @Test
    public void toggleOffMidNavigation_requestsStockRestore_whileNavEndDoesNot() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        e.setNavLive(true);
        assertEquals(1, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertFalse(b.lastReplayRestoreStock);

        // Toggling off while navigation is still live requests stock declutter restore
        e.setActive(false);
        assertEquals(2, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertTrue(b.lastReplayRestoreStock);

        // Re-enable and then exit navigation -> no stock restore replay
        e.setActive(true);
        assertEquals(3, b.replayCalls);
        assertTrue(b.lastReplayEnable);
        assertFalse(b.lastReplayRestoreStock);

        e.setNavLive(false);
        assertEquals(4, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertFalse(b.lastReplayRestoreStock);
    }

    @Test
    public void abortMidApplyWhileNavLive_deactivatesPartialAndRestoresStock() {
        FakeBridge b = new FakeBridge();
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        b.onCreateDeboosts = () -> e.setActive(false);
        e.setNavLive(true);

        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.deactivateCalls);
        assertEquals(5, b.lastDeactivatedCount);
        assertEquals(1, b.replayCalls);
        assertFalse(b.lastReplayEnable);
        assertTrue(b.lastReplayRestoreStock);
        assertFalse(b.activeDeboosts.containsKey(road));
        assertFalse(e.roadControllers.get(road).applied);
    }

    @Test
    public void roadExecutorThrow_clearsScheduledFlagAndAppliesBackoff() {
        FakeBridge b = new FakeBridge();
        b.throwOnRoadExecute = true;
        CleanNav.Engine e = newEngine(b);
        Object road = new Object();
        e.setPatched(true);
        e.setFeatureEnabled(true);
        e.setActive(true);
        e.registerRoadController(road);

        b.nowMs = 1000L;
        e.setNavLive(true);
        assertFalse(e.roadControllers.get(road).scheduled);
        assertFalse(e.roadControllers.get(road).inFlight);
        assertEquals(1, e.roadControllers.get(road).failCount);
        assertEquals(1, b.errors.size());

        // Inside backoff window -> does not re-attempt
        b.throwOnRoadExecute = false;
        b.nowMs = 1500L;
        e.setNavLive(true);
        assertEquals(0, b.createDeboostCalls);

        // After 1s backoff -> recovers cleanly
        b.nowMs = 2000L;
        e.setNavLive(true);
        assertEquals(1, b.createDeboostCalls);
        assertEquals(1, b.replayCalls);
        assertTrue(e.roadControllers.get(road).applied);
        assertEquals(0, e.roadControllers.get(road).failCount);
    }

    @Test
    public void floatingOrigin_bottomRightFallbackRespectsSideColumnFlagAndFallbackObstacle() {
        float d = 3.0f;
        int side = Math.round(68f * d);   // 204
        int pad = Math.round(6f * d);     // 18
        int topGap = Math.round(12f * d); // 36
        int step = Math.round((Shapes.FACE_DP + 21f) * d); // 231

        // Portrait with zoom/power on the left (hasSideColumnTiles=false): shifts 1*step, not 2*step
        int[] portraitOneStep = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 1080, 1920, 0, 90, 0, 60,
                side, pad, d, 936, 520, true, false, 400, 0);
        assertEquals(936 - step - side / 2, portraitOneStep[0]);
        assertEquals(520 - side / 2, portraitOneStep[1]);

        // Landscape with zoom/power beside the right FAB stack (hasSideColumnTiles=true): shifts 2*step
        int[] landscapeTwoSteps = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 2400, 1080, 0, 90, 0, 48,
                side, pad, d, 2256, 260, true, true, 120, 0);
        assertEquals(2256 - 2 * step - side / 2, landscapeTwoSteps[0]);
        assertEquals(260 - side / 2, landscapeTwoSteps[1]);

        // Shifted column has a taller top card (fallbackTopObstacleBottom=600) -> pushed below it
        int[] shiftedAvoidsCard = CleanNav.computeFloatingOrigin(
                CleanNav.POS_BOTTOM_RIGHT, 1080, 1920, 0, 90, 0, 60,
                side, pad, d, 936, 520, true, false, 400, 600);
        assertEquals(936 - step - side / 2, shiftedAvoidsCard[0]);
        assertEquals(600 + topGap - pad, shiftedAvoidsCard[1]);
    }
}
