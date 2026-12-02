package com.eurobuddha.history;

import org.json.JSONObject;

import java.net.URLDecoder;

/**
 * Parsed token metadata. Minima token "name" can be a plain string or a JSON object
 * {name, url, description, ticker, ...}, and icon/description may live at either level —
 * so we dig defensively.
 */
public class TokenMeta {

    public String name = "Token";
    public String ticker = "";
    public String iconUrl = "";
    public String description = "";
    public String decimals = "";

    // Pandamonium 2.2.144 (adapt-pandamonium-mxusd-names.py): the look-alike dollar check, verbatim from the final review.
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

    static final String MXUSD_TOKENID = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";

    public static TokenMeta parse(Object token, String tokenid) {
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) { m.name = "MxUSD"; m.ticker = "MxUSD"; }   // Pandamonium 2.2.144: the Minima dollar token by id, never its on-chain "USDT"
        else {   // another token that calls itself the dollar token: its whole id, never a look-alike name or ticker
            m.name = (TokenMeta.pmLooksLikeDollar(m.name) && tokenid != null ? tokenid : m.name);
            if (TokenMeta.pmLooksLikeDollar(m.ticker)) m.ticker = "";
        }
        return m;
    }

    private static TokenMeta parseOnChain(Object token, String tokenid) {
        TokenMeta m = new TokenMeta();
        if (Util.isMinima(tokenid)) {
            m.name = "Minima";
            m.ticker = "MINIMA";
            return m;
        }
        JSONObject structured = asObject(token);
        if (structured != null) token = structured;
        if (token instanceof String) {
            m.name = (String) token;
            return m;
        }
        if (token instanceof JSONObject) {
            JSONObject t = (JSONObject) token;
            m.decimals = t.optString("decimals", "");

            JSONObject meta = null;
            Object nameNode = t.opt("name");
            JSONObject structuredName = asObject(nameNode);
            if (structuredName != null) nameNode = structuredName;
            if (nameNode instanceof JSONObject) {
                meta = (JSONObject) nameNode;
                m.name = meta.optString("name", "Token");
            } else if (nameNode instanceof String) {
                m.name = (String) nameNode;
            }

            m.iconUrl = decode(first(
                    meta != null ? meta.optString("url", "") : "",
                    t.optString("url", ""),
                    meta != null ? meta.optString("icon", "") : "",
                    t.optString("icon", "")));
            m.description = first(
                    meta != null ? meta.optString("description", "") : "",
                    t.optString("description", ""));
            m.ticker = first(
                    meta != null ? meta.optString("ticker", "") : "",
                    t.optString("ticker", ""));
        }
        return m;
    }

    // Reuses the core wallet's asObject normalization for balance and raw coin metadata.
    static JSONObject asObject(Object value) {
        if (value instanceof JSONObject) return (JSONObject) value;
        if (value instanceof String && ((String) value).trim().startsWith("{")) {
            try { return new JSONObject((String) value); } catch (Exception malformed) { }
        }
        return null;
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
