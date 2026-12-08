package com.eurobuddha.minimacore.i18n;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reuses Parlons' native bindings while retaining the dialog, inputs and listeners. */
public class LanguageDialog extends com.google.android.material.dialog.MaterialAlertDialogBuilder {
    private CharSequence title, message;
    private View content;
    private final Map<Integer, CharSequence> buttons = new HashMap<>();

    public LanguageDialog(Context context) { super(context); }
    public LanguageDialog(Context context, int theme) { super(context, theme); }
    @Override public LanguageDialog setTitle(CharSequence value) {
        title = value; super.setTitle(value); return this;
    }
    @Override public LanguageDialog setMessage(CharSequence value) {
        message = value; super.setMessage(value); return this;
    }
    @Override public LanguageDialog setView(View value) {
        content = value; super.setView(value); return this;
    }
    @Override public LanguageDialog setPositiveButton(CharSequence text, DialogInterface.OnClickListener action) {
        buttons.put(AlertDialog.BUTTON_POSITIVE, text); super.setPositiveButton(text, action); return this;
    }
    @Override public LanguageDialog setNegativeButton(CharSequence text, DialogInterface.OnClickListener action) {
        buttons.put(AlertDialog.BUTTON_NEGATIVE, text); super.setNegativeButton(text, action); return this;
    }
    @Override public LanguageDialog setNeutralButton(CharSequence text, DialogInterface.OnClickListener action) {
        buttons.put(AlertDialog.BUTTON_NEUTRAL, text); super.setNeutralButton(text, action); return this;
    }
    /** IDs remain stable even while their visible labels change. */
    public LanguageDialog actions(List<Integer> resources, DialogInterface.OnClickListener action) {
        CharSequence[] labels = new CharSequence[resources.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = Language.msg(resources.get(i));
        return setItems(labels, action);
    }
    @Override public LanguageDialog setItems(CharSequence[] items, DialogInterface.OnClickListener action) {
        CharSequence[] labels = items.clone();
        super.setAdapter(new ArrayAdapter<CharSequence>(getContext(),
                androidx.appcompat.R.layout.select_dialog_item_material, android.R.id.text1, labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                View view = super.getView(position, recycled, parent);
                TextView label = view.findViewById(android.R.id.text1);
                Language.setText(label, getItem(position));
                return view;
            }
        }, action);
        return this;
    }
    @Override public LanguageDialog setSingleChoiceItems(CharSequence[] items, int checked,
                                                         DialogInterface.OnClickListener action) {
        CharSequence[] labels = items.clone();
        super.setSingleChoiceItems(new ArrayAdapter<CharSequence>(getContext(),
                androidx.appcompat.R.layout.select_dialog_singlechoice_material, android.R.id.text1, labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                View view = super.getView(position, recycled, parent);
                Language.setText(view.findViewById(android.R.id.text1), getItem(position));
                return view;
            }
        }, checked, action);
        return this;
    }
    @Override public AlertDialog create() {
        if (title instanceof Language.Message) {
            TextView heading = new TextView(getContext());
            heading.setTextAppearance(android.R.style.TextAppearance_Material_Title);
            int padding = Math.round(24 * getContext().getResources().getDisplayMetrics().density);
            heading.setPadding(padding, padding, padding, padding / 2);
            Language.setText(heading, title);
            super.setCustomTitle(heading);
        }
        if (message != null && content != null) {
            // AlertDialog lays a message panel AND a custom panel out as a weighted LinearLayout, which
            // does not shrink either to protect the button bar: on a short or large-font screen the
            // buttons are pushed off the window. A custom panel alone IS squeezed to fit, so the
            // message and the view share one ScrollView there and the platform button bar stays put.
            Context c = getContext();
            android.util.TypedValue style = new android.util.TypedValue();
            c.getTheme().resolveAttribute(com.google.android.material.R.attr.materialAlertDialogBodyTextStyle, style, true);
            TextView text = style.resourceId != 0 ? new TextView(c, null, 0, style.resourceId) : new TextView(c);
            if (style.resourceId == 0) text.setTextAppearance(android.R.style.TextAppearance_Material_Body1);
            int side = Math.round(24 * c.getResources().getDisplayMetrics().density);
            text.setPadding(side, 0, side, side / 2);
            Language.setText(text, message);
            android.widget.LinearLayout column = new android.widget.LinearLayout(c);
            column.setOrientation(android.widget.LinearLayout.VERTICAL);
            column.addView(text);
            column.addView(content);
            android.widget.ScrollView scroll = new android.widget.ScrollView(c);
            scroll.addView(column);
            super.setMessage((CharSequence) null);
            super.setView(scroll);
        }
        AlertDialog dialog = super.create();
        CharSequence body = message;
        Map<Integer, CharSequence> labels = new HashMap<>(buttons);
        // Attach after AlertDialog creates its controls. Keep the caller's on-show
        // listener free for PIN validation and other existing button handlers.
        dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                TextView text = dialog.findViewById(android.R.id.message);
                if (text != null && body instanceof Language.Message) Language.setText(text, body);
                for (Map.Entry<Integer, CharSequence> entry : labels.entrySet()) {
                    TextView button = dialog.getButton(entry.getKey());
                    if (button != null) Language.setText(button, entry.getValue());
                }
            }
            @Override public void onViewDetachedFromWindow(View view) {}
        });
        return dialog;
    }
}
