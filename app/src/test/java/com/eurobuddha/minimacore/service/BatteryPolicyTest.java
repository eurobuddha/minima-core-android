package com.eurobuddha.minimacore.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BatteryPolicyTest {

    @Test public void chargerLiftsAnyProfileToInstantOnlyWhenEnabled() {
        for (BatteryPolicy.Profile p : BatteryPolicy.Profile.values()) {
            assertEquals(BatteryPolicy.Profile.INSTANT, BatteryPolicy.effective(p, true, true));
            assertEquals(p, BatteryPolicy.effective(p, false, true));
            assertEquals(p, BatteryPolicy.effective(p, true, false));
        }
    }

    @Test public void unknownSavedProfileFallsBackToBalanced() {
        assertEquals(BatteryPolicy.Profile.BALANCED, BatteryPolicy.parse("bogus"));
        assertEquals(BatteryPolicy.Profile.SAVER, BatteryPolicy.parse("SAVER"));
    }

    @Test public void screenOffClockRunsOnlyWhileOff() throws Exception {
        BatteryPolicy.setScreenOn(true);
        assertEquals(0, BatteryPolicy.screenOffMillis());
        BatteryPolicy.setScreenOn(false);
        Thread.sleep(20);
        assertTrue(BatteryPolicy.screenOffMillis() >= 15);
        BatteryPolicy.setScreenOn(true);
        assertEquals(0, BatteryPolicy.screenOffMillis());
    }

    @Test public void dhtRoutesOnlyWhenTheChosenRelayConditionHolds() {
        BatteryPolicy.DhtRelay A = BatteryPolicy.DhtRelay.ALWAYS, P = BatteryPolicy.DhtRelay.PLUGGED,
                W = BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED;
        for (boolean plugged : new boolean[]{false, true}) for (boolean wifi : new boolean[]{false, true}) {
            assertEquals("routing", BatteryPolicy.dhtMode(A, plugged, wifi));
            assertEquals(plugged ? "routing" : "client", BatteryPolicy.dhtMode(P, plugged, wifi));
            assertEquals(plugged || wifi ? "routing" : "client", BatteryPolicy.dhtMode(W, plugged, wifi));
        }
    }

    @Test public void nodeSleepsOnlyWhenScreenOffNotInstantAndDhtNotRelaying() {
        BatteryPolicy.Profile B = BatteryPolicy.Profile.BALANCED, S = BatteryPolicy.Profile.SAVER;
        assertTrue(!BatteryPolicy.nodeAwake(B, false, "client"));
        assertTrue(!BatteryPolicy.nodeAwake(S, false, "client"));
        assertTrue(BatteryPolicy.nodeAwake(B, false, "routing"));   // DHT relay always on: stays awake
        assertTrue(BatteryPolicy.nodeAwake(S, true, "client"));     // screen on
        assertTrue(BatteryPolicy.nodeAwake(BatteryPolicy.Profile.INSTANT, false, "client"));
    }

    @Test public void keetsOffNeverRoutes() {
        for (BatteryPolicy.DhtRelay r : BatteryPolicy.DhtRelay.values())
            for (boolean plugged : new boolean[]{false, true}) for (boolean wifi : new boolean[]{false, true}) {
                assertEquals("client", BatteryPolicy.dhtMode(false, r, plugged, wifi));
                assertEquals(BatteryPolicy.dhtMode(r, plugged, wifi), BatteryPolicy.dhtMode(true, r, plugged, wifi));
            }
    }


    // 2.2.181: what the battery screen says a choice does with the screen off
    @Test public void theScreenSaysWhatAChoiceReallyDoes() {
        BatteryPolicy.Profile I = BatteryPolicy.Profile.INSTANT, B = BatteryPolicy.Profile.BALANCED, S = BatteryPolicy.Profile.SAVER;
        BatteryPolicy.DhtRelay always = BatteryPolicy.DhtRelay.ALWAYS, wifi = BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED, plug = BatteryPolicy.DhtRelay.PLUGGED;
        assertEquals(BatteryPolicy.OFF_AWAKE_INSTANT, BatteryPolicy.screenOffState(I, false, plug, true, false, false));
        assertEquals("Balanced with relay always never sleeps", BatteryPolicy.OFF_AWAKE_RELAYING, BatteryPolicy.screenOffState(B, true, always, true, false, false));
        assertEquals(BatteryPolicy.OFF_AWAKE_RELAYING, BatteryPolicy.screenOffState(S, true, always, true, false, true));
        assertEquals("on Wi-Fi the Wi-Fi relay keeps it awake", BatteryPolicy.OFF_AWAKE_RELAYING, BatteryPolicy.screenOffState(B, true, wifi, true, false, true));
        assertEquals("on mobile data it sleeps", BatteryPolicy.OFF_SLEEPS, BatteryPolicy.screenOffState(B, true, wifi, true, false, false));
        assertEquals(BatteryPolicy.OFF_SLEEPS, BatteryPolicy.screenOffState(S, true, plug, true, false, true));
        assertEquals("charging with full speed on", BatteryPolicy.OFF_AWAKE_CHARGING, BatteryPolicy.screenOffState(S, true, plug, true, true, true));
        assertEquals("charging with full speed off: the plugged relay holds it", BatteryPolicy.OFF_AWAKE_RELAYING, BatteryPolicy.screenOffState(S, false, plug, true, true, true));
        assertEquals("no keets, nothing relays", BatteryPolicy.OFF_SLEEPS, BatteryPolicy.screenOffState(B, true, always, false, false, true));
        // it always agrees with the decision the service makes
        for (BatteryPolicy.Profile p : BatteryPolicy.Profile.values()) for (BatteryPolicy.DhtRelay r : BatteryPolicy.DhtRelay.values())
            for (int m = 0; m < 16; m++) {
                boolean full = (m & 1) != 0, keets = (m & 2) != 0, plugged = (m & 4) != 0, onWifi = (m & 8) != 0;
                boolean awake = BatteryPolicy.nodeAwake(BatteryPolicy.effective(p, full, plugged), false, BatteryPolicy.dhtMode(keets, r, plugged, onWifi));
                assertEquals(awake, BatteryPolicy.screenOffState(p, full, r, keets, plugged, onWifi) != BatteryPolicy.OFF_SLEEPS);
            }
        assertEquals(always, BatteryPolicy.relayFor(I));
        assertEquals(wifi, BatteryPolicy.relayFor(B));
        assertEquals(plug, BatteryPolicy.relayFor(S));
        assertEquals(10, BatteryPolicy.windowMinutes(B));
        assertEquals(20, BatteryPolicy.windowMinutes(S));
    }

    // 2.2.183: the catch-up window stays open while the tip is stale, with a cap
    @Test public void theWindowWaitsForAFreshTipButNotForever() {
        long now = 1_800_000_000_000L;
        assertTrue("tip 12 minutes old", NodeWake.extend(now, now - 12 * 60_000, 0, false));
        assertTrue(NodeWake.extend(now, now - 12 * 60_000, NodeWake.MAX_EXTENSIONS - 1, false));
        assertEquals("capped", false, NodeWake.extend(now, now - 12 * 60_000, NodeWake.MAX_EXTENSIONS, false));
        assertEquals("caught up", false, NodeWake.extend(now, now - 60_000, 0, false));
        assertEquals("exactly at the limit is fresh", false, NodeWake.extend(now, now - NodeWake.FRESH_MS, 0, false));
        assertEquals("the main lock is held anyway", false, NodeWake.extend(now, now - 12 * 60_000, 0, true));
        assertTrue("no block seen yet", NodeWake.extend(now, 0, 0, false));
    }
}
