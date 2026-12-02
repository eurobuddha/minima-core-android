"""Pandamonium 2.2.142-2.2.144: the Minima dollar token is named MxUSD BY ITS ID on every host-app screen, and no other
token can pass for it.

Its on-chain name and ticker are "USDT", and every bundled app took the name the node hands back, so the wallet, History,
UTXO Wallet, Vestr, NFT Wallet and Explorer showed "USDT" (Dexicon 0.3.84 fixed the same in its own TokenMeta.parse).
Each app's own name source is wrapped here - TokenMeta.parse, Util.tokenName / tokenNameProvided, and the few readers that
bypass them - so every view built from them shows MxUSD for token id MXUSD. 2.2.143 (mirrors Dexicon's
Pool.notTheDollar): ANY OTHER token whose name reads as the dollar token is shown by its whole token id, and such a ticker
is dropped (views fall back to the name). 2.2.144: "reads as" is the final review's LooksLikeDollar, verbatim: NFKC, then NFD with
every mark, format character, separator and blank-rendering letter removed, then 59 look-alike letters (Cyrillic, Greek,
Lisu, Cherokee, Armenian, Komi, small capitals, Canadian syllabics) folded to Latin - so "МxUSD", "USDТ", a zero-width
"USDT", "U S D T", "ⓊⓈⒹⓉ" or "ꓴꓢꓓꓔ" cannot pass either.
Display only: nothing here reaches a command, a signature or a stored id. Applied by adapt-pandamonium-direct.py on a fresh
snapshot; a tree that already carries NOTE is left alone, and one adapted by an OLDER version of this script is refused
(re-import the snapshots first).
"""

MXUSD = '0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90'
NOTE = '   // Pandamonium 2.2.144: the Minima dollar token by id, never its on-chain "USDT"'
OLD_NOTES = ['   // Pandamonium 2.2.142: the Minima dollar token by id, never its on-chain "USDT"']
HELPER = 'pmLooksLikeDollar'
# 2.2.144: the look-alike check VERBATIM from the final review's LooksLikeDollar (62 vectors; Dexicon 0.3.87 and the host
# TokenMeta carry the same) - only the method is renamed (pm prefix: injected into vendored classes). ASCII with \uXXXX.
HELPER_JAVA = r'''    // Pandamonium 2.2.144 (adapt-pandamonium-mxusd-names.py): the look-alike dollar check, verbatim from the final review.
    // Look-alike letters folded to the Latin letter they imitate (index i of FOLD_FROM -> index i of FOLD_TO).
    private static final String FOLD_FROM =
            // Cyrillic: A B C E K M H O P T X S | a e o p c y x s | t m (small-capital shapes)
            "\u0410\u0412\u0421\u0415\u041A\u041C\u041D\u041E\u0420\u0422\u0425\u0405"
          + "\u0430\u0435\u043E\u0440\u0441\u0443\u0445\u0455\u0442\u043C"
            // Greek: A B E K M O P T X | u o x
          + "\u0391\u0392\u0395\u039A\u039C\u039F\u03A1\u03A4\u03A7\u03C5\u03BF\u03C7"
            // Lisu: U S D T M X
          + "\uA4F4\uA4E2\uA4D3\uA4D4\uA4DF\uA4EB"
            // Cherokee: D S T M
          + "\u13A0\u13DA\u13A2\u13B7"
            // Armenian: U (capital SEH) u (small SEH) S (capital TIWN)
          + "\u054D\u057D\u054F"
            // Komi DE: D d
          + "\u0500\u0501"
            // Latin small capitals: u s d t m
          + "\u1D1C\uA731\u1D05\u1D1B\u1D0D"
            // Canadian syllabics: U (TE) D (CARRIER PE) X (CHI SIGN)
          + "\u144C\u15EA\u166D";
    private static final String FOLD_TO =
            "ABCEKMHOPTXS" + "aeopcyxstm"
          + "ABEKMOPTX" + "uox"
          + "USDTMX"
          + "DSTM"
          + "UuS"
          + "Dd"
          + "usdtm"
          + "UDX";
    // Stripped before matching: every combining mark (after NFD, incl. CGJ U+034F and variation selectors), every
    // format char (ZWSP, ZWJ, word joiner, soft hyphen, BOM, Mongolian vowel separator, tags), every separator /
    // whitespace, and the blank-rendering letters: Braille blank U+2800 and the Hangul fillers.
    private static final String STRIP = "[\\p{M}\\p{Cf}\\p{Z}\\s\\u2800\\u115F\\u1160\\u3164\\uFFA0]";

    /** Does a token NAME read as the dollar token (USD / USDT / MxUSD / mxUSDT, any case)? For naming OTHER tokens only. */
    static boolean pmLooksLikeDollar(String name) {
        if (name == null) return false;
        String n = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC);   // fullwidth, math, circled -> ASCII
        n = java.text.Normalizer.normalize(n, java.text.Normalizer.Form.NFD).replaceAll(STRIP, "");
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            int k = FOLD_FROM.indexOf(c);
            b.append(k >= 0 ? FOLD_TO.charAt(k) : c);
        }
        return b.toString().matches("(?i)(mx)?usdt?");
    }

'''


def change(path, old, new):
    s = path.read_text()
    assert s.count(old) == 1, (str(path), old[:70], s.count(old))
    path.write_text(s.replace(old, new))


def not_the_dollar(name, tid, owner):
    """Java: a name that reads as the dollar token, on a token that is NOT it, becomes that token's whole id."""
    return f'({owner}.{HELPER}({name}) && {tid} != null ? {tid} : {name})'


def wrap_parse(path, provided, owner):
    old = '    public static TokenMeta parse(Object token, String tokenid) {\n'
    extra = ' m.nameProvided = true;' if provided else ''
    helper = HELPER_JAVA if owner == 'TokenMeta' else ''
    change(path, old, f'''{helper}    static final String MXUSD_TOKENID = "{MXUSD}";

    public static TokenMeta parse(Object token, String tokenid) {{
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) {{ m.name = "MxUSD"; m.ticker = "MxUSD";{extra} }}{NOTE}
        else {{   // another token that calls itself the dollar token: its whole id, never a look-alike name or ticker
            m.name = {not_the_dollar('m.name', 'tokenid', owner)};
            if ({owner}.{HELPER}(m.ticker)) m.ticker = "";
        }}
        return m;
    }}

    private static TokenMeta parseOnChain(Object token, String tokenid) {{
''')


def wrap_util(path, provided):
    change(path, '    public static String tokenName(Object token, String tokenid) {\n', f'''{HELPER_JAVA}    public static String tokenName(Object token, String tokenid) {{
        if ("{MXUSD}".equalsIgnoreCase(tokenid)) return "MxUSD";{NOTE}
        String n = tokenNameOnChain(token, tokenid);
        return {not_the_dollar('n', 'tokenid', 'Util')};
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
    marker = base('history', 'history', 'TokenMeta.java').read_text()
    if NOTE in marker:
        return   # already adapted by this version
    if any(old in marker for old in OLD_NOTES):
        raise SystemExit('integrated/ carries an older MxUSD adaptation: re-import the snapshots, then adapt')
    wrap_parse(base('history', 'history', 'TokenMeta.java'), False, 'TokenMeta')   # History's Util is not patched
    for app, pkg, provided in [('wallet', 'wallet', False), ('utxo', 'utxo', True), ('vestr', 'vestr', False),
                               ('NFTwallet', 'nftwallet', True)]:
        wrap_util(base(app, pkg, 'Util.java'), provided)                 # carries the helper for its package
        wrap_parse(base(app, pkg, 'TokenMeta.java'), provided, 'Util')
    # minimaWallet's History rows name tokens from the txpow's own coins, not through TokenMeta.
    p = base('wallet', 'wallet', 'HistoryTx.java')
    change(p, '        if (Util.isMinima(zTokenId)) return "Minima";\n',
           f'        if (Util.isMinima(zTokenId)) return "Minima";\n        if ("{MXUSD}".equalsIgnoreCase(zTokenId)) return "MxUSD";{NOTE}\n')
    change(p, '        return (name == null || name.isEmpty()) ? zTokenId : name;\n',
           f'        return (name == null || name.isEmpty()) ? zTokenId : {not_the_dollar("name", "zTokenId", "Util")};\n')
    # Vestr's translated token label (adapt-pandamonium-vestr-languages) repeats Util.tokenName's checks.
    change(base('vestr', 'vestr', 'VestrText.java'), '    static CharSequence token(Object token, String id) {\n', f'''    static CharSequence token(Object token, String id) {{
        if ("{MXUSD}".equalsIgnoreCase(id)) return "MxUSD";{NOTE}
        CharSequence t = tokenOnChain(token, id);
        return t instanceof String && Util.{HELPER}((String) t) && id != null ? id : t;
    }}
    private static CharSequence tokenOnChain(Object token, String id) {{
''')
    # UTXO Wallet and NFT Wallet keep the name in their history tables: rows written before this are named the same way.
    for app, pkg in [('utxo', 'utxo'), ('NFTwallet', 'nftwallet')]:
        p = base(app, pkg, 'HistoryDb.java')
        change(p, '                r.tokenName  = c.getString(7);\n',
               f'                r.tokenName  = "{MXUSD}".equalsIgnoreCase(r.tokenid) ? "MxUSD" : {not_the_dollar("c.getString(7)", "r.tokenid", "Util")};{NOTE}\n')
        change(p, '                n.tokenid = c.getString(5); n.tokenName = c.getString(6);',
               f'                n.tokenid = c.getString(5); n.tokenName = "{MXUSD}".equalsIgnoreCase(n.tokenid) ? "MxUSD" : {not_the_dollar("c.getString(6)", "n.tokenid", "Util")};')
    # History's own TokenMetadataTest decodes serialized names using an arbitrary token 0x1234 that it happened to call
    # "USDT"; under the look-alike rule that token now (rightly) shows its id, so the fixture gets a neutral name - the test
    # is about decoding, and the dollar-token rules have their own tests in the host.
    t = root / 'history/src/test/java/com/eurobuddha/history/TokenMetadataTest.java'
    if t.exists():
        s = t.read_text()
        assert s.count('"USDT"') == 6, s.count('"USDT"')
        t.write_text(s.replace('"USDT"', '"TESTCOIN"'))
    # Explorer coin rows.
    change(base('blockexplorer', 'blockexplorer', 'Util.java'), '    public static String tokenLabel(JSONObject coin) {\n', f'''{HELPER_JAVA}    public static String tokenLabel(JSONObject coin) {{
        String tid = coin.optString("tokenid", "0x00");
        if ("{MXUSD}".equalsIgnoreCase(tid)) return "MxUSD";{NOTE}
        String n = tokenLabelOnChain(coin);
        return {not_the_dollar('n', 'tid', 'Util')};
    }}

    private static String tokenLabelOnChain(JSONObject coin) {{
''')


if __name__ == '__main__':
    import sys
    from pathlib import Path
    adapt(Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / 'integrated')
    print('MxUSD named by id in the host apps.')
