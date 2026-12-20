package com.eurobuddha.minimaapi;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;

/**
 * Who counts as the Minima family on this phone.
 *
 * Owner, 20 Dec 2026: FULL backwards compatibility with the old family. Every com.eurobuddha.* app released up to
 * December 2026 is signed with one key, and that key is lost: those apps can never be updated, and they stay family.
 * PandaMinima (ltd.pickledigital.pandaminima) and whatever is rebuilt after it are signed with a new key. So an
 * installed app is family when it is signed with THIS app's own key, or solely with the old family key.
 *
 * In the three bears the own key IS the old family key, so this answers exactly what checkSignatures did.
 */
public final class FamilySigner {
    private FamilySigner() {}

    /** SHA-256 of the old family signing certificate (also app/build.gradle UPDATE_CERT_SHA256 of the three bears). */
    public static final String OLD_FAMILY_CERT_SHA256 = "eca1383c9d27683a281fbe6355356267877dc2dd14d963d7cc289ca0700e517f";

    /** True when {@code pkg} is installed and signed with this app's own key, or with the old family key alone. */
    public static boolean isFamily(Context c, String pkg) {
        if (c == null || pkg == null) return false;
        try {
            PackageManager pm = c.getPackageManager();
            if (pm.checkSignatures(pkg, c.getPackageName()) == PackageManager.SIGNATURE_MATCH) return true;
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi == null || pi.signingInfo == null || pi.signingInfo.hasMultipleSigners()) return false;
            Signature[] signers = pi.signingInfo.getApkContentsSigners();
            return signers != null && signers.length == 1 && oldFamily(signers[0].toByteArray());
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    /** True when {@code certificate} (the DER bytes Android reports for a signer) is the old family certificate. */
    static boolean oldFamily(byte[] certificate) { return matches(certificate, OLD_FAMILY_CERT_SHA256); }

    static boolean matches(byte[] certificate, String sha256Hex) {
        if (certificate == null || certificate.length == 0 || sha256Hex == null || sha256Hex.length() != 64) return false;
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(certificate);
            StringBuilder b = new StringBuilder(64);
            for (byte x : d) b.append(String.format("%02x", x));
            return MessageDigest.isEqual(b.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    sha256Hex.toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException e) {
            return false;
        }
    }
}
