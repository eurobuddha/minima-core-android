"""Pandamonium 2.2.142: the Minima dollar token is named MxUSD BY ITS ID on every host-app screen.

Its on-chain name and ticker are "USDT", and every bundled app took the name the node hands back, so the wallet, History,
UTXO Wallet, Vestr, NFT Wallet and Explorer showed "USDT" (Dexicon 0.3.84 fixed the same in its own TokenMeta.parse).
Each app's own name source is wrapped here - TokenMeta.parse, Util.tokenName / tokenNameProvided, and the few readers that
bypass them - so every view built from them shows MxUSD for token id MXUSD and keeps the node's name for any other token.
Display only: nothing here reaches a command, a signature or a stored id. Applied by adapt-pandamonium-direct.py.
"""

MXUSD = '0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90'
NOTE = '   // Pandamonium 2.2.142: the Minima dollar token by id, never its on-chain "USDT"'


def change(path, old, new):
    s = path.read_text()
    assert s.count(old) == 1, (str(path), old[:70], s.count(old))
    path.write_text(s.replace(old, new))


def wrap_parse(path, provided):
    old = '    public static TokenMeta parse(Object token, String tokenid) {\n'
    extra = ' m.nameProvided = true;' if provided else ''
    change(path, old, f'''    static final String MXUSD_TOKENID = "{MXUSD}";

    public static TokenMeta parse(Object token, String tokenid) {{
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) {{ m.name = "MxUSD"; m.ticker = "MxUSD";{extra} }}{NOTE}
        return m;
    }}

    private static TokenMeta parseOnChain(Object token, String tokenid) {{
''')


def wrap_util(path, provided):
    change(path, '    public static String tokenName(Object token, String tokenid) {\n', f'''    public static String tokenName(Object token, String tokenid) {{
        return "{MXUSD}".equalsIgnoreCase(tokenid) ? "MxUSD" : tokenNameOnChain(token, tokenid);{NOTE}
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
    for app, pkg, provided in [('history', 'history', False), ('wallet', 'wallet', False), ('utxo', 'utxo', True),
                               ('vestr', 'vestr', False), ('NFTwallet', 'nftwallet', True)]:
        wrap_parse(base(app, pkg, 'TokenMeta.java'), provided)
    for app, pkg, provided in [('wallet', 'wallet', False), ('utxo', 'utxo', True), ('vestr', 'vestr', False),
                               ('NFTwallet', 'nftwallet', True)]:
        wrap_util(base(app, pkg, 'Util.java'), provided)
    # minimaWallet's History rows name tokens from the txpow's own coins, not through TokenMeta.
    change(base('wallet', 'wallet', 'HistoryTx.java'), '        if (Util.isMinima(zTokenId)) return "Minima";\n',
           f'        if (Util.isMinima(zTokenId)) return "Minima";\n        if ("{MXUSD}".equalsIgnoreCase(zTokenId)) return "MxUSD";{NOTE}\n')
    # Vestr's translated token label (adapt-pandamonium-vestr-languages) repeats Util.tokenName's checks.
    change(base('vestr', 'vestr', 'VestrText.java'), '        if(Util.isMinima(id))return "Minima";\n',
           f'        if(Util.isMinima(id))return "Minima";\n        if("{MXUSD}".equalsIgnoreCase(id))return "MxUSD";{NOTE}\n')
    # UTXO Wallet and NFT Wallet keep the name in their history tables: rows written before this read back as MxUSD too.
    for app, pkg in [('utxo', 'utxo'), ('NFTwallet', 'nftwallet')]:
        p = base(app, pkg, 'HistoryDb.java')
        change(p, '                r.tokenName  = c.getString(7);\n',
               f'                r.tokenName  = "{MXUSD}".equalsIgnoreCase(r.tokenid) ? "MxUSD" : c.getString(7);{NOTE}\n')
        change(p, '                n.tokenid = c.getString(5); n.tokenName = c.getString(6);',
               f'                n.tokenid = c.getString(5); n.tokenName = "{MXUSD}".equalsIgnoreCase(n.tokenid) ? "MxUSD" : c.getString(6);')
    # Explorer coin rows.
    change(base('blockexplorer', 'blockexplorer', 'Util.java'), '        if (isMinima(tid)) return "MINIMA";\n',
           f'        if (isMinima(tid)) return "MINIMA";\n        if ("{MXUSD}".equalsIgnoreCase(tid)) return "MxUSD";{NOTE}\n')


if __name__ == '__main__':
    import sys
    from pathlib import Path
    adapt(Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / 'integrated')
    print('MxUSD named by id in the host apps.')
