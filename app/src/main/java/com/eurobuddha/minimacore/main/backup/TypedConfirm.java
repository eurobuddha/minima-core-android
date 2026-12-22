package com.eurobuddha.minimacore.main.backup;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.appcompat.app.AlertDialog;

import java.util.Locale;

/**
 * 2.2.232 (owner, on the Fold): a "type RESTORE" dialog taller than the screen let Restore be tapped before the box
 * at its bottom had even been seen, ending in "Not confirmed - nothing was changed". In PandaMinima the Restore button
 * now stays greyed out until the dialog has been scrolled to its end (or fits without scrolling) AND the box holds
 * RESTORE. The click handlers still check the word, so the old flavours keep exactly their behaviour.
 */
final class TypedConfirm {
    private TypedConfirm() {}

    static final String WORD = "RESTORE";

    /** RESTORE in any case, spaces around it ignored - the same test the click handlers apply. */
    static boolean matches(CharSequence typed) {
        return typed != null && WORD.equals(typed.toString().trim().toUpperCase(Locale.UK));
    }

    /** Has the reader reached the end: no scroll view, or one that cannot scroll further down. */
    static boolean atEnd(ScrollView scroll) {
        return scroll == null || !scroll.canScrollVertically(1);
    }

    /** Call right after show(). PandaMinima only. */
    static void gate(AlertDialog dialog, EditText typed) {
        if (!com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) return;
        Button go = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (go == null) return;
        ScrollView scroll = null;
        for (ViewParent p = typed.getParent(); p != null; p = p.getParent())
            if (p instanceof ScrollView) { scroll = (ScrollView) p; break; }
        final ScrollView s = scroll;
        final boolean[] seenEnd = {false};
        final Runnable update = () -> {
            if (atEnd(s)) seenEnd[0] = true;   // once seen, stays seen (the keyboard can shrink the dialog later)
            go.setEnabled(seenEnd[0] && matches(typed.getText()));
        };
        go.setEnabled(false);
        if (s != null) s.setOnScrollChangeListener((v, x, y, oldX, oldY) -> update.run());
        typed.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { update.run(); }
        });
        typed.post(update);   // after the first layout: a dialog that fits counts as read
    }
}
