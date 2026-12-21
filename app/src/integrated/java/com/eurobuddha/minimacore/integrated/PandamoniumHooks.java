package com.eurobuddha.minimacore.integrated;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import com.eurobuddha.minimacore.service.MinimaService;
import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;

/** Native app screens retain their own activities and lifecycle within one APK.
 * DrawerLayout/container pattern reused from Minima Mail; this drawer opens on the left.
 */
public final class PandamoniumHooks {
    private static final String TAG = "pandamonium.navigation.shell";
    static final int BG = Color.rgb(18, 23, 27);
    static final int PANEL = Color.rgb(25, 32, 36);
    static final int TEXT = Color.rgb(244, 244, 235);
    static final int MUTED = Color.rgb(161, 174, 172);
    static final int ACCENT = Color.rgb(218, 225, 153);


    private PandamoniumHooks() {}

    // ---- 2.2.156: the integrated-app machinery lives in IntegratedShell (shared with BlackBear) ----------------
    public static boolean hasMoneyInFlight(android.content.Context ctx, int id) { return IntegratedShell.hasMoneyInFlight(ctx, id); }
    public static boolean isFrozen(android.content.Context ctx, int id) { return IntegratedShell.isFrozen(ctx, id); }
    public static CharSequence setIntegratedFrozen(android.content.Context ctx, int id, boolean frozen) { return IntegratedShell.setIntegratedFrozen(ctx, id, frozen); }
    public static boolean tradingTabVisible(android.content.Context ctx) { return IntegratedShell.tradingTabVisible(ctx); }
    public static void thawTradingTab(android.content.Context ctx) { IntegratedShell.thawTradingTab(ctx); }
    public static java.util.List<IntegratedApp> integratedApps(android.content.Context ctx) { return IntegratedShell.integratedApps(ctx); }
    public static void setIntegratedEnabled(android.content.Context ctx, int id, boolean enabled) { IntegratedShell.setIntegratedEnabled(ctx, id, enabled); }
    public static boolean integratedEnabled(android.content.Context ctx, int id) { return IntegratedShell.integratedEnabled(ctx, id); }
    public static void freshTradingIdentityAfterWipe(android.content.Context ctx) { IntegratedShell.freshTradingIdentityAfterWipe(ctx); }
    public static final String FRESH_TRADING_IDENTITY = IntegratedShell.FRESH_TRADING_IDENTITY;
    public static String tradingInFlight(android.content.Context context) { return IntegratedShell.tradingInFlight(context); }
    public static java.util.List<CharSequence> updateInFlight(android.content.Context ctx) { return IntegratedShell.updateInFlight(ctx); }
    public static com.eurobuddha.minimacore.main.BaseView createTradingTab(com.eurobuddha.minimacore.main.MainActivity activity) { return IntegratedShell.createTradingTab(activity); }
    static final String[][] DEXICON_COUNTED = IntegratedShell.DEXICON_COUNTED;
    static final int[] DEXICON_PLURALS = IntegratedShell.DEXICON_PLURALS;
    static String localiseDexicon(String english, java.util.function.Function<String, String> translate) { return IntegratedShell.localiseDexicon(english, translate); }
    static String localiseDexicon(String english, java.util.function.Function<String, String> translate,
                                  java.util.function.BiFunction<Integer, Integer, CharSequence> plural) { return IntegratedShell.localiseDexicon(english, translate, plural); }
    public static boolean requiresSecureScreen(android.app.Activity activity) { return IntegratedApps.requiresSecureScreen(activity); }



    public static void initialize(android.content.Context context) {
        com.eurobuddha.minimaapi.ethereum.EthereumTransactions.initialize(context);
        com.eurobuddha.minimaapi.direct.DirectNodeApi.install(new EmbeddedNodeTransport(context));
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        com.eurobuddha.minimaapi.direct.DirectNodeEvents.install(action -> main.post(action));
        IntegratedApps.initialize(context, main);   // this build's own apps (Pandamonium: wallet, Salon, upgrade steps)
        // Dexicon speaks the host's language (tab, dialogs, toasts and its notifications - even before the tab opens).
        com.eurobuddha.dexicon.HostMode.setTranslator(new DexiconTranslations(context));
        // 2.2.157 (review of 2.2.156): Dexicon names its host in its texts - "Back to …", "Dexicon trades with …'s own wallet",
        // and the fund-safety warning "Never clear …'s storage or uninstall it" (claim secrets of unsettled swaps). Its default
        // is "Pandamonium"; BlackBear must say BlackBear. The link factory is never used: HostMode.open is always in-process.
        com.eurobuddha.dexicon.HostMode.install((ctx, registration) -> {
            throw new IllegalStateException("Dexicon's node link is in-process (HostMode.open)");
        }, IntegratedApps.BRAND);
        // Terminal IDE's log store and the Salon's event watcher follow each app's freeze state.
        if (context.getApplicationContext() instanceof android.app.Application)
            IntegratedShell.initFreeze((android.app.Application) context.getApplicationContext());
        else IntegratedApps.syncSubscriptions(context);
    }

    public static void install(Activity raw) {
        if (!(raw instanceof AppCompatActivity)) return;
        AppCompatActivity activity = (AppCompatActivity) raw;
        int selected = PandamoniumDestinations.indexFor(activity.getClass().getName());
        if (selected < 0) return; // no drawer during seed entry, restoration or onboarding
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0 || content.findViewWithTag(TAG) != null) return;

        DrawerLayout drawer = new DrawerLayout(activity);
        drawer.setTag(TAG);
        drawer.setBackgroundColor(BG);
        new androidx.core.view.WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView())
                .setAppearanceLightStatusBars(false);
        drawer.setScrimColor(0x99000000);
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(BG);
        header.setPadding(dp(activity, 16), 0, dp(activity, 8), 0);
        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView brand = text(activity, "Minima Core", 16, TEXT);
        titles.addView(brand);
        titles.addView(text(activity, IntegratedApps.BRAND, 12, MUTED));
        titles.setGravity(Gravity.CENTER);
        titles.setTag("pandamonium.navigation.brand");
        Button menu = new Button(activity);
        menu.setText("☰");
        menu.setTextSize(25);
        menu.setTextColor(ACCENT);
        menu.setBackgroundColor(Color.TRANSPARENT);
        menu.setPadding(0, 0, 0, 0);
        Language.description(menu, Language.msg(l10n_drawer_open));

        boolean coreScreen = activity instanceof com.eurobuddha.minimacore.main.MainActivity;
        boolean walletScreen = IntegratedApps.isWalletScreen(activity);
        if (!coreScreen) {
            if (walletScreen) header.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            header.addView(titles, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
            column.addView(header);
        }
        LinearLayout original = new LinearLayout(activity);
        original.setOrientation(LinearLayout.VERTICAL);
        while (content.getChildCount() > 0) {
            View child = content.getChildAt(0);
            content.removeView(child);
            original.addView(child, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        }
        if (!walletScreen) installMenu(activity, original, column, menu);
        if (coreScreen) {
            androidx.appcompat.widget.Toolbar toolbar = original.findViewById(com.eurobuddha.minimacore.R.id.toolbar);
            toolbar.addView(titles, new androidx.appcompat.widget.Toolbar.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            // 2.2.215, PandaMinima (UX audit): the main screen's toolbar follows light and dark mode, so its brand lines use
            // the theme's text colours - the dark-header ones were near-white on white in light mode.
            if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) {
                brand.setTextColor(activity.getColor(com.eurobuddha.minimacore.R.color.core_text));
                if (titles.getChildCount() > 1 && titles.getChildAt(1) instanceof TextView)
                    ((TextView) titles.getChildAt(1)).setTextColor(activity.getColor(com.eurobuddha.minimacore.R.color.core_text_mid));
            }
        }
        column.addView(original, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        drawer.addView(column, new DrawerLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(PANEL);
        panel.setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 12));
        TextView heading = text(activity, "Minima Core", 25, TEXT);
        panel.addView(heading);
        TextView subtitle = text(activity, IntegratedApps.BRAND, 12, MUTED);
        subtitle.setPadding(0, dp(activity, 4), 0, dp(activity, 16));
        panel.addView(subtitle);
        android.content.SharedPreferences navigation = activity.getSharedPreferences("pandamonium_navigation", android.content.Context.MODE_PRIVATE);
        RecyclerView entries = new RecyclerView(activity);
        entries.setTag("pandamonium.navigation.entries");
        entries.setLayoutManager(new LinearLayoutManager(activity));
        class AppList extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
            final java.util.List<Integer> order = IntegratedShell.drawerOrder(navigation);
            boolean dragging;
            AppList() { setHasStableIds(true); }
            void reload() {
                java.util.List<Integer> saved = IntegratedShell.drawerOrder(navigation);
                if (!dragging && !order.equals(saved)) { order.clear(); order.addAll(saved); notifyDataSetChanged(); }
            }
            @Override public long getItemId(int position) { return order.get(position); }
            @Override public int getItemCount() { return order.size(); }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                TextView entry = text(activity, "", 16, TEXT);
                entry.setGravity(Gravity.CENTER_VERTICAL);
                entry.setPadding(dp(activity, 16), 0, dp(activity, 12), 0);
                entry.setCompoundDrawablePadding(dp(activity, 12));
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(-1, dp(activity, 50));
                lp.bottomMargin = dp(activity, 4);
                entry.setLayoutParams(lp);
                return new RecyclerView.ViewHolder(entry) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                final int destination = order.get(position);
                TextView entry = (TextView) holder.itemView;
                entry.setText(PandamoniumDestinations.NAMES[destination]);
                android.graphics.drawable.Drawable icon = androidx.appcompat.content.res.AppCompatResources
                        .getDrawable(activity, PandamoniumDestinations.ICONS[destination]).mutate();
                if (destination == 0) icon.setTint(destination == selected ? BG : TEXT);
                icon.setBounds(0, 0, dp(activity, 30), dp(activity, 30));
                entry.setCompoundDrawablesRelative(icon, null, null, null);
                entry.setTextColor(destination == selected ? BG : TEXT);
                Language.description(entry, destination == selected
                        ? Language.msg(l10n_drawer_selected, PandamoniumDestinations.NAMES[destination])
                        : PandamoniumDestinations.NAMES[destination]);
                entry.setSelected(destination == selected);
                GradientDrawable shape = new GradientDrawable();
                shape.setColor(destination == selected ? ACCENT : PANEL);
                shape.setCornerRadius(dp(activity, 10));
                entry.setBackground(shape);
                entry.setOnClickListener(v -> {
                    if (dragging) return;
                    drawer.closeDrawer(Gravity.LEFT);
                    if (PandamoniumDestinations.CLASSES[destination].equals(activity.getClass().getName())) return;
                    if (destination != 0 && (MinimaService.minima == null || MinimaService.haveStartedShutdown())) {
                        Toast.makeText(activity, Language.text(activity, l10n_drawer_start_node), Toast.LENGTH_LONG).show();
                        return;
                    }
                    Intent intent = new Intent();
                    if (PandamoniumDestinations.DEXICON.equals(PandamoniumDestinations.CLASSES[destination])) {
                        intent.setClass(activity, com.eurobuddha.minimacore.main.MainActivity.class).putExtra("pandamonium_tab", "dexicon");
                        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        activity.startActivity(intent);
                        return;
                    }
                    intent.setClassName(activity.getPackageName(), PandamoniumDestinations.CLASSES[destination]);
                    intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    activity.startActivity(intent);
                });
            }
        }
        AppList appList = new AppList();
        entries.setAdapter(appList);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public int getDragDirs(RecyclerView view, RecyclerView.ViewHolder holder) {
                return holder.getBindingAdapterPosition() > 0 ? super.getDragDirs(view, holder) : 0;
            }
            @Override public boolean onMove(RecyclerView view, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int start = from.getBindingAdapterPosition(), end = to.getBindingAdapterPosition();
                if (start <= 0 || end <= 0 || start >= appList.order.size() || end >= appList.order.size()) return false;
                appList.order.add(end, appList.order.remove(start));
                appList.notifyItemMoved(start, end);
                navigation.edit().putString("app_order", PandamoniumOrder.encode(appList.order)).apply();
                return true;
            }
            @Override public void onSwiped(RecyclerView.ViewHolder holder, int direction) {}
            @Override public void onSelectedChanged(RecyclerView.ViewHolder holder, int state) {
                appList.dragging = state == ItemTouchHelper.ACTION_STATE_DRAG;
                if (appList.dragging && holder != null) {
                    holder.itemView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    holder.itemView.setAlpha(.8f);
                }
                super.onSelectedChanged(holder, state);
            }
            @Override public void clearView(RecyclerView view, RecyclerView.ViewHolder holder) {
                super.clearView(view, holder);
                holder.itemView.setAlpha(1f);
            }
        }).attachToRecyclerView(entries);
        panel.addView(entries, new LinearLayout.LayoutParams(-1, 0, 1));
        Button language = new Button(activity);
        language.setTag("pandamonium.navigation.language");
        Language.setText(language, Language.msg(l10n_language_title));
        language.setAllCaps(false);
        language.setTextColor(ACCENT);
        language.setBackgroundColor(Color.TRANSPARENT);
        language.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        language.setMinHeight(dp(activity, 48));
        language.setOnClickListener(v -> {
            drawer.closeDrawer(Gravity.LEFT);
            Language.choose(activity, false);
        });
        panel.addView(language, new LinearLayout.LayoutParams(-1, -2));
        TextView mode = text(activity, modeLabel(), 11, MUTED);
        mode.setPadding(0, dp(activity, 12), 0, 0);
        panel.addView(mode);
        int width = Math.min(dp(activity, 330), (int)(activity.getResources().getDisplayMetrics().widthPixels * .88f));
        drawer.addView(panel, new DrawerLayout.LayoutParams(width, -1, Gravity.LEFT));
        drawer.setDrawerTitle(Gravity.LEFT, Language.text(activity, l10n_drawer_apps));
        menu.setOnClickListener(v -> {
            appList.reload();
            Language.setText(mode, modeLabel());
            drawer.openDrawer(Gravity.LEFT);
        });

        OnBackPressedCallback back = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { drawer.closeDrawer(Gravity.LEFT); }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, back);
        drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override public void onDrawerOpened(View view) {
                appList.reload();
                Language.setText(mode, modeLabel());
                drawer.setDrawerTitle(Gravity.LEFT, Language.text(activity, l10n_drawer_apps));
                back.setEnabled(true);
            }
            @Override public void onDrawerClosed(View view) { back.setEnabled(false); menu.requestFocus(); }
        });
        content.addView(drawer, new ViewGroup.LayoutParams(-1, -1));
        ViewCompat.setOnApplyWindowInsetsListener(drawer, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // DrawerLayout positions children using margins, ignoring its own padding.
            // Keep both the header and drawer title below the status bar/cutout.
            DrawerLayout.LayoutParams bodyParams = (DrawerLayout.LayoutParams) column.getLayoutParams();
            DrawerLayout.LayoutParams panelParams = (DrawerLayout.LayoutParams) panel.getLayoutParams();
            if (bodyParams.topMargin != bars.top || bodyParams.leftMargin != bars.left || bodyParams.rightMargin != bars.right) {
                bodyParams.topMargin = bars.top; bodyParams.leftMargin = bars.left; bodyParams.rightMargin = bars.right;
                column.setLayoutParams(bodyParams);
            }
            if (panelParams.topMargin != bars.top || panelParams.leftMargin != bars.left) {
                panelParams.topMargin = bars.top; panelParams.leftMargin = bars.left;
                panel.setLayoutParams(panelParams);
            }
            panel.setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 12) + bars.bottom);
            // Existing app roots still handle bottom/IME insets. Avoid counting the status bar twice.
            return new WindowInsetsCompat.Builder(insets)
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, bars.bottom))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE).build();
        });
        ViewCompat.requestApplyInsets(drawer);
    }

    public static com.eurobuddha.minimacore.main.BaseView createUtilityTab(
            com.eurobuddha.minimacore.main.MainActivity activity) {
        com.eurobuddha.history.HistoryScreen.sRowDetails = com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA;   // 2.2.219
        return new HistoryTabView(activity);
    }






    private static void installMenu(AppCompatActivity activity, ViewGroup original,
                                    LinearLayout column, Button menu) {
        // An app that REBUILDS its header at runtime (AtomiX re-renders every ~30s)
        // draws its own nav button each rebuild and opts out here - anything we
        // insert once would die with the first rebuild.
        if (original.findViewWithTag("pandamonium.app.toolbar.self") != null) return;
        View target = activity instanceof com.eurobuddha.minimacore.main.MainActivity
                ? original.findViewById(com.eurobuddha.minimacore.R.id.toolbar)
                : original.findViewWithTag("pandamonium.app.toolbar");
        if (target instanceof androidx.appcompat.widget.Toolbar) {
            androidx.appcompat.widget.Toolbar toolbar = (androidx.appcompat.widget.Toolbar) target;
            if (activity instanceof com.eurobuddha.minimacore.main.MainActivity) toolbar.setTitle("");
            androidx.appcompat.graphics.drawable.DrawerArrowDrawable icon =
                    new androidx.appcompat.graphics.drawable.DrawerArrowDrawable(activity);
            icon.setColor(com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA && activity instanceof com.eurobuddha.minimacore.main.MainActivity
                    ? activity.getColor(com.eurobuddha.minimacore.R.color.core_text) : ACCENT);   // 2.2.215: readable in light mode
            toolbar.setNavigationIcon(icon);
            Language.navigationDescription(toolbar, Language.msg(l10n_drawer_open));
            toolbar.setNavigationOnClickListener(v -> menu.performClick());
        } else if (target instanceof LinearLayout && ((LinearLayout) target).getOrientation() == LinearLayout.HORIZONTAL) {
            ((LinearLayout) target).addView(menu, 0, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
        } else if (target != null && target.getParent() instanceof ViewGroup) {
            // Entropy's header is vertical; keep its controls together beside navigation.
            ViewGroup parent = (ViewGroup) target.getParent();
            int index = parent.indexOfChild(target);
            ViewGroup.LayoutParams params = target.getLayoutParams();
            parent.removeView(target);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            row.addView(target, new LinearLayout.LayoutParams(0, -2, 1));
            parent.addView(row, index, params);
        } else {
            // Secondary IDE editor has no app header tag; navigation remains below the brand.
            LinearLayout row = new LinearLayout(activity);
            row.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            column.addView(row);
        }
    }

    private static CharSequence modeLabel() {
        return org.minima.system.params.GeneralParams.USE_BLOCK_AS_KEYUSES
                ? Language.msg(l10n_drawer_block_mode) : Language.msg(l10n_drawer_classic_mode);
    }

    static TextView text(Activity a, CharSequence value, int size, int color) {
        TextView view = new TextView(a); Language.setText(view, value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return view;
    }
    static int dp(Activity a, int value) { return Math.round(value * a.getResources().getDisplayMetrics().density); }
}
