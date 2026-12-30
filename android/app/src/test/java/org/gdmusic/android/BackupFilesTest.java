package org.gdmusic.android;

import static org.junit.Assert.*;
import java.io.File;
import java.nio.file.Files;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class BackupFilesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private JSONObject data(int i) throws Exception {
        return new JSONObject().put("favorites", new JSONObject())
                .put("settings", new JSONObject().put("quality", "999").put("volume", i));
    }

    @Test public void rotateAndSkipInvalidBackups() throws Exception {
        File root = folder.newFolder();
        BackupFiles backups = new BackupFiles(root);
        for (int i = 0; i < 21; i++) backups.save(data(i));
        var ids = backups.list();
        assertEquals(16, ids.size());
        assertEquals(20, backups.read(ids.get(0)).getJSONObject("settings").getInt("volume"));
        Files.write(new File(root, ids.get(0)).toPath(), new byte[]{1});
        assertEquals(19, backups.read(backups.list().get(0)).getJSONObject("settings").getInt("volume"));
        assertThrows(Exception.class, () -> backups.read("../invalid.json"));
        assertThrows(Exception.class, () -> backups.save(new JSONObject()));
    }

    @Test public void malformedFavoriteCannotReplaceGoodSnapshot() throws Exception {
        var backups = new BackupFiles(folder.newFolder());
        backups.save(data(1));
        JSONObject bad = data(2);
        bad.getJSONObject("favorites").put("id", "broken");
        assertThrows(Exception.class, () -> backups.save(bad));
        assertEquals(1, backups.list().size());
    }

    @Test public void invalidOptionsAndBrokenPlaylistsMustNotBecomeRestorePoints() throws Exception {
        var backups = new BackupFiles(folder.newFolder());
        var data = data(1);
        var settings = data.getJSONObject("settings");
        settings.put("deleteOnUnlike", "true");
        assertThrows(org.json.JSONException.class, () -> backups.save(data));
        settings.put("deleteOnUnlike", false).put("playlists", "[{}]");
        assertThrows(org.json.JSONException.class, () -> backups.save(data));
        settings.put("playlists", "[]").put("fadeSeconds", 11);
        assertThrows(org.json.JSONException.class, () -> backups.save(data));
        settings.put("fadeSeconds", 3).put("autoDownloadHighest", "false");
        assertThrows(org.json.JSONException.class, () -> backups.save(data));
        settings.put("autoDownloadHighest", false);
        backups.save(data);
        assertEquals(1, backups.list().size());
    }
}
