package com.eurobuddha.nftwallet;

import org.json.JSONObject;

import java.net.URLDecoder;

/**
 * Parsed token metadata. Minima token "name" can be a plain string or a JSON object
 * {name, url, description, ticker, ...}, and icon/description may live at either level —
 * so we dig defensively.
 */
public class TokenMeta {

    public String name = "Token";
    public boolean nameProvided;
    public String ticker = "";
    public String iconUrl = "";
    public String description = "";
    public String decimals = "";
    public String owner = "";
    public String webvalidate = "";
    public String externalUrl = "";
    /** The token's "url" field verbatim when it is a plain http(s) link (openable), else "". */
    public String rawUrl = "";

    static final String MXUSD_TOKENID = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";

    public static TokenMeta parse(Object token, String tokenid) {
        TokenMeta m = parseOnChain(token, tokenid);
        if (MXUSD_TOKENID.equalsIgnoreCase(tokenid)) { m.name = "MxUSD"; m.ticker = "MxUSD"; m.nameProvided = true; }   // Pandamonium 2.2.142: the Minima dollar token by id, never its on-chain "USDT"
        else {   // another token that calls itself the dollar token: its whole id, never a look-alike name or ticker
            m.name = (m.name != null && m.name.trim().matches("(?i)(mx)?usdt?") && tokenid != null ? tokenid : m.name);
            if (m.ticker != null && m.ticker.trim().matches("(?i)(mx)?usdt?")) m.ticker = "";
        }
        return m;
    }

    private static TokenMeta parseOnChain(Object token, String tokenid) {
        JSONObject object = tokenObject(token);
        if (object != null) token = object;
        TokenMeta m = new TokenMeta();
        m.nameProvided = Util.tokenNameProvided(token, tokenid);
        if (Util.isMinima(tokenid)) {
            m.name = "Minima";
            m.ticker = "MINIMA";
            return m;
        }
        if (token instanceof String) {
            m.name = (String) token;
            return m;
        }
        if (token instanceof JSONObject) {
            JSONObject t = (JSONObject) token;
            m.decimals = t.optString("decimals", "");

            JSONObject meta = null;
            Object nameNode = t.opt("name");
            JSONObject nameObject = asObject(nameNode);
            if (nameObject != null) nameNode = nameObject;
            if (nameNode instanceof JSONObject) {
                meta = (JSONObject) nameNode;
                m.name = meta.optString("name", "Token");
            } else if (nameNode instanceof String) {
                m.name = (String) nameNode;
            }

            // Canonical location is c.token.url; resolve it (artimage / data / http / svg / base64) exactly
            // like the utxoWallet dapp. Returns "" when there's nothing image-shaped (→ identicon).
            String resolved = IconResolver.resolve(first(
                    meta != null ? meta.optString("url", "") : "",
                    t.optString("url", ""),
                    meta != null ? meta.optString("icon", "") : "",
                    t.optString("icon", "")));
            m.iconUrl = resolved == null ? "" : resolved;
            m.description = first(
                    meta != null ? meta.optString("description", "") : "",
                    t.optString("description", ""));
            m.ticker = first(
                    meta != null ? meta.optString("ticker", "") : "",
                    t.optString("ticker", ""));
            m.owner = first(
                    meta != null ? meta.optString("owner", "") : "",
                    t.optString("owner", ""));
            m.webvalidate = first(
                    meta != null ? meta.optString("webvalidate", "") : "",
                    t.optString("webvalidate", ""));
            m.externalUrl = decode(first(
                    meta != null ? meta.optString("external_url", "") : "",
                    t.optString("external_url", "")));
            // Keep the url field itself openable when it's a plain link (it may double as the icon).
            String rawUrl = decode(first(
                    meta != null ? meta.optString("url", "") : "",
                    t.optString("url", "")));
            if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) m.rawUrl = rawUrl;
        }
        return m;
    }

    /** Core balance TokenMeta.asObject, adapted from Minima JSON to org.json. */
    static JSONObject asObject(Object value) {
        if (value == null || value == JSONObject.NULL) return null;
        if (value instanceof JSONObject) return (JSONObject) value;
        String text = value.toString().trim();
        if (text.startsWith("{")) {
            try { return new JSONObject(text); }
            catch (org.json.JSONException ignored) { }
        }
        return null;
    }

    /** Balance metadata or the existing tokens-command envelope used by StateNft. */
    static JSONObject tokenObject(Object value) {
        JSONObject root = asObject(value);
        JSONObject nested = root == null ? null : asObject(root.opt("token"));
        return nested == null ? root : nested;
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
