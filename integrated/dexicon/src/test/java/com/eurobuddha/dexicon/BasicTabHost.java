package com.eurobuddha.dexicon;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.eurobuddha.dexicon.ui.Screen;

import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

/** Runs standalone BasicViewSmokeTest against the embedded screen's host-slot entry point. */
public final class BasicTabHost implements Screen.Host {
    public static class Activity extends AppCompatActivity {
        @Override protected void onCreate(android.os.Bundle saved) {
            setTheme(R.style.pm_dexicon_Theme_Dexicon);
            super.onCreate(saved);
        }
    }

    private final ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
    private final FrameLayout slot = new FrameLayout(controller.get());
    private final MainActivity screen;
    private static BasicTabHost current;
    private static MockedConstruction<DirectLink> offlineNode;

    private BasicTabHost() {
        activity().setContentView(slot);
        screen = new MainActivity(this);
        screen.create(null);
        screen.start();
        screen.resume();
    }

    static MainActivity launch() {
        // The process-wide trading service outlives a tab. Give this offline fixture its own
        // transport so it cannot leave a real node-event listener in the next test's process.
        offlineNode = Mockito.mockConstruction(DirectLink.class);
        try {
            current = new BasicTabHost();
            return current.screen;
        } catch (RuntimeException | Error e) {
            offlineNode.close();
            offlineNode = null;
            throw e;
        }
    }

    static void close() {
        if (current == null) return;
        current.screen.pause();
        current.screen.stop();
        current.screen.destroy();
        current.controller.pause().stop().destroy();
        current = null;
        offlineNode.close();
        offlineNode = null;
    }

    static TextView find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) view;
            for (int i = 0; i < children.getChildCount(); i++) {
                TextView found = find(children.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override public AppCompatActivity activity() { return controller.get(); }
    @Override public FrameLayout slot() { return slot; }
    @Override public boolean allowWindowChanges() { return false; }
    @Override public void finishScreen() {}
}
