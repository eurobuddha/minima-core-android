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
 * tab. The ETH side is READ-ONLY: the address the ETH Wallet derived from this node last time (its own "derivedAddr"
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

    private static final class Panel {
        final Activity a;
        final ViewGroup root;
        final LinearLayout eth;
        final LinearLayout minimaPage;
        final Handler ui = new Handler(Looper.getMainLooper());
        final ExecutorService io = Executors.newSingleThreadExecutor();
        int generation;
        CharSequence balance, error;
        /** 2.2.208 (trust review #11): keyed by the token's CONTRACT address, never its symbol - a token any contract can
         *  call "USDT" no longer replaces the real one; each line shows its symbol and full contract. */
        final Map<String, String[]> tokens = new LinkedHashMap<>();
        long updated;
        boolean loading;

        Panel(Activity activity, ViewGroup root) {
            a = activity; this.root = root;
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

            eth = new LinearLayout(a);
            eth.setOrientation(LinearLayout.VERTICAL);
            eth.setPadding(dp(20), dp(12), dp(20), dp(12));
            eth.setVisibility(View.GONE);
            root.addView(eth, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            toggle.addOnButtonCheckedListener((g, id, checked) -> {
                if (!checked) return;
                boolean showEth = id == ethButton.getId();
                minimaPage.setVisibility(showEth ? View.GONE : View.VISIBLE);
                eth.setVisibility(showEth ? View.VISIBLE : View.GONE);
                if (showEth) refresh(); else generation++;
            });
            // 2.2.165 (review): released with the Activity - no leaked listener, view tree or thread.
            final Runnable relabel = this::render;
            Language.addListener(relabel);
            if (a instanceof androidx.lifecycle.LifecycleOwner)
                ((androidx.lifecycle.LifecycleOwner) a).getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
                    // 2.2.167 (emulator): back from the ETH Wallet (first set-up, a new address) the page reads again.
                    @Override public void onResume(androidx.lifecycle.LifecycleOwner owner) {
                        if (eth.getVisibility() == View.VISIBLE) refresh();
                    }
                    @Override public void onDestroy(androidx.lifecycle.LifecycleOwner owner) {
                        Language.removeListener(relabel);
                        generation++;
                        io.shutdownNow();
                    }
                });
        }

        MaterialButton segment(String label) {
            MaterialButton b = new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            b.setId(View.generateViewId());
            b.setText(label);
            b.setAllCaps(false);
            return b;
        }

        SharedPreferences prefs() { return a.getSharedPreferences("ethwallet", Activity.MODE_PRIVATE); }

        void refresh() {
            final int request = ++generation;
            final SharedPreferences p = prefs();
            final String address = shownAddress(p);
            if (address == null) { render(); return; }
            final String url = p.getString("rpc", EthNet.MAINNET.defaultRpc);
            final List<EthNet.Token> list = new TokenStore(p).tokens();
            loading = true; error = null; render();
            if (io.isShutdown()) return;
            io.execute(() -> {
                CharSequence bal = null, err = null;
                Map<String, String[]> toks = new LinkedHashMap<>();
                try {
                    EthRpc rpc = new EthRpc(url);
                    bal = EthWallet.format(rpc.getBalance(address), 18, 6);
                    for (EthNet.Token t : list) {
                        String key = t.address.toLowerCase(java.util.Locale.ROOT);
                        try { toks.put(key, new String[]{t.symbol, EthWallet.format(EthWallet.erc20BalanceRaw(rpc, t.address, address), t.decimals, 6), t.address}); }
                        catch (Exception e) { toks.put(key, new String[]{t.symbol, "—", t.address}); }
                    }
                } catch (Exception e) {
                    err = Language.join("RPC: ", com.eurobuddha.ethwallet.EthMessages.error(e));   // the ETH Wallet's own wording
                }
                final CharSequence fb = bal, fe = err;
                ui.post(() -> {
                    if (request != generation || a.isFinishing() || a.isDestroyed()) return;
                    loading = false;
                    if (fe == null) { balance = fb; tokens.clear(); tokens.putAll(toks); updated = System.currentTimeMillis(); }
                    error = fe;
                    render();
                });
            });
        }

        void render() {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (eth.getVisibility() != View.VISIBLE && eth.getChildCount() > 0) return;
            eth.removeAllViews();
            SharedPreferences p = prefs();
            String address = shownAddress(p);
            eth.addView(text(Language.msg(l10n_eth_wallet_mainnet), 12, 0xFFF7931A, false));
            // 2.2.208 (trust review #10, #4): an imported key, or a wallet that changed since the address was pinned, is not
            // a wallet to set up - the ETH Wallet shows (or re-checks) the address itself.
            if ("import".equals(p.getString("source", null))) {
                eth.addView(text(Language.msg(R.string.l10n_eth_tab_imported), 15, color(R.color.core_text), false));
                eth.addView(button(Language.msg(R.string.l10n_eth_tab_open), this::openWallet));
                return;
            }
            if ("node".equals(p.getString("source", null)) && p.getBoolean(UNCONFIRMED, false)) {
                eth.addView(text(Language.msg(R.string.l10n_eth_tab_confirm), 15, color(R.color.core_text), false));
                eth.addView(button(Language.msg(R.string.l10n_eth_tab_open), this::openWallet));
                return;
            }
            if (address == null) {
                eth.addView(text(Language.msg(R.string.l10n_eth_tab_setup), 15, color(R.color.core_text), false));
                eth.addView(button(Language.msg(l10n_eth_wallet_setup), this::openWallet));
                return;
            }
            eth.addView(text(Language.msg(l10n_eth_wallet_your_address), 12, color(R.color.core_text_mid), false));
            // Full address, never shortened. Not selectable (2.2.165 review): it is the ETH Wallet's last confirmed address,
            // which a Vault rebuild from another phrase makes stale until the ETH Wallet re-checks it - Receive does that.
            eth.addView(text(address, 14, color(R.color.core_text), true));
            eth.addView(text(Language.msg(R.string.l10n_eth_tab_note), 11, color(R.color.core_text_mid), false));
            TextView big = text(balance == null ? "—" : Language.join(balance, " ETH"), 30, color(R.color.core_text), false);
            big.setTypeface(Typeface.DEFAULT_BOLD);
            big.setPadding(0, dp(14), 0, dp(4));
            eth.addView(big);
            for (String[] t : tokens.values()) {
                eth.addView(text(Language.join(t[1], " ", t[0]), 16, color(R.color.core_text), false));
                eth.addView(text(t[2], 11, color(R.color.core_text_mid), true));   // the full contract, never shortened
            }
            CharSequence status = loading ? Language.msg(l10n_eth_wallet_refreshing)
                    : error != null ? error
                    : updated > 0 ? Language.msg(l10n_eth_wallet_updated, Language.since(updated)) : "";
            eth.addView(text(status, 12, error != null ? 0xFFFF5B5B : color(R.color.core_text_mid), false));
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(16), 0, 0);
            View send = button(Language.msg(l10n_eth_wallet_send_action), this::openWallet);
            View receive = button(Language.msg(l10n_eth_wallet_receive_action), this::openWallet);
            LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            half.setMargins(0, 0, dp(6), 0);
            row.addView(send, half);
            LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            half2.setMargins(dp(6), 0, 0, 0);
            row.addView(receive, half2);
            eth.addView(row);
            eth.addView(button(Language.msg(l10n_eth_wallet_refresh_action), this::refresh));
        }

        /** The full ETH Wallet (same process, its own checks); it re-derives and re-pins on open. */
        void openWallet() {
            a.startActivity(new Intent().setClassName(a, ETH_WALLET));
        }

        TextView text(CharSequence value, int sp, int color, boolean mono) {
            TextView t = new TextView(a);
            Language.setText(t, value);
            t.setTextSize(sp);
            t.setTextColor(color);
            if (mono) t.setTypeface(Typeface.MONOSPACE);
            t.setPadding(0, dp(4), 0, dp(2));
            return t;
        }

        View button(CharSequence label, Runnable click) {
            MaterialButton b = new MaterialButton(a);
            Language.setText(b, label);
            b.setAllCaps(false);
            b.setGravity(Gravity.CENTER);
            b.setOnClickListener(v -> click.run());
            return b;
        }

        int color(int id) { return a.getResources().getColor(id, a.getTheme()); }
        int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
    }
}
