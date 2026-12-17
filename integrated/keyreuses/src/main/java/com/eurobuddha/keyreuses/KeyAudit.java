package com.eurobuddha.keyreuses;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The audit itself: joins the node's local key counters against the archive spend index and the
 * known-reuse database, and decides the verdict.
 *
 * <p>Pure Java by design — no Android, no JSON, no network — so every branch is unit-testable on
 * the JVM. Port of {@code joinAndRender} and {@code renderVerdict}
 * ({@code mds/keyuses/minidapp/index.html:219-327}).
 *
 * <p>The two detection signals are deliberately kept apart because they carry different confidence:
 * <ul>
 *   <li><b>heuristic</b> — {@code sigs > local}: the chain proves more signatures than the node's
 *       counter, i.e. the node is re-issuing leaves it already spent. Derived from spend-blocks,
 *       which under-counts (two txns from one key in one block collapse to one), so it errs toward
 *       false negatives.</li>
 *   <li><b>definitive</b> — the address appears in the witness-confirmed reuse database, where one
 *       leaf public key was seen signing more than one distinct transaction.</li>
 * </ul>
 * Do not collapse them into a single boolean.
 */
public final class KeyAudit {

    /** Safety margin added to the recommended keyuses (index.html:155). */
    public static final int KEYUSES_MARGIN = 256;

    /** How close to maxuses a key may get before we warn about exhaustion. See Result.exhaustion. */
    public static final int EXHAUSTION_SLACK = 1000;

    private KeyAudit() {}

    /* ---------- inputs ---------- */

    /** One row of {@code keys action:list}. */
    public static final class LocalKey {
        public final String publicKey;   // "0x…"
        public final int uses;
        public final int maxUses;        // 262144 for the classic 64/3 tree, 268435456 for 128/4
        public final int size;           // keys per level: 64 classic, 128 block-as-keyuses

        public LocalKey(String publicKey, int uses, int maxUses, int size) {
            this.publicKey = publicKey;
            this.uses = uses;
            this.maxUses = maxUses;
            this.size = size;
        }

        public LocalKey(String publicKey, int uses, int maxUses) {
            this(publicKey, uses, maxUses, 64);
        }
    }

    /** One row from GET /keyaudit — the archive spend index. */
    public static final class Usage {
        public final String publicKey;    // "0x…" as echoed back
        public final String address;      // 0x address the SERVER derived (used to cross-check ours)
        public final long spendBlocks;    // ~= key uses (one signature per spend-block)
        public final long spentCoins;     // upper bound: one signature can spend many coins

        public Usage(String publicKey, String address, long spendBlocks, long spentCoins) {
            this.publicKey = publicKey;
            this.address = address;
            this.spendBlocks = spendBlocks;
            this.spentCoins = spentCoins;
        }
    }

    /** One row from GET /reuse — the witness-confirmed known-reuse database. */
    public static final class Reuse {
        public final String address;     // 0x
        public final boolean reused;
        public final long reuseCount;    // worst-leaf reuse depth

        public Reuse(String address, boolean reused, long reuseCount) {
            this.address = address;
            this.reused = reused;
            this.reuseCount = reuseCount;
        }
    }

    /* ---------- outputs ---------- */

    public enum Verdict {
        /** Node counter is at or ahead of the chain for every key. */
        OK,
        /** Chain shows more signatures than the node's counter on at least one key. */
        RISK_HEURISTIC,
        /** Witness-confirmed reuse at any depth: one re-use is enough to forge (a FutureCash stake
         *  was stolen that way on 2026-12-16), so there is no amber tier. */
        REUSE_RISK,
        /** No reuse and no counter risk, but an address signed in 2+ blocks: not proven safe. */
        MULTI_SIGNED
    }

    public enum Status { OK, AT_RISK, REUSED }

    /** One table row. */
    public static final class Row {
        public final int index;          // 1-based, matching the node's key order
        public final String address;     // Mx (locally derived), or a fallback string
        public final int local;          // node's uses counter
        public final long sigs;          // on-chain signatures (spend blocks)
        public final long coins;         // spent coins (upper bound)
        public final boolean risk;       // heuristic: sigs > local (classic keys only)
        public final boolean reused;     // definitive: in the known-reuse database
        public final long reuseCount;
        public final boolean blockScheme; // 128/4 block-as-keyuses key

        Row(int index, String address, int local, long sigs, long coins,
            boolean risk, boolean reused, long reuseCount, boolean blockScheme) {
            this.index = index;
            this.address = address;
            this.local = local;
            this.sigs = sigs;
            this.coins = coins;
            this.risk = risk;
            this.reused = reused;
            this.reuseCount = reuseCount;
            this.blockScheme = blockScheme;
        }

        public Status status() {
            if (reused) return Status.REUSED;
            if (risk) return Status.AT_RISK;
            return Status.OK;
        }
    }

    public static final class Result {
        public final List<Row> rows;
        public final Verdict verdict;
        public final long worstReuse;        // worst reuse depth seen, for the verdict copy
        /** The value to put in {@code keyuses:} on the next resync (already includes the margin). */
        public final long recommendedKeyUses;
        /** A key whose locally derived address disagreed with the server's — results untrustworthy. */
        public final boolean derivationMismatch;
        /** A key within EXHAUSTION_SLACK of maxuses; on exhaustion the node silently resets to 0. */
        public final boolean exhaustion;
        /** How many keys of each scheme — drives whether the keyuses advice / block note render. */
        public final int classicCount;
        public final int blockCount;

        Result(List<Row> rows, Verdict verdict, long worstReuse, long recommendedKeyUses,
               boolean derivationMismatch, boolean exhaustion, int classicCount, int blockCount) {
            this.rows = rows;
            this.verdict = verdict;
            this.worstReuse = worstReuse;
            this.recommendedKeyUses = recommendedKeyUses;
            this.derivationMismatch = derivationMismatch;
            this.exhaustion = exhaustion;
            this.classicCount = classicCount;
            this.blockCount = blockCount;
        }
    }

    /* ---------- the join ---------- */

    /**
     * Join the node's keys against the backend results.
     *
     * @param localKeys  from {@code keys action:list}, in node order
     * @param usage      /keyaudit rows (may be missing entries; missing == never spent)
     * @param reuse      /reuse rows (may be empty)
     * @param derived    locally derived addresses, parallel to localKeys (entry may be null if the
     *                   public key was malformed)
     */
    public static Result join(List<LocalKey> localKeys,
                              List<Usage> usage,
                              List<Reuse> reuse,
                              List<MinimaAddress.Result> derived) {

        final Map<String, Usage> byPk = new HashMap<>();
        if (usage != null) {
            for (Usage u : usage) {
                if (u != null && u.publicKey != null) byPk.put(upper(u.publicKey), u);
            }
        }
        final Map<String, Reuse> byAddr = new HashMap<>();
        if (reuse != null) {
            for (Reuse r : reuse) {
                if (r != null && r.address != null) byAddr.put(upper(r.address), r);
            }
        }

        final List<Row> rows = new ArrayList<>(localKeys.size());
        boolean anyRisk = false, anyReuse = false, anyMulti = false, mismatch = false, exhaustion = false;
        long recommended = 0, worstReuse = 0;
        int classicCount = 0, blockCount = 0;

        for (int i = 0; i < localKeys.size(); i++) {
            final LocalKey k = localKeys.get(i);
            final int local = k.uses;
            // block-as-keyuses key (keys action:list reports size/depth): uses ≈ block height,
            // managed by the node — the counter checks and the keyuses advice don't apply to it.
            final boolean blk = k.size == 128;
            if (blk) blockCount++; else classicCount++;
            final Usage u = k.publicKey == null ? null : byPk.get(upper(k.publicKey));
            final MinimaAddress.Result d = (derived != null && i < derived.size()) ? derived.get(i) : null;

            // Cross-check our derivation against the server's. A silent disagreement here would
            // mean we queried /reuse for the wrong address and got back a reassuring "not reused".
            if (d != null && u != null && u.address != null
                    && !upper(d.hex).equals(upper(u.address))) {
                mismatch = true;
            }

            if (k.maxUses > 0 && local > k.maxUses - EXHAUSTION_SLACK) exhaustion = true;

            final long sigs = u == null ? 0 : u.spendBlocks;
            final long coins = u == null ? 0 : u.spentCoins;
            if (sigs >= 2) anyMulti = true;

            // The /reuse lookup keys on the address we actually sent — our own derivation, falling
            // back to the server's echo if the key was malformed and we could not derive one.
            final String lookup = d != null ? d.hex : (u != null ? u.address : null);
            final Reuse r = lookup == null ? null : byAddr.get(upper(lookup));
            final boolean confirmedReuse = r != null && r.reused;
            if (confirmedReuse) {
                anyReuse = true;
                worstReuse = Math.max(worstReuse, r.reuseCount);
            }

            final boolean risk = !blk && sigs > local;
            if (risk) anyRisk = true;

            if (!blk) recommended = Math.max(recommended, Math.max(sigs, local));

            final String display = d != null ? d.mx : "(address unavailable)";
            rows.add(new Row(i + 1, display, local, sigs, coins,
                    risk, confirmedReuse, r == null ? 0 : r.reuseCount, blk));
        }

        // Precedence: confirmed reuse > counter heuristic > signed in 2+ blocks > OK.
        final Verdict verdict;
        if (anyReuse) {
            verdict = Verdict.REUSE_RISK;
        } else if (anyRisk) {
            verdict = Verdict.RISK_HEURISTIC;
        } else if (anyMulti) {
            verdict = Verdict.MULTI_SIGNED;
        } else {
            verdict = Verdict.OK;
        }

        return new Result(rows, verdict, worstReuse, recommended + KEYUSES_MARGIN,
                mismatch, exhaustion, classicCount, blockCount);
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(java.util.Locale.ROOT);
    }
}
