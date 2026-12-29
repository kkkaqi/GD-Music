package org.gdmusic.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.Test;

public class MusicApiTest {
    @Test
    public void unlikeRemovesOnlyIndexedAndLegacyAudio() throws IOException {
        var dir = Files.createTempDirectory("gd-unlike");
        var named = Files.createFile(dir.resolve("歌 - 歌手.flac"));
        var other = Files.createFile(dir.resolve("歌 - 歌手 (2).flac"));
        var legacy = Files.createFile(dir.resolve("track-999.audio"));
        try {
            assertThrows(IOException.class, () ->
                    AudioFiles.removeFiles(dir.toFile(), "track-999", "../other.mp3"));
            AudioFiles.removeFiles(dir.toFile(), "track-999", named.getFileName().toString());
            AudioFiles.removeFiles(dir.toFile(), "track-999", "");
            org.junit.Assert.assertFalse(Files.exists(named));
            org.junit.Assert.assertFalse(Files.exists(legacy));
            org.junit.Assert.assertTrue(Files.exists(other));
        } finally {
            Files.deleteIfExists(named);
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(other);
            Files.delete(dir);
        }
    }

    @Test
    public void streamingSourcesFilterRestrictedTracksAndRepeatedButtons() throws Exception {
        String song = """
            <li class="work-item item_box"><button class="js-search" data-id="556948"></button>
            <h4><a>Song &amp; Music</a></h4><h5><a>Artist</a></h5></li>
            """;
        var street = DirectMusic.streetTracks(song + song, 10);
        assertEquals(1, street.size());
        assertEquals("Song & Music", street.get(0).title());
        org.junit.Assert.assertTrue(street.get(0).source().streamOnly());
        var tracks = DirectMusic.audiusTracks(new org.json.JSONObject("""
            {"data":[{"id":"a","title":"公开","is_streamable":true,"user":{"name":"甲"}},
                     {"id":"b","title":"受限","is_streamable":true,"is_stream_gated":true}]}
            """));
        assertEquals(2, tracks.size());
        assertEquals(1, tracks.stream().filter(t -> !t.restricted()).count());
        assertEquals("受限", tracks.get(1).access());
        assertEquals("公开 - 甲", AudioFiles.baseName(tracks.get(0)));
        org.junit.Assert.assertTrue(tracks.get(0).source().streamOnly());
    }

    @Test
    public void downloadNamesKeepArtistsAndDetectMediaType() throws Exception {
        var track = new MusicApi.Track(MusicSource.KUGOU, "1", "1", "", "歌: Live?", "甲 / 乙", "");
        assertEquals("歌 Live - 甲、乙", AudioFiles.baseName(track));
        var file = java.nio.file.Files.createTempFile("gd-audio", ".audio");
        try {
            java.nio.file.Files.write(file, "fLaCsample".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals("flac", AudioFiles.extension(file.toFile()));
        } finally {
            java.nio.file.Files.delete(file);
        }
    }

    @Test
    public void oldSourcesKeepDownloadPolicyAndOnlyJooxReturnsToSearch() {
        for (String id : List.of("kuwo", "tencent", "joox")) {
            MusicSource legacy = MusicSource.fromId(id, null);
            assertEquals(id, legacy.id);
            org.junit.Assert.assertFalse(MusicSource.ACTIVE.contains(legacy));
            assertEquals(id.equals("joox"), MusicSource.ONLINE.contains(legacy));
        }
    }

    @Test
    public void onlineSearchCoverAndLyricsUsePublicIds() throws Exception {
        for (MusicSource source : List.of(MusicSource.NETEASE, MusicSource.JOOX, MusicSource.BILIBILI)) {
            var calls = new java.util.ArrayList<String>();
            MusicApi api = new MusicApi(() -> 0, (ctx, query, value, publicApi) -> {
                org.junit.Assert.assertTrue(publicApi);
                org.junit.Assert.assertTrue(query.contains("&source=" + source.id + "&"));
                calls.add(query.split("&")[0] + ":" + value);
                if (query.startsWith("types=search")) return new WebsiteApi.Response(200,
                        "[{\"id\":\"track\",\"name\":\"song\",\"pic_id\":\"art\",\"lyric_id\":\"words\"}]");
                if (query.startsWith("types=pic")) return new WebsiteApi.Response(200, "{\"url\":\"https://example.org/art\"}");
                return new WebsiteApi.Response(200, "{\"lyric\":\"[00:01.00]test\"}");
            });
            var song = api.search(null, source, "song").get(0);
            assertEquals("https://example.org/art", api.coverUrl(null, song).toString());
            assertEquals(1, api.lyrics(null, song).size());
            assertEquals(List.of("types=search:song", "types=pic:art", "types=lyric:words"), calls);
        }
    }

    @Test
    public void publicJsonErrorsAreNotEmptyLinks() {
        for (int status : List.of(429, 503, 521)) {
            var attempts = new java.util.ArrayList<String>();
            MusicApi api = new MusicApi(() -> 0, (ctx, query, value, publicApi) -> {
                attempts.add(value);
                return new WebsiteApi.Response(200, "{\"code\":" + status + "}");
            });
            var error = assertThrows(IOException.class, () ->
                    api.playbackUrl(null, MusicSource.JOOX, "legacy", "track", Quality.STANDARD));
            org.junit.Assert.assertTrue(error.getMessage().contains(status == 429 ? "限流" : String.valueOf(status)));
            assertEquals(List.of("track"), attempts);
        }
    }

    @Test
    public void publicPlaybackPrefersTrackIdAndKeepsDownloadsOnOriginalRoute() throws Exception {
        for (MusicSource source : List.of(MusicSource.NETEASE, MusicSource.JOOX, MusicSource.BILIBILI)) {
            var calls = new java.util.ArrayList<String>();
            MusicApi api = new MusicApi(() -> 0, (ctx, query, value, publicApi) -> {
                calls.add(publicApi + ":" + value);
                return new WebsiteApi.Response(200, "{\"url\":\"https://example.org/song.mp3\"}");
            });
            api.playbackUrl(null, source, "legacy", "track", Quality.HI_RES);
            api.playbackUrl(null, source, "legacy", "track", Quality.HI_RES);
            api.audioUrl(null, source, "legacy", "track", Quality.HI_RES);
            assertEquals(List.of("true:track", (source == MusicSource.NETEASE) + ":legacy"), calls);
        }
    }

    @Test
    public void publicUrlFallsBackOnlyOnEmptyResultAndDoesNotShareWebsiteCache() throws Exception {
        var calls = new java.util.ArrayList<String>();
        MusicApi api = new MusicApi(() -> 0, (ctx, query, value, publicApi) -> {
            calls.add(publicApi + ":" + value);
            if ("busy".equals(value)) return new WebsiteApi.Response(521, "");
            return new WebsiteApi.Response(200, "new".equals(value) ? "{\"url\":\"\"}"
                    : "{\"url\":\"https://example.org/song.mp3\"}");
        });
        api.playbackUrl(null, MusicSource.JOOX, "old", "new", Quality.STANDARD);
        api.audioUrl(null, MusicSource.JOOX, "old", "new", Quality.STANDARD);
        assertThrows(IOException.class, () -> api.playbackUrl(null, MusicSource.JOOX, "old", "busy", Quality.STANDARD));
        api.playbackUrl(null, MusicSource.YTMUSIC, "media", "other", Quality.STANDARD);
        assertEquals(List.of("true:new", "true:old", "false:old", "true:busy", "false:media"), calls);
    }

    @Test
    public void metadataLeavesRoomForTheNextPlayback() throws Exception {
        long[] now = {0};
        java.util.List<String> sent = new java.util.ArrayList<>();
        MusicApi api = new MusicApi(() -> now[0], (ctx, query, value, usePublic) -> {
            sent.add(query);
            return new WebsiteApi.Response(200, "{\"url\":\"https://example.org/test\"}");
        });
        var track = new MusicApi.Track(MusicSource.NETEASE, "t", "url", "ly", "name", "artist", "cover");
        for (int i = 0; i < 4; i++) api.playbackUrl(null, MusicSource.NETEASE, "x", "t" + i, Quality.STANDARD);
        org.junit.Assert.assertThrows(IOException.class, () -> api.coverUrl(null, track));
        org.junit.Assert.assertThrows(IOException.class, () -> api.lyrics(null, track));
        api.playbackUrl(null, MusicSource.NETEASE, "x", "next", Quality.STANDARD);
        org.junit.Assert.assertEquals(5, sent.size());
        now[0] += 10001;
        org.junit.Assert.assertNotNull(api.coverUrl(null, track));
    }

    @Test
    public void publicLimitsUseRollingWindowsAndCacheHitsSpendNoQuota() throws Exception {
        long[] now = {0};
        MusicApi api = new MusicApi(() -> now[0], (ctx, query, value, publicApi) ->
                new WebsiteApi.Response(200, "{\"url\":\"https://example.org/test\"}"));
        for (int i = 0; i < 5; i++) api.playbackUrl(null, MusicSource.NETEASE, "x", "t"+i, Quality.STANDARD);
        api.playbackUrl(null, MusicSource.NETEASE, "x", "t0", Quality.STANDARD);
        now[0] = 9_999;
        assertThrows(IOException.class, () -> api.playbackUrl(null, MusicSource.JOOX, "y", "six", Quality.STANDARD));
        now[0] = 10_000;
        for (int i = 5; i < 10; i++) api.playbackUrl(null, MusicSource.JOOX, "x", "t"+i, Quality.STANDARD);
        now[0] = 59_999;
        assertThrows(IOException.class, () -> api.playbackUrl(null, MusicSource.BILIBILI, "z", "eleven", Quality.STANDARD));
        now[0] = 60_000;
        api.playbackUrl(null, MusicSource.BILIBILI, "z", "eleven", Quality.STANDARD);
    }

    @Test
    public void directSearchLabelsPaidTracksAndKeepsStablePlaybackIds() throws Exception {
        var migu = DirectMusic.parseTracks(MusicSource.MIGU, new org.json.JSONObject("""
                {"code":"000000","songResultData":{"result":[
                  {"name":"歌","contentId":"123","copyrightId":"01X","chargeAuditions":"0",
                   "rateFormats":[{"formatType":"PQ","price":"0"}],"singers":[{"name":"甲"},{"name":"乙"}]},
                  {"name":"试听","contentId":"456","copyrightId":"02X","chargeAuditions":"1",
                   "rateFormats":[{"formatType":"PQ","price":"0"}]},
                  {"name":"会员","contentId":"789","copyrightId":"03X","chargeAuditions":"1",
                   "rateFormats":[{"formatType":"PQ","price":"200","showTag":["vip"]}]}]}}
                """), 20);
        assertEquals(3, migu.size());
        assertEquals(1, migu.stream().filter(t -> !t.restricted()).count());
        assertEquals("受限", migu.get(1).access());
        assertEquals("VIP", migu.get(2).access());
        assertEquals("123-01X", migu.get(0).playbackId());
        assertEquals("甲 / 乙", migu.get(0).artist());
        var kugou = DirectMusic.parseTracks(MusicSource.KUGOU, new org.json.JSONObject("""
                {"status":1,"data":{"lists":[
                  {"SongName":"歌","FileHash":"12345678901234567890123456789012","Privilege":0,"PayType":0},
                  {"SongName":"付费","FileHash":"12345678901234567890123456789013","Privilege":0,"PayType":1}]}}
                """), 20);
        assertEquals(2, kugou.size());
        assertEquals(1, kugou.stream().filter(t -> !t.restricted()).count());
        assertEquals("受限", kugou.get(1).access());
        assertEquals("12345678901234567890123456789012", kugou.get(0).id());
    }

    @Test
    public void searchUsesPlaybackIdAndSkipsIncompleteResults() throws Exception {
        List<MusicApi.Track> tracks = MusicApi.parseTracks(MusicSource.EMBEAT, """
                [{"id":"10","url_id":"20","name":"歌名","artist":["甲","乙"],"source":"embeat","pic_id":"30"},
                 {"id":30,"url_id":"","name":"另一个版本","source":"netease","artist":"丙"},
                 {"name":"缺少编号"},{"id":"40","name":""}]
                """);
        assertEquals(2, tracks.size());
        assertEquals("20", tracks.get(0).playbackId());
        assertEquals("10", tracks.get(0).id());
        assertEquals("30", tracks.get(0).coverId());
        assertEquals(MusicSource.EMBEAT, tracks.get(0).source());
        assertEquals("甲 / 乙", tracks.get(0).artist());
        assertEquals("30", tracks.get(1).playbackId());
        assertEquals(MusicSource.NETEASE, tracks.get(1).source());
        assertEquals("丙", tracks.get(1).artist());
        assertEquals("", tracks.get(1).coverId());
    }

    @Test
    public void audioUrlsRequireHttpOrHttpsAndPreferSecureNeteaseCdn() throws Exception {
        assertEquals("https://m801.music.126.net/song.mp3",
                MusicApi.parseAudioUrl("{\"url\":\"http://m801.music.126.net/song.mp3\"}"));
        assertEquals("https://example.org/song.mp3",
                MusicApi.parseAudioUrl("{\"url\":\"https://example.org/song.mp3\"}"));
        assertEquals("https://music.gdstudio.org/media/song.mp3",
                MusicApi.parseAudioUrl("{\"url\":\"/media/song.mp3\"}"));
        assertThrows(IOException.class, () -> MusicApi.parseAudioUrl("{\"url\":\"\"}"));
        assertThrows(IOException.class, () -> MusicApi.parseAudioUrl("{\"url\":\"file:///sdcard/a.mp3\"}"));
        assertThrows(IOException.class, () -> MusicApi.parseAudioUrl("{\"url\":\"http://example.org/a.mp3\"}"));
    }
}
