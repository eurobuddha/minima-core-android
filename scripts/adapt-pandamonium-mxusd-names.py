"""Pandamonium 2.2.142/2.2.143: the Minima dollar token is named MxUSD BY ITS ID on every host-app screen, and no other
token can pass for it.

Its on-chain name and ticker are "USDT", and every bundled app took the name the node hands back, so the wallet, History,
UTXO Wallet, Vestr, NFT Wallet and Explorer showed "USDT" (Dexicon 0.3.84 fixed the same in its own TokenMeta.parse).
Each app's own name source is wrapped here - TokenMeta.parse, Util.tokenName / tokenNameProvided, and the few readers that
bypass them - so every view built from them shows MxUSD for token id MXUSD. 2.2.143 (mirrors Dexicon's
Pool.notTheDollar): ANY OTHER token whose name reads as the dollar token (USD, USDT, MxUSD, mxUSDT, any case) is shown by
its whole token id, and such a ticker is dropped (views fall back to the name), so a look-alike never shows a bare
"MxUSD" or "USDT". Display only: nothing here reaches a command, a signature or a stored id. Applied by
adapt-pandamonium-direct.py; idempotent (a tree that already carries NOTE is left alone).
"""

MXUSD = '0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90'
NOTE = '   // Pandamonium 2.2.142: the Minima dollar token by id, never its on-chain "USDT"'
DOLLAR = '(?i)(mx)?usdt?'   # USD, USDT, MxUSD, mxUSDT - Dexicon's Pool.notTheDollar


def change(path, old, new):
    s = path.read_text()
    assert s.count(old) == 1, (str(path), old[:70], s.count(old))
    path.write_text(s.replace(old, new))


def not_the_dollar(name, tid):
    """Java: a name that reads as the dollar token, on a token that is NOT it, becomes that token's whole id."""
    return f'({name} != null && {name}.trim().matches("{DOLLAR}") && {tid} != null ? {tid} : {name})'


def wrap_parse(path, provided):
    old = '    public static TokenMeta parse(Object token, String tokenid) {\n'
    extra = ' m.nameProvided = true;' if provided else ''
    change(path, old, f'''    static final String MXUSD_TOKENID = "{MXUSD}";

    public static TokenMeta parse(Object token, String tokenid) {{
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) {{ m.name = "MxUSD"; m.ticker = "MxUSD";{extra} }}{NOTE}
        else {{   // another token that calls itself the dollar token: its whole id, never a look-alike name or ticker
            m.name = {not_the_dollar('m.name', 'tokenid')};
            if (m.ticker != null && m.ticker.trim().matches("{DOLLAR}")) m.ticker = "";
        }}
        return m;
    }}

    private static TokenMeta parseOnChain(Object token, String tokenid) {{
''')


def wrap_util(path, provided):
    change(path, '    public static String tokenName(Object token, String tokenid) {\n', f'''    public static String tokenName(Object token, String tokenid) {{
        if ("{MXUSD}".equalsIgnoreCase(tokenid)) return "MxUSD";{NOTE}
        String n = tokenNameOnChain(token, tokenid);
        return {not_the_dollar('n', 'tokenid')};
    }}

    private static String tokenNameOnChain(Object token, String tokenid) {{
''')
    if provided:
        change(path, '    public static boolean tokenNameProvided(Object token, String tokenid) {\n', f'''    public static boolean tokenNameProvided(Object token, String tokenid) {{
        return "{MXUSD}".equalsIgnoreCase(tokenid) || tokenNameProvidedOnChain(token, tokenid);{NOTE}
    }}

    private static boolean tokenNameProvidedOnChain(Object token, String tokenid) {{
''')


def adapt(root):
    base = lambda app, pkg, f: root / app / 'src/main/java/com/eurobuddha' / pkg / f
    if NOTE in base('history', 'history', 'TokenMeta.java').read_text():
        return   # already adapted
    for app, pkg, provided in [('history', 'history', False), ('wallet', 'wallet', False), ('utxo', 'utxo', True),
                               ('vestr', 'vestr', False), ('NFTwallet', 'nftwallet', True)]:
        wrap_parse(base(app, pkg, 'TokenMeta.java'), provided)
    for app, pkg, provided in [('wallet', 'wallet', False), ('utxo', 'utxo', True), ('vestr', 'vestr', False),
                               ('NFTwallet', 'nftwallet', True)]:
        wrap_util(base(app, pkg, 'Util.java'), provided)
    # minimaWallet's History rows name tokens from the txpow's own coins, not through TokenMeta.
    p = base('wallet', 'wallet', 'HistoryTx.java')
    change(p, '        if (Util.isMinima(zTokenId)) return "Minima";\n',
           f'        if (Util.isMinima(zTokenId)) return "Minima";\n        if ("{MXUSD}".equalsIgnoreCase(zTokenId)) return "MxUSD";{NOTE}\n')
    change(p, '        return (name == null || name.isEmpty()) ? zTokenId : name;\n',
           f'        return (name == null || name.isEmpty()) ? zTokenId : {not_the_dollar("name", "zTokenId")};\n')
    # Vestr's translated token label (adapt-pandamonium-vestr-languages) repeats Util.tokenName's checks.
    change(base('vestr', 'vestr', 'VestrText.java'), '    static CharSequence token(Object token, String id) {\n', f'''    static CharSequence token(Object token, String id) {{
        if ("{MXUSD}".equalsIgnoreCase(id)) return "MxUSD";{NOTE}
        CharSequence t = tokenOnChain(token, id);
        return t instanceof String && ((String) t).trim().matches("{DOLLAR}") && id != null ? id : t;
    }}
    private static CharSequence tokenOnChain(Object token, String id) {{
''')
    # UTXO Wallet and NFT Wallet keep the name in their history tables: rows written before this are named the same way.
    for app, pkg in [('utxo', 'utxo'), ('NFTwallet', 'nftwallet')]:
        p = base(app, pkg, 'HistoryDb.java')
        change(p, '                r.tokenName  = c.getString(7);\n',
               f'                r.tokenName  = "{MXUSD}".equalsIgnoreCase(r.tokenid) ? "MxUSD" : {not_the_dollar("c.getString(7)", "r.tokenid")};{NOTE}\n')
        change(p, '                n.tokenid = c.getString(5); n.tokenName = c.getString(6);',
               f'                n.tokenid = c.getString(5); n.tokenName = "{MXUSD}".equalsIgnoreCase(n.tokenid) ? "MxUSD" : {not_the_dollar("c.getString(6)", "n.tokenid")};')
    # History's own TokenMetadataTest decodes serialized names using an arbitrary token 0x1234 that it happened to call
    # "USDT"; under the look-alike rule that token now (rightly) shows its id, so the fixture gets a neutral name - the test
    # is about decoding, and the dollar-token rules have their own tests in the host.
    t = root / 'history/src/test/java/com/eurobuddha/history/TokenMetadataTest.java'
    if t.exists():
        s = t.read_text()
        assert s.count('"USDT"') == 6, s.count('"USDT"')
        t.write_text(s.replace('"USDT"', '"TESTCOIN"'))
    # Explorer coin rows.
    change(base('blockexplorer', 'blockexplorer', 'Util.java'), '    public static String tokenLabel(JSONObject coin) {\n', f'''    public static String tokenLabel(JSONObject coin) {{
        String tid = coin.optString("tokenid", "0x00");
        if ("{MXUSD}".equalsIgnoreCase(tid)) return "MxUSD";{NOTE}
        String n = tokenLabelOnChain(coin);
        return {not_the_dollar('n', 'tid')};
    }}

    private static String tokenLabelOnChain(JSONObject coin) {{
''')


if __name__ == '__main__':
    import sys
    from pathlib import Path
    adapt(Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / 'integrated')
    print('MxUSD named by id in the host apps.')
