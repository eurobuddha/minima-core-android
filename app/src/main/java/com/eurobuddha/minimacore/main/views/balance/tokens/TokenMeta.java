package com.eurobuddha.minimacore.main.views.balance.tokens;

import org.minima.utils.json.JSONObject;
import org.minima.utils.json.parser.JSONParser;

import java.net.URLDecoder;

/**
 * Parsed token metadata (ported from the utxoWallet/Minima wallet, adapted to Minima's JSON).
 *
 * A Minima token "name" can be a plain string or a JSON object {name, url, description, ticker, ...},
 * and icon/description/webvalidate may live at either level — so we dig defensively. The balance
 * command hands the token field back as a stringified JSON for custom tokens, so we parse when needed.
 */
public class TokenMeta {

    public String name = "Token";
    /** True only for a nonempty supplied name (or the native Minima brand). */
    public boolean nameProvided = false;
    public String ticker = "";
    public String iconUrl = "";
    public String description = "";
    public String owner = "";
    public String webvalidate = "";
    public String externalUrl = "";

    public static boolean isMinima(String tokenid) {
        return tokenid == null || "0x00".equals(tokenid);
    }

    /** The Minima dollar token (one id, whatever a bridge or the node calls it). */
    public static final String MXUSD_TOKENID = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";

    /** Parse from a balance entry's tokenid + raw "token" value (String, JSONObject, or stringified JSON).
     *  2.2.142: every wallet name - balances, the coins dialog, Send's token list and amount line - comes from here, and the
     *  dollar token's on-chain name and ticker are "USDT"; it is named MxUSD by its id, as Dexicon 0.3.84 does. */
    public static TokenMeta parse(Object token, String tokenid) {
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) { m.name = "MxUSD"; m.ticker = "MxUSD"; m.nameProvided = true; }
        else if (tokenid != null) {
            // 2.2.143 (Dexicon's Pool.notTheDollar): ANY OTHER token whose name reads as the dollar token (USD, USDT, MxUSD,
            // mxUSDT, any case, homoglyphs and invisible characters included - 2.2.144) is shown by its whole token id, and
            // such a ticker is dropped, so a look-alike never shows a bare "MxUSD" or "USDT".
            if (looksLikeDollar(m.name)) m.name = tokenid;
            if (looksLikeDollar(m.ticker)) m.ticker = "";
        }
        return m;
    }

    // 2.2.144: the look-alike check, VERBATIM from the final review's LooksLikeDollar (62 vectors; Dexicon 0.3.87 uses the
    // same): NFKC, then NFD with marks / format / separators / blank-rendering letters stripped, then the look-alike fold.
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
    public static boolean looksLikeDollar(String name) {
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

    private static TokenMeta parseOnChain(Object token, String tokenid) {
        TokenMeta m = new TokenMeta();
        if (isMinima(tokenid)) {
            m.name = "Minima";
            m.nameProvided = true;
            m.ticker = "MINIMA";
            return m;
        }

        JSONObject t = asObject(token);
        if (t == null) {
            //Plain string name (or nothing useful)
            if (token != null) { m.name = token.toString(); m.nameProvided = !m.name.isEmpty(); }
            return m;
        }

        JSONObject meta = null;
        Object nameNode = t.get("name");
        if (nameNode instanceof JSONObject) {
            meta = (JSONObject) nameNode;
            m.name = optStr(meta, "name", "Token");
            m.nameProvided = meta.get("name") != null && !m.name.isEmpty();
        } else if (nameNode != null) {
            m.name = nameNode.toString();
            m.nameProvided = !m.name.isEmpty();
        }

        // Canonical icon location is token.url; resolve it (artimage / data / http / svg / base64).
        String resolved = IconResolver.resolve(first(
                meta != null ? optStr(meta, "url", "") : "",
                optStr(t, "url", ""),
                meta != null ? optStr(meta, "icon", "") : "",
                optStr(t, "icon", "")));
        m.iconUrl = resolved == null ? "" : resolved;

        m.description = first(
                meta != null ? optStr(meta, "description", "") : "",
                optStr(t, "description", ""));
        m.ticker = first(
                meta != null ? optStr(meta, "ticker", "") : "",
                optStr(t, "ticker", ""));
        m.owner = first(
                meta != null ? optStr(meta, "owner", "") : "",
                optStr(t, "owner", ""));
        m.webvalidate = first(
                meta != null ? optStr(meta, "webvalidate", "") : "",
                optStr(t, "webvalidate", ""));
        m.externalUrl = decode(first(
                meta != null ? optStr(meta, "external_url", "") : "",
                optStr(t, "external_url", "")));
        return m;
    }

    /** Coerce the balance "token" field into a JSONObject when it holds structured metadata.
     *  Minima can hand the token back as its own JSONObject, a String, or another map type — so,
     *  like the original TokenUtils, we fall back to toString()+parse for anything non-native. */
    private static JSONObject asObject(Object token) {
        if (token == null) return null;
        if (token instanceof JSONObject) return (JSONObject) token;   // fast path (already Minima's)
        String s = token.toString().trim();
        if (s.startsWith("{")) {
            try {
                Object p = new JSONParser().parse(s);
                if (p instanceof JSONObject) return (JSONObject) p;
            } catch (Exception ignore) {}
        }
        return null;
    }

    private static String optStr(JSONObject o, String key, String def) {
        if (o == null) return def;
        Object v = o.get(key);
        return (v == null) ? def : v.toString();
    }

    private static String first(String... vals) {
        for (String v : vals) if (v != null && !v.isEmpty()) return v;
        return "";
    }

    /** URL-decode http(s) urls (token urls are often percent-encoded); leave data: URIs intact. */
    private static String decode(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.startsWith("data:")) return url;
        if (url.indexOf('%') < 0) return url;
        try { return URLDecoder.decode(url, "UTF-8"); } catch (Exception e) { return url; }
    }
}
