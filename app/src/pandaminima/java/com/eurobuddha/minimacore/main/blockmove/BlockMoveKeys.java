package com.eurobuddha.minimacore.main.blockmove;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.minima.objects.Address;
import org.minima.objects.base.MiniData;
import org.minima.objects.keys.TreeKey;
import org.minima.utils.BIP39;
import org.minima.utils.Crypto;

/**
 * 2.2.169 (PandaMinima, "Move to block-based keys"): the addresses a block-as-keyuses node WILL own for a phrase,
 * worked out on the classic node BEFORE it sweeps to them. Funds go there before any block node exists, so every step
 * is the node's own code, as read from minima.jar (megammrsync + Wallet.createNewKey / createNewSimpleAddress):
 * <pre>
 *   phrase'   = anyphrase ? phrase : BIP39.cleanSeedPhrase(phrase)
 *   base      = BIP39.convertStringToSeed(phrase')
 *   key(i)    = TreeKey(hashObjects(base, MiniData(BigInteger(i))), 128, 4)       // block; classic is 64, 3
 *   address(i)= new Address("RETURN SIGNEDBY(" + key(i).getPublicKey().to0xString() + ")")
 * </pre>
 * Proven on the corsair emulator, 20 Dec 2026: a block node restored from the list-words test vector held exactly
 * these keys at positions 0..3, and checkaddress called the index-0 address its own (relevant, simple). Pinned by
 * BlockMoveKeysTest. Before any send, {@link #matchesNode} repeats the proof on the phone with the running node's own
 * stored seed and classic keys. Nothing here logs or keeps a phrase, base seed or private key.
 */
public final class BlockMoveKeys {
    private BlockMoveKeys() {}

    /** Keys a block-as-keyuses node creates (Wallet.NUMBER_GETADDRESS_KEYS in block mode). */
    public static final int BLOCK_KEYS = 32;
    /** Keys a classic node creates. */
    public static final int CLASSIC_KEYS = 64;

    /** One derived key: index, public key and default address, all in the node's own spelling. */
    public static final class Key {
        public final int index;
        public final String publicKey;   // 0x + 64 upper-case hex, as KeyRow.getPublicKey
        public final String address;     // 0x + 64 hex
        public final String mx;          // the Mx form, in full
        Key(int index, String publicKey, String address, String mx) {
            this.index = index; this.publicKey = publicKey; this.address = address; this.mx = mx;
        }
    }

    /** The base seed exactly as megammrsync makes it; IllegalArgumentException for a list phrase that does not clean. */
    public static MiniData baseSeed(String phrase, boolean anyPhrase) {
        if (phrase == null || phrase.trim().isEmpty()) throw new IllegalArgumentException("No phrase");
        return BIP39.convertStringToSeed(anyPhrase ? phrase : BIP39.cleanSeedPhrase(phrase));
    }

    /** Public key of key {@code index} in one family (block 128/4, classic 64/3). */
    static String publicKey(MiniData base, int index, boolean block) {
        MiniData priv = Crypto.getInstance().hashObjects(base, new MiniData(new BigInteger(Integer.toString(index))));
        TreeKey key = block ? new TreeKey(priv, 128, 4) : new TreeKey(priv, 64, 3);
        return key.getPublicKey().to0xString();
    }

    /** A default (simple) address for a public key, as Wallet.createNewSimpleAddress writes its script. */
    public static Key key(int index, String publicKey) {
        Address a = new Address("RETURN SIGNEDBY(" + publicKey + ")");
        return new Key(index, publicKey, a.getAddressData().to0xString(), a.getMinimaAddress());
    }

    /** The first {@code count} keys of one family. Each key is a full TreeKey build: slow, run off the UI thread. */
    public static List<Key> keys(MiniData base, boolean block, int count, java.util.function.IntConsumer progress) {
        List<Key> out = new ArrayList<>(count);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            String pk = publicKey(base, i, block);
            if (pk == null || !pk.matches("0x[0-9A-F]{64}") || !seen.add(pk))
                throw new IllegalStateException("Invalid derived public key");
            out.add(key(i, pk));
            if (progress != null) progress.accept(i + 1);
        }
        return out;
    }

    /** The block-mode sweep destination for a phrase: key 0's address (a node always creates key 0 first). */
    public static Key destination(String phrase, boolean anyPhrase) {
        return destination(baseSeed(phrase, anyPhrase));
    }

    /** The same from a base seed (same-seed move: the node's own stored seed, never re-cleaned). */
    public static Key destination(MiniData base) {
        return keys(base, true, 1, null).get(0);
    }

    /**
     * The node's `seedrandom modifier:m` for a base seed, offline (2.2.170): hash(hash(MiniData(m), 0xDEADDEAD), base),
     * read from minima.jar and pinned against a real node's reply (corsair emulator, 20 Dec 2026). Identical on
     * classic and block nodes of one phrase (checked there too).
     */
    public static MiniData seedRandom(MiniData base, String modifier) {
        MiniData mod = MiniData.getMiniDataVersion(new org.minima.objects.base.MiniString(modifier));
        MiniData inner = Crypto.getInstance().hashObjects(mod, new MiniData("0xDEADDEAD"));
        return Crypto.getInstance().hashObjects(inner, base);
    }

    /** The ETH Wallet's node-derived key for a base seed (its seedrandom modifier), through its own checks. */
    public static com.eurobuddha.ethwallet.eth.EthWallet eth(MiniData base) {
        com.eurobuddha.ethwallet.eth.EthWallet w = new com.eurobuddha.ethwallet.eth.EthWallet();
        w.importKey(seedRandom(base, "ethbridge").to0xString());
        return w;
    }

    // ---- 2.2.178: keeping one phrase across the two key modes ---------------------------------------------------
    /** Signatures under one top-level one-time key of a classic key (64 keys a level, 3 levels: 64 * 64). */
    public static final long CLASSIC_TOP_SPAN = 64L * 64L;
    /** Blocks under one top-level one-time key of a block key (128 keys a level, 4 levels: 128^3). */
    public static final long BLOCK_TOP_SPAN = 128L * 128L * 128L;
    /** Signatures kept free below the limit, on top of the sweep's own (a classic node signs while it sweeps). */
    public static final long SAME_PHRASE_MARGIN = 256;

    /**
     * Key i of a classic node and key i of a block node on the SAME phrase are two trees grown from one seed, and
     * their top levels are the same one-time keys (proved against minima.jar: BlockMoveKeysTest). A classic key that
     * has signed n times has used top-level keys 0 .. n/4096; a block node at block b signs with top-level key
     * b/2,097,152. The same top-level key signing in both modes is one-time-key reuse, which can expose the funds.
     * So a phrase may be kept only while EVERY classic key's uses is below this figure. 0 = never (below block
     * 2,097,152 a block node signs with top-level key 0, which every classic key uses first).
     */
    public static long classicUsesLimit(long tipBlock) {
        return tipBlock < BLOCK_TOP_SPAN ? 0 : CLASSIC_TOP_SPAN * (tipBlock / BLOCK_TOP_SPAN);
    }

    /** True when a classic wallet whose busiest key signed {@code maxUses} times, with {@code stillToSign} more to
     *  come, may keep its phrase in block mode at {@code tipBlock}. Unknown figures (negative) are never safe. */
    public static boolean samePhraseSafe(long maxUses, long stillToSign, long tipBlock) {
        if (maxUses < 0 || stillToSign < 0 || tipBlock <= 0) return false;
        return maxUses + stillToSign < classicUsesLimit(tipBlock);
    }

    /** The highest "uses" in a `keys` reply's key list, or -1 when the list is empty or any key has no readable
     *  figure (fail closed: an unreadable key is not a key that never signed). */
    public static long maxUses(org.json.JSONArray keys) {
        if (keys == null || keys.length() == 0) return -1;
        long max = 0;
        for (int i = 0; i < keys.length(); i++) {
            org.json.JSONObject k = keys.optJSONObject(i);
            Object u = k == null ? null : k.opt("uses");
            long uses;
            try { uses = u == null ? -1 : new java.math.BigDecimal(String.valueOf(u)).longValueExact(); }
            catch (RuntimeException e) { uses = -1; }
            if (uses < 0) return -1;
            max = Math.max(max, uses);
        }
        return max;
    }

    /**
     * Guard 1b, on the phone before any send: the running classic node's own stored phrase must hash to its stored
     * seed, and its first {@code check} classic keys must be exactly what this class derives from that seed. Proves
     * base -> private seed -> TreeKey -> public key on THIS device and node build; only the tree shape differs for the
     * block keys. {@code nodePublicKeys} = every publickey of the node's `keys`.
     */
    public static boolean matchesNode(String storedPhrase, String storedSeedHex, Collection<String> nodePublicKeys, int check) {
        if (storedPhrase == null || storedSeedHex == null || nodePublicKeys == null || check < 1) return false;
        MiniData base = BIP39.convertStringToSeed(storedPhrase);
        if (!base.to0xString().equalsIgnoreCase(storedSeedHex)) return false;
        Set<String> node = new HashSet<>();
        for (String pk : nodePublicKeys) if (pk != null) node.add(pk.toUpperCase(Locale.ROOT).replace("0X", "0x"));
        for (Key k : keys(base, false, check, null)) if (!node.contains(k.publicKey)) return false;
        return true;
    }
}
