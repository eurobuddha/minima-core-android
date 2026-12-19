package com.eurobuddha.minimacore.main.backup;

import com.eurobuddha.minimacore.main.ResyncJob;
import org.junit.Test;
import static org.junit.Assert.*;

/** 2.2.162: the safe key-uses number only ever rises, and a lower one is caught. */
public class KeyHealthTest {
    @Test public void localFloorIsMaxUsesPlusMarginNeverBelowTheNodeFloor() {
        assertEquals(ResyncJob.MIN_KEY_USES, KeyHealth.localFloor(0));
        assertEquals(ResyncJob.MIN_KEY_USES, KeyHealth.localFloor(700));
        assertEquals(5256, KeyHealth.localFloor(5000));
    }

    @Test public void raiseNeverLowers() {
        assertEquals(5256, KeyHealth.raise("2000", 5256));
        assertEquals(9000, KeyHealth.raise("9000", 5256));
        assertEquals(5256, KeyHealth.raise("", 5256));
    }

    @Test public void belowOnlyWhenASafeNumberIsKnown() {
        assertTrue(KeyHealth.below(1000, 5256L));
        assertFalse(KeyHealth.below(5256, 5256L));
        assertFalse(KeyHealth.below(1000, null));
    }
}
