package com.eurobuddha.minimaapi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.security.MessageDigest;

/** The old family certificate is pinned by its SHA-256; nothing else is family by certificate. */
public class FamilySignerTest {

    static String sha256(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }

    @Test public void thePinIsTheFamilyCertificate() {
        assertEquals("eca1383c9d27683a281fbe6355356267877dc2dd14d963d7cc289ca0700e517f", FamilySigner.OLD_FAMILY_CERT_SHA256);
    }

    @Test public void onlyTheExactCertificateMatches() throws Exception {
        byte[] cert = "a public test certificate".getBytes("UTF-8");
        assertTrue(FamilySigner.matches(cert, sha256(cert)));
        assertTrue("upper-case pin", FamilySigner.matches(cert, sha256(cert).toUpperCase()));
        byte[] other = "a public test certificatf".getBytes("UTF-8");
        assertFalse(FamilySigner.matches(other, sha256(cert)));
        assertFalse(FamilySigner.matches(null, sha256(cert)));
        assertFalse(FamilySigner.matches(new byte[0], sha256(cert)));
        assertFalse(FamilySigner.matches(cert, null));
        assertFalse(FamilySigner.matches(cert, ""));
        assertFalse("a prefix of the pin", FamilySigner.matches(cert, sha256(cert).substring(0, 32)));
    }

    @Test public void anyOtherCertificateIsNotTheOldFamily() throws Exception {
        assertFalse(FamilySigner.oldFamily("some other key".getBytes("UTF-8")));
        assertFalse(FamilySigner.oldFamily(null));
    }

    @Test public void nothingInstalledIsNotFamily() {
        assertFalse(FamilySigner.isFamily(null, "com.eurobuddha.atomix"));
    }
}
