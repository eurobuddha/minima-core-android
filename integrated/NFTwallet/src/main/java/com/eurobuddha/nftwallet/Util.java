package com.eurobuddha.nftwallet;
import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;

import org.json.JSONObject;

import java.math.BigDecimal;

public final class Util {

    public static final String MINIMA_TOKENID = "0x00";

    private Util() {}

    /** A Minima address: 0x + exactly 64 hex (32-byte script hash), or Mx + 40–118 alnum.
     *  Matches the dapp's validateAddress; a pre-filter before the node's checkaddress. */
    public static boolean isValidAddress(String a) {
        return a != null && a.matches("^(0x[0-9a-fA-F]{64}|Mx[A-Za-z0-9]{40,118})$");
    }

    /**
     * A 32-byte hex id (tokenid / coinid / txpowid / publickey / script address), or the Minima
     * sentinel "0x00".
     *
     * SECURITY: ids reaching us are chain-supplied. The node serialises a JSON-shaped token name
     * into its replies raw, so a token whose on-chain name starts with '{' can inject synthetic
     * fields — including an attacker-chosen "tokenid"/"coinid" string — into a balance or coins
     * reply. Node commands are whitespace-parsed and multi-commands split on ';', so an unvetted
     * id interpolated into a command is arbitrary command execution. Gate EVERY id with this
     * before it goes anywhere near a command string.
     */
    public static boolean isValidHexId(String id) {
        return id != null && (MINIMA_TOKENID.equals(id) || id.matches("^0x[0-9a-fA-F]{2,64}$"));
    }

    /**
     * A plain decimal amount as the node emits them. Amounts are interpolated into commands too,
     * so a chain-supplied "1 burn:9999" must never reach one.
     */
    public static boolean isValidAmount(String amt) {
        return amt != null && amt.matches("^[0-9]+(\\.[0-9]+)?$");
    }

    /** True only for a plain http(s) link — the only scheme we hand to ACTION_VIEW. */
    public static boolean isWebUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase();
        return (u.startsWith("http://") || u.startsWith("https://")) && !u.contains(" ");
    }

    /**
     * Open a chain-supplied URL, confirming the destination first. Metadata URLs are attacker
     * controlled: an arbitrary scheme would fire an implicit intent into any installed app's
     * deep-link handler, so anything that isn't http(s) is refused outright.
     */
    public static void openWebUrl(final android.content.Context ctx, final String url) {
        if (!isWebUrl(url)) {
            android.widget.Toast.makeText(ctx,
                    Language.msg(l10n_nft_wallet_unsafe_link),
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Sheet.create(ctx, Language.msg(l10n_nft_wallet_open_question))
                .subtitle(Language.msg(l10n_nft_wallet_metadata_link, url))
                .action(Language.msg(l10n_utxo_cancel), Sheet.Style.SECONDARY, null)
                .action(Language.msg(l10n_terminal_editor_open), Sheet.Style.PRIMARY, () -> {
                    try {
                        ctx.startActivity(new android.content.Intent(
                                android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                    } catch (Exception e) {
                        android.widget.Toast.makeText(ctx, Language.msg(l10n_nft_wallet_no_link_app),
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /** Number of significant decimal places in an amount (0 for integers). */
    public static int decimalPlaces(BigDecimal bd) {
        return Math.max(0, bd.stripTrailingZeros().scale());
    }

    /** Shorten a long hex id/address for display: 0x1234…ABCD */
    /** 2.2.223: set by the PandaMinima host - ids are shown in full, never shortened. */
    public static volatile boolean sFullIds;

    public static String shorten(String s) {
        if (s == null) return "";
        if (sFullIds) return s;
        if (s.length() <= 16) return s;
        return s.substring(0, 8) + "…" + s.substring(s.length() - 6);
    }

    public static boolean isMinima(String tokenid) {
        return tokenid == null || MINIMA_TOKENID.equals(tokenid);
    }

    /**
     * Minima "token name" can be a plain string, or a JSON object {name:..,url:..},
     * or (for raw coin entries) nested. Pull a human-readable name out of whatever we get.
     */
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

    public static String tokenName(Object token, String tokenid) {
        if ("0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90".equalsIgnoreCase(tokenid)) return "MxUSD";   // Pandamonium 2.2.144: the Minima dollar token by id, never its on-chain "USDT"
        String n = tokenNameOnChain(token, tokenid);
        return (Util.pmLooksLikeDollar(n) && tokenid != null ? tokenid : n);
    }

    private static String tokenNameOnChain(Object token, String tokenid) {
        JSONObject object = TokenMeta.tokenObject(token);
        if (object != null) token = object;
        if (isMinima(tokenid)) return "Minima";
        if (token instanceof String) return (String) token;
        if (token instanceof JSONObject) {
            JSONObject t = (JSONObject) token;
            Object name = t.opt("name");
            JSONObject nameObject = TokenMeta.asObject(name);
            if (nameObject != null) name = nameObject;
            if (name instanceof JSONObject) {
                return ((JSONObject) name).optString("name", "Token");
            }
            if (name instanceof String && !((String) name).isEmpty()) {
                return (String) name;
            }
        }
        return "Token";
    }

    /** Pull a txpowid out of a posted-transaction response, falling back to the given id. */
    public static String extractTxpowid(JSONObject json, String fallback) {
        JSONObject resp = json.optJSONObject("response");
        if (resp != null) {
            String t = resp.optString("txpowid", "");
            if (t.isEmpty()) {
                JSONObject txp = resp.optJSONObject("txpow");
                if (txp != null) t = txp.optString("txpowid", "");
            }
            if (!t.isEmpty()) return t;
        }
        return fallback;
    }

    /** Same provenance rule as core TokenMeta: literal Token is distinct from absent metadata. */
    public static boolean tokenNameProvided(Object token, String tokenid) {
        return "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90".equalsIgnoreCase(tokenid) || tokenNameProvidedOnChain(token, tokenid);   // Pandamonium 2.2.144: the Minima dollar token by id, never its on-chain "USDT"
    }

    private static boolean tokenNameProvidedOnChain(Object token, String tokenid) {
        JSONObject object = TokenMeta.tokenObject(token);
        if (object != null) token = object;
        if (isMinima(tokenid)) return true;
        if (token instanceof String) return !((String)token).isEmpty();
        if (token instanceof JSONObject) {
            Object name = ((JSONObject)token).opt("name");
            JSONObject nameObject = TokenMeta.asObject(name);
            if (nameObject != null) name = nameObject;
            if (name instanceof JSONObject) {
                JSONObject meta = (JSONObject)name;
                return meta.has("name") && !meta.isNull("name") && !meta.optString("name", "").isEmpty();
            }
            return name instanceof String && !((String)name).isEmpty();
        }
        return false;
    }

    /** Trim trailing zeros from a decimal amount string for tidy display. */
    public static String tidyAmount(String amt) {
        if (amt == null || amt.isEmpty()) return "0";
        if (!amt.contains(".")) return amt;
        String s = amt.replaceAll("0+$", "");
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s.isEmpty() ? "0" : s;
    }
}
