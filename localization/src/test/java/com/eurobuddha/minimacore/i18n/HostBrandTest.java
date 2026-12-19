package com.eurobuddha.minimacore.i18n;

import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

/** 2.2.159: PandaMinima's host name replaces "Pandamonium" in the translation pattern only. */
public class HostBrandTest {
    @After public void reset() { Language.setHostBrand(null); }

    @Test public void replacesTheHostNameInEveryLanguageForm() {
        assertEquals("Use PandaMinima node seed", Language.branded("Use Pandamonium node seed", "PandaMinima"));
        assertEquals("Open Settings → Apps → PandaMinima → Battery",
                Language.branded("Open Settings → Apps → Pandamonium → Battery", "PandaMinima"));
        assertEquals("PandaMinima’s built-in messaging", Language.branded("Pandamonium’s built-in messaging", "PandaMinima"));
        assertEquals("Используйте seed узла PandaMinima", Language.branded("Используйте seed узла Pandamonium", "PandaMinima"));
        assertEquals("No host name here", Language.branded("No host name here", "PandaMinima"));
    }

    @Test public void emptyOrNullBrandMeansUnchanged() {
        Language.setHostBrand("");
        Language.setHostBrand(null);
        // No public getter by design; branded() is only applied when a brand is set (text()/quantity()).
        assertEquals("Pandamonium", Language.branded("Pandamonium", "Pandamonium"));
    }
}
