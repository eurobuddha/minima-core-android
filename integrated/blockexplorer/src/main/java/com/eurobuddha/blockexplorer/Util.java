package com.eurobuddha.blockexplorer;

import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;


import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small formatting + classification helpers for chain data. */
public final class Util {

    private Util() {}

    /** 0xABCD1234…CDEF — keeps enough of each end to be recognisable. */
    /** 2.2.223: set by the PandaMinima host - ids are shown in full, never shortened. */
    public static volatile boolean sFullIds;

    public static String shorten(String id) {
        if (id == null) return "";
        String s = id.trim();
        if (sFullIds) return s;
        if (s.length() <= 20) return s;
        return s.substring(0, 10) + "…" + s.substring(s.length() - 8);
    }

    public static boolean isMinima(String tokenid) {
        return tokenid == null || tokenid.isEmpty() || "0x00".equals(tokenid);
    }

    /** Strip trailing zeros from a decimal amount string ("10.500000" -> "10.5"). */
    public static String tidyAmount(String a) {
        if (a == null || a.isEmpty()) return "0";
        if (!a.contains(".")) return a;
        a = a.replaceAll("0+$", "");
        if (a.endsWith(".")) a = a.substring(0, a.length() - 1);
        return a.isEmpty() ? "0" : a;
    }

    /** Human token label from a coin's `token` object — string name, JSON name, or short tokenid. */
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

    public static String tokenLabel(JSONObject coin) {
        String tid = coin.optString("tokenid", "0x00");
        if ("0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90".equalsIgnoreCase(tid)) return "MxUSD";   // Pandamonium 2.2.144: the Minima dollar token by id, never its on-chain "USDT"
        String n = tokenLabelOnChain(coin);
        return (Util.pmLooksLikeDollar(n) && tid != null ? tid : n);
    }

    private static String tokenLabelOnChain(JSONObject coin) {
        String tid = coin.optString("tokenid", "0x00");
        if (isMinima(tid)) return "MINIMA";
        JSONObject tok = coin.optJSONObject("token");
        if (tok != null) {
            // token.name is either a plain string or a JSON object with a "name" field
            JSONObject nameObj = tok.optJSONObject("name");
            if (nameObj != null) {
                String n = nameObj.optString("name", "");
                if (!n.isEmpty()) return n;
            }
            String n = tok.optString("name", "");
            if (!n.isEmpty() && !n.startsWith("{")) return n;
        }
        return shorten(tid);
    }

    /** Coin display amount: tokens carry the human value in `tokenamount`; Minima in `amount`. */
    public static String coinAmount(JSONObject coin) {
        String tid = coin.optString("tokenid", "0x00");
        if (!isMinima(tid)) {
            String ta = coin.optString("tokenamount", "");
            if (!ta.isEmpty()) return tidyAmount(ta);
        }
        return tidyAmount(coin.optString("amount", "0"));
    }

    public static CharSequence relative(long ms) {
        if (ms <= 0) return "";
        return System.currentTimeMillis() - ms < 7 * 86400000L
                ? Language.since(ms) : Language.stamp(ms, "yMMMd");
    }

    public static CharSequence dateTime(long ms) {
        return ms <= 0 ? "—" : Language.stamp(ms, "yMMMdHms");
    }

    /** timemilli comes back as a string of milliseconds. */
    public static long timeMilli(JSONObject header) {
        if (header == null) return 0;
        try {
            return Long.parseLong(header.optString("timemilli", "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (!Character.isDigit(s.charAt(i))) return false;
        return true;
    }

    /** 0x followed only by hex chars. */
    public static boolean isHex(String s) {
        if (s == null || s.length() < 3 || !s.startsWith("0x")) return false;
        for (int i = 2; i < s.length(); i++) {
            char c = Character.toUpperCase(s.charAt(i));
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'))) return false;
        }
        return true;
    }

    /** Group thousands: 1234567 -> "1,234,567". */
    public static String groupNum(long n) {
        return String.format(Locale.ENGLISH, "%,d", n);
    }
}
