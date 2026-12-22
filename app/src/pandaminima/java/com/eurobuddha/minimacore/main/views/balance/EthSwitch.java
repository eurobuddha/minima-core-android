package com.eurobuddha.minimacore.main.views.balance;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.eurobuddha.ethwallet.eth.EthNet;
import com.eurobuddha.ethwallet.eth.EthRpc;
import com.eurobuddha.ethwallet.eth.EthWallet;
import com.eurobuddha.ethwallet.eth.TokenStore;
import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.i18n.Language;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.eurobuddha.minimacore.i18n.R.string.*;

/**
 * 2.2.161 (PandaMinima only; owner 19 Dec 2026 "eth inside wallet tab"): a Minima | ETH switch at the top of the Wallet
 * tab. 2.2.233: the ETH side is the real ETH Wallet screen (see Panel); the notes below describe 2.2.161-2.2.232. The ETH side is READ-ONLY: the address the ETH Wallet derived from this node last time (its own "derivedAddr"
 * pin, node source only) in full, and its ETH + token balances over the ETH Wallet's own RPC setting and token list.
 * No key is derived, loaded or held here; Send and Receive open the ETH Wallet screen, whose audited code does every
 * signing, pinning and address-change check. Called by name from BalanceView, so no bear carries it.
 */
public final class EthSwitch {
    private EthSwitch() {}

    private static final java.util.regex.Pattern ADDR = java.util.regex.Pattern.compile("^0x[0-9a-fA-F]{40}$");
    static final String ETH_WALLET = "com.eurobuddha.ethwallet.MainActivity";

    /** 2.2.208 (trust review #4): set when this phone's wallet changed (reset, restore, phrase rebuild); cleared by the
     *  ETH Wallet when it has derived and pinned the address again. Until then the old pin is not shown as current. */
    public static final String UNCONFIRMED = "pinUnconfirmed";

    /** The address to show, or null: only a node-derived wallet that has pinned a well-formed address, confirmed since
     *  the last wallet change. */
    static String shownAddress(SharedPreferences prefs) {
        if (!"node".equals(prefs.getString("source", null))) return null;
        if (prefs.getBoolean(UNCONFIRMED, false)) return null;
        String a = prefs.getString("derivedAddr", null);
        return a != null && ADDR.matcher(a).matches() ? a : null;
    }

    public static void attach(Activity activity, ViewGroup root) {
        new Panel(activity, root);
    }

    /** 2.2.233 (owner on the Fold): the ETH side is the REAL ETH Wallet screen (ethwallet.EthScreen, generated from the ETH
     *  Wallet's own Activity code), not the read-only text summary 2.2.161-2.2.232 showed there. */
    private static final class Panel {
        final Activity a;
        final android.widget.FrameLayout eth;
        final LinearLayout minimaPage;
        com.eurobuddha.ethwallet.EthScreen screen;   // created the first time ETH is shown
        boolean hostResumed = true;

        Panel(Activity activity, ViewGroup root) {
            a = activity;
            // The Wallet tab's own views move, unchanged and in order, into one Minima page (BalanceView keeps its
            // references to them); the switch shows that page or the ETH page, never touching their own visibility.
            minimaPage = new LinearLayout(a);
            minimaPage.setOrientation(LinearLayout.VERTICAL);
            while (root.getChildCount() > 0) {
                View v = root.getChildAt(0);
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                root.removeViewAt(0);
                minimaPage.addView(v, lp);
            }
            root.addView(minimaPage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            MaterialButtonToggleGroup toggle = new MaterialButtonToggleGroup(a);
            toggle.setSingleSelection(true);
            toggle.setSelectionRequired(true);
            MaterialButton minima = segment("Minima"), ethButton = segment("ETH");
            toggle.addView(minima, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            toggle.addView(ethButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            toggle.check(minima.getId());
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.setMargins(dp(16), dp(8), dp(16), dp(4));
            root.addView(toggle, 0, tp);

            eth = new android.widget.FrameLayout(a);
            eth.setVisibility(View.GONE);
            root.addView(eth, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            toggle.addOnButtonCheckedListener((g, id, checked) -> {
                if (!checked) return;
                boolean showEth = id == ethButton.getId();
                minimaPage.setVisibility(showEth ? View.GONE : View.VISIBLE);
                eth.setVisibility(showEth ? View.VISIBLE : View.GONE);
                if (showEth) show();
            });
            if (a instanceof androidx.lifecycle.LifecycleOwner)
                ((androidx.lifecycle.LifecycleOwner) a).getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
                    @Override public void onResume(androidx.lifecycle.LifecycleOwner owner) {
                        hostResumed = true;
                        if (screen != null && eth.getVisibility() == View.VISIBLE) screen.resume();
                    }
                    @Override public void onPause(androidx.lifecycle.LifecycleOwner owner) { hostResumed = false; }
                    @Override public void onDestroy(androidx.lifecycle.LifecycleOwner owner) {
                        if (screen != null) screen.destroy();
                    }
                });
        }

        /** First show creates the ETH Wallet screen in the page (it pairs, derives and pins exactly as the ETH Wallet does);
         *  later shows resume it, which re-checks the node like returning to the ETH Wallet. */
        void show() {
            if (screen == null) {
                if (!(a instanceof androidx.appcompat.app.AppCompatActivity)) return;
                screen = new com.eurobuddha.ethwallet.EthScreen((androidx.appcompat.app.AppCompatActivity) a, eth);
                screen.create();
            } else if (hostResumed) {
                screen.resume();
            }
        }

        MaterialButton segment(String label) {
            MaterialButton b = new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            b.setId(View.generateViewId());
            b.setText(label);
            b.setAllCaps(false);
            return b;
        }

        int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
    }
}
