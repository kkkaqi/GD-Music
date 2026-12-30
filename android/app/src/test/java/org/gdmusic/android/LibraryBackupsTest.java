package org.gdmusic.android;

import static org.junit.Assert.*;
import android.content.SharedPreferences;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LibraryBackupsTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    // 在 JVM 中保留两个独立的偏好文件，模拟第二次 commit 失败。备份和 JSON 使用正式实现。
    private static final class Preferences {
        private final Map<String, Object> values = new HashMap<>();
        private boolean reject;
        final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (p, method, args) -> switch (method.getName()) {
                    case "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null;
                    case "getAll" -> new HashMap<>(values);
                    case "edit" -> editor();
                    default -> throw new AssertionError(method);
                });

        private SharedPreferences.Editor editor() {
            var staged = new HashMap<>(values);
            return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class}, (p, method, args) -> {
                        switch (method.getName()) {
                            case "clear" -> staged.clear();
                            case "remove" -> staged.remove(args[0]);
                            case "putString", "putInt", "putBoolean" -> staged.put((String) args[0], args[1]);
                            case "commit" -> {
                                values.clear();
                                values.putAll(staged);
                                boolean accepted = !reject;
                                reject = false;
                                return accepted;
                            }
                            default -> throw new AssertionError(method);
                        }
                        return p;
                    });
        }
    }

    private final Preferences favorites = new Preferences();
    private final Preferences options = new Preferences();

    private LibraryBackups open() {
        return new LibraryBackups(folder.getRoot(), favorites.prefs, options.prefs, () -> {});
    }

    private LibrarySync.Change incoming() throws Exception {
        try (var input = getClass().getResourceAsStream("/library-v1.json")) {
            var doc = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            return LibrarySync.merge(LibrarySync.document(new JSONArray(), new JSONArray()), doc);
        }
    }

    @Test public void importedAlbumSurvivesLocalSaveAndBackupRestore() throws Exception {
        var backups = open();
        options.values.put("quality", "740");
        options.values.put("gapless", true);
        options.values.put("fadeSeconds", 3);
        options.values.put("sleepAt", 123L);
        backups.merge(incoming());
        String key = FavoriteLibrary.key(MusicSource.NETEASE, "1");
        var saved = backups.available().get(0);
        favorites.values.clear();
        options.values.clear();
        options.values.put("sleepAt", 456L);
        backups.restore(saved);
        assertEquals(2, favorites.values.size());
        var entry = new JSONObject((String) favorites.values.get(key));
        assertEquals("专辑甲", entry.optString("album"));
        var exported = LibrarySync.row(FavoriteLibrary.decode(entry.toString()));
        assertEquals("专辑甲", exported.getString("album"));
        assertEquals("740", entry.getString("quality"));
        assertEquals(Quality.HI_RES, FavoriteLibrary.decode(entry.toString()).downloadQuality());
        assertEquals(true, options.values.get("gapless"));
        assertEquals(3, options.values.get("fadeSeconds"));
        assertEquals(456L, options.values.get("sleepAt"));
        assertEquals("我的歌单", new JSONArray((String) options.values.get("playlists")).getJSONObject(0).getString("name"));
        backups.close();
    }

    @Test public void disabledHighestQualityRoundTripsAndOnlyAffectsNewFavorites() throws Exception {
        var backups = open();
        options.values.put("quality", "192");
        options.values.put("autoDownloadHighest", false);
        backups.merge(incoming());
        String key = FavoriteLibrary.key(MusicSource.NETEASE, "1");
        String snapshot = backups.available().get(0);
        options.values.put("autoDownloadHighest", true);
        options.values.put("quality", "320");
        backups.merge(incoming());
        assertEquals(Quality.HIGHER, FavoriteLibrary.decode((String) favorites.values.get(key)).downloadQuality());
        backups.restore(snapshot);
        assertEquals(false, options.values.get("autoDownloadHighest"));
        assertEquals(Quality.HIGHER, FavoriteLibrary.decode((String) favorites.values.get(key)).downloadQuality());
        backups.close();
    }

    @Test public void legacyFavoriteGainsAlbumWithoutChangingQualityOrDate() throws Exception {
        var backups = open();
        String key = FavoriteLibrary.key(MusicSource.NETEASE, "1");
        var change = incoming();
        var track = LibrarySync.track(change.data().getJSONArray("favorites").getJSONObject(0));
        var legacy = new JSONObject(FavoriteLibrary.encode(track, Quality.STANDARD, 123L, "", false));
        legacy.remove("album");
        legacy.remove("autoDownloadHighest");
        favorites.values.put(key, legacy.toString());
        options.values.put("quality", "999");
        backups.merge(change);
        var entry = FavoriteLibrary.decode((String) favorites.values.get(key));
        assertEquals("专辑甲", entry.album());
        assertEquals(123L, entry.added());
        assertEquals(Quality.STANDARD, entry.quality());
        assertEquals(Quality.STANDARD, entry.downloadQuality());
        backups.close();
    }

    @Test public void secondCommitFailureRollsBackFavoritesAndSettings() throws Exception {
        var backups = open();
        options.values.put("quality", "320");
        options.reject = true;
        assertThrows(IOException.class, () -> backups.merge(incoming()));
        assertTrue(favorites.values.isEmpty());
        assertEquals(1, options.values.size());
        assertEquals("320", options.values.get("quality"));
        backups.close();
    }

    @Test public void restartRestoresValidSnapshotAndKeepsBrokenPreferences() throws Exception {
        var backups = open();
        backups.merge(incoming());
        backups.close();
        favorites.values.put("bad", "invalid");
        var reopened = open();
        assertTrue(reopened.initialize());
        assertEquals(2, favorites.values.size());
        assertFalse(favorites.values.containsKey("bad"));
        assertEquals(1, folder.getRoot().list((dir, name) -> name.startsWith("damaged-")).length);
        reopened.close();
    }
}
