package com.eurobuddha.minimacore.main.backup;

import android.app.Activity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.appcompat.app.AlertDialog;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** 2.2.232: Restore stays greyed out until the end of the dialog has been seen and RESTORE is typed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class TypedConfirmTest {

    @Test public void onlyTheWholeWordInAnyCaseCounts() {
        assertTrue(TypedConfirm.matches("RESTORE"));
        assertTrue(TypedConfirm.matches(" restore "));
        assertFalse(TypedConfirm.matches("REST"));
        assertFalse(TypedConfirm.matches("restore."));
        assertFalse(TypedConfirm.matches(""));
        assertFalse(TypedConfirm.matches(null));
    }

    @Test public void restoreIsGreyedOutUntilTheWordIsTyped() {
        Activity a = Robolectric.buildActivity(Activity.class).setup().get();
        android.content.Context c = new android.view.ContextThemeWrapper(a, com.eurobuddha.minimacore.R.style.Theme_MinimaCore);
        EditText typed = new EditText(c);
        ScrollView scroll = new ScrollView(c);
        scroll.addView(typed);
        AlertDialog d = new AlertDialog.Builder(c).setView(scroll)
                .setPositiveButton("Restore", (x, y) -> {}).setNegativeButton("Cancel", null).show();
        TypedConfirm.gate(d, typed);
        Button go = d.getButton(AlertDialog.BUTTON_POSITIVE);
        assertFalse("greyed out as soon as it shows", go.isEnabled());
        shadowOf(a.getMainLooper()).idle();
        assertFalse("still greyed out with nothing typed", go.isEnabled());
        typed.setText("REST");
        assertFalse(go.isEnabled());
        typed.setText("restore");
        assertTrue("a dialog that fits counts as read; the word enables it", go.isEnabled());
        typed.setText("restore.");
        assertFalse(go.isEnabled());
    }
}
