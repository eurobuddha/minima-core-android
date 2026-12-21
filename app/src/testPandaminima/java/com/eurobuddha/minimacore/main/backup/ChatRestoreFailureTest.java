package com.eurobuddha.minimacore.main.backup;

import android.app.Application;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** 2.2.203: a staged chat restore that fails leaves no decrypted copy behind, and records why for the app to say. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatRestoreFailureTest {

    @Test public void aFailedRestoreDeletesTheDecryptedCopyAndRecordsWhy() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File pending = new File(c.getFilesDir(), "chat-restore.zip");
        // A keets keypair of the wrong length makes apply throw (before anything is written).
        java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(zip)) {
            z.putNextEntry(new java.util.zip.ZipEntry("keets/keypair"));
            z.write(new byte[]{1, 2, 3, 4, 5});
            z.closeEntry();
        }
        Files.write(pending.toPath(), zip.toByteArray());
        File oldFailed = new File(c.getFilesDir(), "chat-restore.zip.failed");
        Files.write(oldFailed.toPath(), new byte[]{1, 2, 3});

        ChatBackup.applyPending(c);

        assertFalse("decrypted copy left behind", pending.exists());
        assertFalse("older build's decrypted copy left behind", oldFailed.exists());
        assertNotNull(c.getSharedPreferences("main_prefs", Context.MODE_PRIVATE).getString(ChatBackup.FAILED_PREF, null));
    }

    @Test public void aFreshStagingWriteIsLeftAlone() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File tmp = new File(c.getFilesDir(), "chat-restore.zip.tmp");
        Files.write(tmp.toPath(), new byte[]{1});
        ChatBackup.applyPending(c);
        assertTrue(tmp.exists());
        assertTrue(tmp.setLastModified(System.currentTimeMillis() - 11 * 60_000L));
        ChatBackup.applyPending(c);
        assertFalse(tmp.exists());
    }
}
