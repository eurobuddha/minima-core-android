package com.eurobuddha.minimacore.i18n;

import android.app.Application;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/**
 * Seed-reset class of dialog: a long warning plus a tall custom view (24 word boxes). The action
 * buttons must stay fully inside the dialog window on a Fold cover screen, a Fold inner screen and
 * a small phone, also at font scale 1.3.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LanguageDialogScrollTest {
    private static final String WARNING = "Rebuilding keys from the seed restarts the node and cannot be undone. ".repeat(40);

    private void assertButtonsInsideWindow(float fontScale) {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).get();
        activity.setTheme(com.google.android.material.R.style.Theme_Material3_DayNight);
        Configuration config = new Configuration(activity.getResources().getConfiguration());
        config.fontScale = fontScale;
        activity.getResources().updateConfiguration(config, activity.getResources().getDisplayMetrics());

        LinearLayout words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 24; i++) words.addView(new EditText(activity));
        // Robolectric measures text with fake metrics, so a long message stays one line high. This
        // filler stands in for the real height of 24 boxes plus a long warning at a large font.
        View tall = new View(activity);
        tall.setMinimumHeight(4000);
        words.addView(tall, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 4000));

        AlertDialog dialog = new LanguageDialog(activity)
                .setTitle("Rebuild keys")
                .setMessage(WARNING)
                .setView(words)
                .setPositiveButton("Rebuild", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();

        // A real dialog window is wrap_content: its height is AT_MOST the screen. Robolectric's window
        // is always exactly screen-sized, which hides the bug, so measure the dialog's own panel the
        // way a wrap_content window does.
        android.view.ViewGroup panel = dialog.findViewById(androidx.appcompat.R.id.parentPanel);
        int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
        int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
        panel.measure(View.MeasureSpec.makeMeasureSpec(screenWidth - 96, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.AT_MOST));
        panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
        Rect window = new Rect(0, 0, panel.getWidth(), panel.getHeight());
        assertTrue("dialog taller than the screen: " + panel.getHeight(), panel.getHeight() <= screenHeight);
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button button = dialog.getButton(which);
            assertTrue("button not laid out", button.getHeight() > 0 && button.getWidth() > 0);
            Rect inPanel = new Rect();
            button.getDrawingRect(inPanel);
            panel.offsetDescendantRectToMyCoords(button, inPanel);
            assertTrue("button " + inPanel + " outside window " + window, window.contains(inPanel));
        }
    }

    @Test @Config(qualifiers = "w344dp-h820dp") public void foldCover() { assertButtonsInsideWindow(1.0f); }
    @Test @Config(qualifiers = "w344dp-h820dp") public void foldCoverLargeFont() { assertButtonsInsideWindow(1.3f); }
    @Test @Config(qualifiers = "w600dp-h620dp") public void foldInner() { assertButtonsInsideWindow(1.0f); }
    @Test @Config(qualifiers = "w600dp-h620dp") public void foldInnerLargeFont() { assertButtonsInsideWindow(1.3f); }
    @Test @Config(qualifiers = "w320dp-h480dp") public void smallPhone() { assertButtonsInsideWindow(1.0f); }
    @Test @Config(qualifiers = "w320dp-h480dp") public void smallPhoneLargeFont() { assertButtonsInsideWindow(1.3f); }
}
