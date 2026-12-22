package com.eurobuddha.minimacore.launcher;

import com.eurobuddha.minimacore.BuildConfig;
import com.eurobuddha.minimacore.integrated.PandamoniumDestinations;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** 2.2.160: the onboarding offers every Pandamonium app except the four every PandaMinima has. */
public class OnboardingChoicesTest {
    @Test public void offersEveryOptionalAppOnce() {
        List<Integer> ids = OnboardingActivity.choosable();
        assertEquals(PandamoniumDestinations.CLASSES.length - 4, ids.size());
        for (int id : ids) {
            assertTrue(id > 0);
            assertFalse(OnboardingActivity.ALWAYS.contains(PandamoniumDestinations.CLASSES[id]));
        }
        assertTrue(ids.contains(PandamoniumDestinations.indexFor(OnboardingActivity.MINIMA_WALLET)));
    }

    @Test public void theAlwaysListNamesRealApps() {
        for (String cls : OnboardingActivity.ALWAYS) assertTrue(cls, PandamoniumDestinations.indexFor(cls) >= 0);
    }

    @Test public void thisBuildIsPandaMinima() {
        assertTrue(BuildConfig.PANDAMINIMA);
        assertTrue(BuildConfig.PANDAMONIUM);
        assertEquals("ltd.pickledigital.pandaminima", BuildConfig.APPLICATION_ID);
        assertEquals("b6ca2637dce3ddddc3a315bec7c21d5cf101a70b18fffc098504d27afa4dc69e", BuildConfig.UPDATE_CERT_SHA256);   // 2.2.226: the new family key
        assertEquals(29001, BuildConfig.NODE_PORT);
    }
}
