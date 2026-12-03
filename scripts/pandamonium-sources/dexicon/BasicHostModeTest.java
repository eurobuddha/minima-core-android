package com.eurobuddha.dexicon;

import android.view.View;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = HostTestApp.class)
public class BasicHostModeTest {
    @After public void closeScreen() {
        BasicTabHost.close();
        HostMode.setExit(null);
    }

    @Test public void returningTraderCanChooseBasicAndReopenIt() throws Exception {
        try (DexDb db = new DexDb(RuntimeEnvironment.getApplication())) {
            db.saveActivity(new JSONObject().put("id", "previous_trade").put("ts", 1));
        }
        MainActivity first = BasicTabHost.launch();
        View root = first.getWindow().getDecorView();
        assertNotNull(BasicTabHost.find(root, "Trade"));
        BasicViewSmokeTest.tap(root, "Basic");
        BasicTabHost.close();

        MainActivity reopened = BasicTabHost.launch();
        assertNotNull(BasicTabHost.find(reopened.getWindow().getDecorView(), "What would you like to do?"));
        assertNotNull(reopened.db().activity("previous_trade"));
    }

    @Test public void basicBackAndCloseReturnControlToHost() {
        boolean[] left = {false};
        HostMode.setExit(() -> left[0] = true);
        MainActivity screen = BasicTabHost.launch();
        View root = screen.getWindow().getDecorView();
        BasicViewSmokeTest.tap(root, "Exchange");
        assertTrue(screen.back());
        assertNotNull(BasicTabHost.find(root, "What would you like to do?"));
        assertFalse(screen.back());
        BasicViewSmokeTest.tap(root, "✕");
        assertTrue(left[0]);
    }
}
