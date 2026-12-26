package org.gdmusic.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

import static org.gdmusic.android.MusicApi.encode;

final class DirectMusic {
    private static final String STREET = "https://www.streetvoice.cn";
    private static final String AUDIUS = "https://api.audius.co/v1/tracks";
    private static final String MIGU_SEARCH = "https://c.musicapp.migu.cn/v1.0/content/search_all.do"
            + "?pageNo=1&pageSize=20&isCopyright=1&sort=1&searchSwitch="
            + encode("{\"song\":1,\"album\":0,\"singer\":0,\"tagSong\":1,\"mvSong\":0,\"bestShow\":1}");
    private static final String MIGU_PLAYER = "https://app.c.nf.migu.cn/MIGUM3.0/strategy/pc/listen/v1.0";
    private static final String HASH = "[a-fA-F0-9]{32}";

    private static String fetch(String url) throws IOException {
        var headers = new HashMap<String, String>();
        if (url.startsWith(MIGU_PLAYER + "?")) {
            headers.put("channel", "0146951");
            headers.put("Referer", "https://music.migu.cn/");
        }
        var response = MusicApi.get(url, headers);
        if (response.status() != 200) throw new IOException("音源请求失败（HTTP " + response.status() + "）");
        return response.body();
    }

    private static JSONObject json(String url) throws IOException {
        try {
            return new JSONObject(fetch(url));
        } catch (JSONException error) {
            throw new IOException("音源返回的数据无法解析", error);
        }
    }

    static URI mediaUri(String value, MusicSource source) {
        try {
            var uri = URI.create(value.replaceFirst("^http:", "https:"));
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getPort() != -1
                    || uri.getUserInfo() != null) return null;
            return switch (source) {
                case KUGOU -> uri.getHost().endsWith(".kugou.com") ? uri : null;
                case MIGU -> uri.getHost().endsWith(".migu.cn") ? uri : null;
                case STREETVOICE -> uri.getHost().endsWith(".streetvoice.cn") ? uri : null;
                case AUDIUS -> uri; // 封面托管在不同的内容节点
                default -> null;
            };
        } catch (IllegalArgumentException ignored) {
            // 收藏中可能没有有效的封面或歌词地址。
        }
        return null;
    }

    static List<MusicApi.Track> search(MusicSource source, String name, int count) throws IOException {
        if (source == MusicSource.STREETVOICE) {
            return streetTracks(fetch(STREET + "/search/?type=song&page=1&q=" + encode(name)), count);
        }
        if (source == MusicSource.AUDIUS) {
            return audiusTracks(json(AUDIUS + "/search?query=" + encode(name) + "&limit=" + count));
        }
        String url = source == MusicSource.KUGOU
                ? "https://songsearch.kugou.com/song_search_v2?page=1&pagesize=" + count + "&keyword=" + encode(name)
                : MIGU_SEARCH + "&text=" + encode(name);
        return parseTracks(source, json(url), count);
    }

    static List<MusicApi.Track> streetTracks(String page, int count) {
        List<MusicApi.Track> tracks = new ArrayList<>();
        var seen = new HashSet<String>();
        for (Element row : Jsoup.parse(page).select("li.work-item.item_box")) {
            Element button = row.selectFirst("button.js-search[data-id]");
            String title = row.select("h4 a").text();
            if (button == null || title.isEmpty()) continue;
            String id = button.attr("data-id");
            if (!id.matches("[0-9]+") || !seen.add(id)) continue;
            tracks.add(new MusicApi.Track(MusicSource.STREETVOICE, id, id, id, title,
                    row.select("h5 a").text(), row.select("img").attr("src")));
            if (tracks.size() >= count) break;
        }
        return tracks;
    }

    static List<MusicApi.Track> audiusTracks(JSONObject response) throws IOException {
        List<MusicApi.Track> tracks = new ArrayList<>();
        JSONArray rows = response.optJSONArray("data");
        if (rows == null) throw new IOException("Audius 搜索暂不可用");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id");
            String title = row.optString("title").trim();
            if (!id.matches("[a-zA-Z0-9_-]+") || title.isEmpty()) continue;
            JSONObject artist = row.optJSONObject("user");
            JSONObject cover = row.optJSONObject("artwork");
            tracks.add(new MusicApi.Track(MusicSource.AUDIUS, id, id, id, title,
                    artist == null ? "" : artist.optString("name"), cover == null ? "" : cover.optString("480x480"),
                    row.optBoolean("is_streamable") && !row.optBoolean("is_stream_gated") ? "" : "受限", ""));
        }
        return tracks;
    }

    static List<MusicApi.Track> parseTracks(MusicSource source, JSONObject data, int count) throws IOException {
        List<MusicApi.Track> tracks = new ArrayList<>();
        boolean kugou = source == MusicSource.KUGOU;
        if (kugou ? data.optInt("status") != 1 : !"000000".equals(data.optString("code"))) {
            throw new IOException(source.label + "搜索暂不可用");
        }
        JSONObject result = data.optJSONObject(kugou ? "data" : "songResultData");
        if (result == null) return tracks;
        JSONArray rows = result.optJSONArray(kugou ? "lists" : "result");
        for (int i = 0; rows != null && i < rows.length() && tracks.size() < count; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String title = row.optString(kugou ? "SongName" : "name").trim();
            if (title.isEmpty()) continue;
            if (kugou) {
                String hash = row.optString("FileHash");
                if (!hash.matches(HASH)) continue;
                tracks.add(new MusicApi.Track(source, hash, hash, hash, title,
                        row.optString("SingerName").replace("&", " / "), row.optString("Image").replace("{size}", "400"),
                        row.optInt("Privilege", -1) == 0 && row.optInt("PayType", -1) == 0 ? "" : "受限", ""));
            } else {
                String content = row.optString("contentId");
                String copyright = row.optString("copyrightId");
                if (!content.matches("[0-9]+") || !copyright.matches("[a-zA-Z0-9]+")) continue;
                String id = content + "-" + copyright;
                JSONArray singers = row.optJSONArray("singers");
                List<String> artists = new ArrayList<>();
                for (int j = 0; singers != null && j < singers.length(); j++) {
                    JSONObject singer = singers.optJSONObject(j);
                    if (singer != null && !singer.optString("name").isEmpty()) artists.add(singer.optString("name"));
                }
                JSONArray images = row.optJSONArray("imgItems");
                JSONObject first = images == null ? null : images.optJSONObject(0);
                tracks.add(new MusicApi.Track(source, id, id, row.optString("lyricUrl"), title,
                        String.join(" / ", artists), first == null ? "" : first.optString("img"),
                        miguAccess(row), ""));
            }
        }
        return tracks;
    }

    private static String miguAccess(JSONObject row) {
        boolean vip = false;
        JSONArray formats = row.optJSONArray("rateFormats");
        for (int i = 0; formats != null && i < formats.length(); i++) {
            JSONObject format = formats.optJSONObject(i);
            if (format == null || !"PQ".equals(format.optString("formatType"))) continue;
            if (format.optString("showTag").toLowerCase(java.util.Locale.ROOT).contains("vip")) vip = true;
            else if ("0".equals(row.optString("chargeAuditions")) && "0".equals(format.optString("price"))) return "";
        }
        return vip ? "VIP" : "受限";
    }

    static String audio(MusicSource source, String id) throws IOException {
        if (source == MusicSource.AUDIUS && id.matches("[a-zA-Z0-9_-]+")) return AUDIUS + "/" + id + "/stream";
        if (source == MusicSource.STREETVOICE && id.matches("[0-9]+")) {
            var result = MusicApi.requestUrl(STREET + "/api/v5/song/" + id + "/hls/file/",
                    java.util.Collections.emptyMap(), "POST");
            if (result.status() != 200) throw new MusicApi.NoAudio();
            try {
                URI uri = mediaUri(new JSONObject(result.body()).optString("file"), source);
                if (uri == null) throw new MusicApi.NoAudio();
                return uri.toString();
            } catch (JSONException error) {
                throw new MusicApi.NoAudio();
            }
        }
        JSONObject data;
        if (source == MusicSource.KUGOU && id.matches(HASH)) {
            data = json("https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" + id);
            if (data.optInt("status") != 1 || data.optInt("privilege", -1) != 0 || data.optInt("pay_type", -1) != 0
                    || !id.equalsIgnoreCase(data.optString("hash"))) throw new MusicApi.NoAudio();
        } else if (source == MusicSource.MIGU && id.matches("[0-9]+-[a-zA-Z0-9]+")) {
            String[] ids = id.split("-");
            JSONObject result = json(MIGU_PLAYER + "?scene=&netType=01&resourceType=2&copyrightId=" + ids[1]
                    + "&contentId=" + ids[0] + "&toneFlag=PQ");
            data = result.optJSONObject("data");
            if (!"000000".equals(result.optString("code")) || data == null || data.optInt("auditionsLength") > 0
                    || !data.optString("cannotCode").isEmpty()) throw new MusicApi.NoAudio();
        } else {
            throw new MusicApi.NoAudio();
        }
        URI url = mediaUri(data.optString("url"), source);
        if (url == null) throw new MusicApi.NoAudio();
        return url.toString();
    }

    static String lyrics(MusicApi.Track track) throws IOException {
        if (track.source() == MusicSource.AUDIUS) return "";
        if (track.source() == MusicSource.STREETVOICE) {
            if (!track.id().matches("[0-9]+")) return "";
            return json(STREET + "/api/v5/song/" + track.id() + "/").optString("lyrics", "");
        }
        if (track.source() == MusicSource.MIGU) {
            URI url = mediaUri(track.lyricId(), track.source());
            return url != null && url.getHost().endsWith(".musicapp.migu.cn") ? fetch(url.toString()) : "";
        }
        if (!track.id().matches(HASH)) return "";
        JSONArray candidates = json("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=" + track.id())
                .optJSONArray("candidates");
        JSONObject candidate = candidates == null ? null : candidates.optJSONObject(0);
        if (candidate == null || candidate.optString("accesskey").isEmpty()) return "";
        JSONObject file = json("https://lyrics.kugou.com/download?ver=1&client=pc&fmt=lrc&charset=utf8&id="
                + encode(candidate.optString("id")) + "&accesskey=" + encode(candidate.optString("accesskey")));
        try {
            return new String(Base64.getDecoder().decode(file.optString("content")), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            throw new IOException("歌词读取失败", error);
        }
    }
}
