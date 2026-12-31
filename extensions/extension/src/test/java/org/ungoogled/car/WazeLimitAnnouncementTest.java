package org.ungoogled.car;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WazeLimitAnnouncementTest {
    @Test public void announcesAnUpcomingLimitOnceUntilItHasCleared() {
        WazeLimitAnnouncement.UpcomingLimitChanges limits = new WazeLimitAnnouncement.UpcomingLimitChanges();
        assertTrue(limits.observe(60));
        assertEquals(60, limits.confirm());
        assertFalse(limits.observe(60));
        assertTrue(limits.observe(0));
        assertTrue(limits.observe(60));
        assertEquals(0, limits.confirm());
        assertTrue(limits.observe(0));
        assertEquals(0, limits.confirm());
        assertTrue(limits.observe(60));
        assertEquals(60, limits.confirm());
    }

    @Test public void announcesOnlyAConfirmedChange() {
        WazeLimitAnnouncement.LimitChanges limits = new WazeLimitAnnouncement.LimitChanges();
        assertTrue(limits.observe(50, 0));
        assertEquals(0, limits.confirm());
        assertTrue(limits.observe(70, 30_000));
        assertFalse(limits.observe(70, 30_100));
        assertEquals(70, limits.confirm());
        assertFalse(limits.observe(70, 32_000));
        assertEquals(0, limits.confirm());
    }

    @Test public void returningToCurrentLimitCancelsTransientChange() {
        WazeLimitAnnouncement.LimitChanges limits = new WazeLimitAnnouncement.LimitChanges();
        limits.observe(50, 0);
        limits.confirm();
        assertTrue(limits.observe(80, 2000));
        assertTrue(limits.observe(50, 2200));
        assertEquals(0, limits.confirm());
    }

    @Test public void losingTheLimitCancelsSpeechAndLongGapsReestablishBaseline() {
        WazeLimitAnnouncement.LimitChanges limits = new WazeLimitAnnouncement.LimitChanges();
        limits.observe(60, 0);
        limits.confirm();
        assertTrue(limits.observe(80, 2000));
        assertTrue(limits.observe(0, 2200));
        assertEquals(0, limits.confirm());
        assertTrue(limits.observe(90, 15_000));
        assertEquals(0, limits.confirm());
        limits.reset();
        assertTrue(limits.observe(70, 18_000));
        assertEquals(0, limits.confirm());
    }
}
