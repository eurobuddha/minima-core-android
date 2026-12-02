package com.eurobuddha.minimacore.integrated;

import static org.junit.Assert.*;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.io.FileOutputStream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 2.2.140: the update's restart confirm counts Mail's outgoing rows still 'posting', and never hides an unreadable outbox. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdateInFlightMailTest {

    @Test public void noMailDatabaseIsNothingAndIsNotCreated() {
        Application app = RuntimeEnvironment.getApplication();
        assertEquals(0, PandamoniumHooks.mailPosting(app));
        assertFalse(app.getDatabasePath("minima_mail.db").exists());
    }

    @Test public void countsOnlyOutgoingPostingRows() {
        Application app = RuntimeEnvironment.getApplication();
        File path = app.getDatabasePath("minima_mail.db");
        path.getParentFile().mkdirs();
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(path, null);
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY, incoming INTEGER, status TEXT)");
        db.execSQL("INSERT INTO messages (incoming, status) VALUES (0,'posting'),(0,'posting'),(0,'failed'),(0,'sent'),(1,'posting')");
        db.close();
        assertEquals(2, PandamoniumHooks.mailPosting(app));
    }

    @Test public void unreadableOutboxIsSaid() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        File path = app.getDatabasePath("minima_mail.db");
        path.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(path)) { out.write("not a database".getBytes()); }
        assertEquals(-1, PandamoniumHooks.mailPosting(app));
    }
}
