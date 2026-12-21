"""2.2.209 (trust review #12, #13): the ETH Wallet shows what it signs and never silently ignores a setting.

#12 The send confirmation shows the amount that is signed (the typed amount floored to the token's decimals), not the
    text that was typed: 1.1234567 USDC (6 decimals) is shown as 1.123456.
#13 A node address that is not https is refused when saved, with a message; before, it was saved and then replaced by
    the built-in default without a word (EthRpc only takes https).
Runs last in adapt-pandamonium-direct.py, after every other script that writes these lines.
"""
from pathlib import Path

CONFIRM_OLD = 'onUi(() -> showConfirm(sym, to, normalised, isEth, txTo, data, value, gasLimitF, baseGp, context));'
CONFIRM_NEW = ('// 2.2.209: the amount that is signed - typed, floored to the token\'s decimals - not the typed text.\n'
               '                final String signedAmount = new BigDecimal(raw, decimals).stripTrailingZeros().toPlainString();\n'
               '                onUi(() -> showConfirm(sym, to, signedAmount, isEth, txTo, data, value, gasLimitF, baseGp, context));')
SAVE_OLD = 'String u = in.getText().toString().trim(); if (!u.isEmpty()) { prefs.edit().putString("rpc", u).apply();'
SAVE_NEW = ('String u = in.getText().toString().trim(); '
            'if (!u.isEmpty() && !u.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) { toast(Language.msg(l10n_eth_wallet_rpc_https)); return; } '
            'if (!u.isEmpty()) { prefs.edit().putString("rpc", u).apply();')


def adapt(root):
    p = root/'ethwallet/src/main/java/com/eurobuddha/ethwallet/MainActivity.java'
    s = p.read_text()
    for old, new in ((CONFIRM_OLD, CONFIRM_NEW), (SAVE_OLD, SAVE_NEW)):
        assert s.count(old) == 1, ('ETH truth source drift', old, s.count(old))
        s = s.replace(old, new)
    p.write_text(s)
