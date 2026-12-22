"""2.2.233 (owner 22 Dec 2026, on the Fold: the Wallet tab's ETH side "doesn't have any of the formatting, none of the
icons ... I can't send, I can't refresh"). Since 2.2.161 PandaMinima's Wallet tab showed a home-made, read-only text
summary on its ETH side and sent every action to the ETH Wallet screen. It now shows the REAL ETH Wallet screen there.

EthScreen is generated from the ETH Wallet's own MainActivity source (the audited code, unchanged in every line that
does keys, pinning, signing, sending or checks): only the Activity plumbing is swapped for a host's - it is a themed
context on the core Activity, draws into a slot instead of a window, registers its result launchers in the host's
registry (and unregisters them), and is created / resumed / destroyed by the slot's owner. The standalone ETH Wallet
Activity is untouched, so Pandamonium and BlackBear are unchanged. Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

HOST = '''public class EthScreen extends android.view.ContextThemeWrapper implements NodeApi.PairingListener {

    // ---- 2.2.233: generated from MainActivity by scripts/adapt-pandamonium-review-eth-embed.py - the ETH Wallet screen
    // embedded in a host's slot (PandaMinima's Wallet tab). Everything below the plumbing is MainActivity's own code. ----
    private final androidx.appcompat.app.AppCompatActivity host;
    private final android.view.ViewGroup slot;
    private boolean destroyed;
    private int launcherCount;
    private final java.util.List<ActivityResultLauncher<?>> launchers = new java.util.ArrayList<>();

    public EthScreen(androidx.appcompat.app.AppCompatActivity host, android.view.ViewGroup slot) {
        super(host, R.style.pm_ethwallet_Theme_EthWallet);
        this.host = host;
        this.slot = slot;
    }

    public boolean isFinishing() { return destroyed || host.isFinishing(); }
    public boolean isDestroyed() { return destroyed || host.isDestroyed(); }

    private void setContentView(View content) {
        slot.removeAllViews();
        slot.addView(content, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private <I, O> ActivityResultLauncher<I> registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContract<I, O> contract,
            androidx.activity.result.ActivityResultCallback<O> callback) {
        ActivityResultLauncher<I> l = host.getActivityResultRegistry().register(
                "ethscreen-" + System.identityHashCode(this) + "-" + (++launcherCount), contract, callback);
        launchers.add(l);
        return l;
    }

    /** The host's system bars are the host's: the tab already sits inside them. */
    private void applyInsets() {}
'''


def adapt(root):
    base = root / 'ethwallet/src/main/java/com/eurobuddha/ethwallet'
    s = (base / 'MainActivity.java').read_text()

    def swap(old, new, count=1):
        nonlocal s
        assert s.count(old) == count, ('ETH Wallet source drift', old[:70], s.count(old))
        s = s.replace(old, new)

    swap('public class MainActivity extends AppCompatActivity implements NodeApi.PairingListener {\n', HOST)
    swap('''    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        Language.configurationChanged(this);''', '''    public void configurationChanged(android.content.res.Configuration config) {
        Language.configurationChanged(this);''')
    swap('''    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
''', '''    public void create() {
''')
    swap('''    @Override protected void onResume() {
        super.onResume();
''', '''    public void resume() {
''')
    swap('''    @Override protected void onDestroy() {
''', '''    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        for (ActivityResultLauncher<?> l : launchers) l.unregister();
        launchers.clear();
''')
    swap('        super.onDestroy();\n', '')
    swap('''    private void applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sb = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(0, sb.top, 0, sb.bottom);
            return insets;
        });
    }
''', '')
    swap('RESULT_OK', 'android.app.Activity.RESULT_OK')
    s = s.replace('MainActivity.this', 'EthScreen.this')
    assert 'extends AppCompatActivity' not in s and 'super.on' not in s, 'Activity plumbing left in EthScreen'
    (base / 'EthScreen.java').write_text(s)


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
