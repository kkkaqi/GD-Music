package org.gdmusic.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

// 仅解析曲目元数据。播放和下载仍由原有权限与音频解析流程处理。
final class PlatformCatalog {
    private static final class SectionUnavailable extends IOException {
        SectionUnavailable() { super("B 站分区查询暂不可用"); }
    }
    private static final Set<String> MUSIC_SECTIONS = new java.util.HashSet<>(java.util.Arrays.asList(
            "原创音乐", "翻唱", "演奏", "音乐现场", "音乐综合", "MV", "音乐教学", "电音", "VOCALOID·UTAU", "虚拟歌手"));
    private static final String PURCHASE = "data-eqho--modules--purchase-modal-launcher-url-value";
    private static final Pattern TRACK = Pattern.compile("/track/(\\d+)$");

    static String platformPage(MusicSource source, String id) {
        if (source == MusicSource.YTMUSIC && id.matches("[\\w-]{11}")) return "https://music.youtube.com/watch?v=" + id;
        if (source == MusicSource.BILIBILI && id.matches("BV[a-zA-Z0-9]{10}")) return "https://www.bilibili.com/video/" + id;
        if (!id.matches("[0-9]+")) return "";
        return switch (source) {
            case TIDAL -> "https://tidal.com/browse/track/" + id;
            case QOBUZ -> "https://open.qobuz.com/track/" + id;
            case APPLE -> "https://music.apple.com/hk/song/" + id;
            default -> "";
        };
    }

    static boolean supports(MusicSource source) {
        return switch (source) {
            case NETEASE, APPLE, BILIBILI, QOBUZ, YTMUSIC -> true;
            default -> false;
        };
    }

    static List<MusicApi.Track> search(MusicSource source, String name, int count) throws IOException {
        String q = MusicApi.encode(name).replace("+", "%20");
        if (source == MusicSource.QOBUZ && (q.equals(".") || q.equals(".."))) return Collections.emptyList();
        String url = switch (source) {
            case NETEASE -> "https://music.163.com/api/search/get/web?type=1&offset=0&limit=20&s=" + q;
            case APPLE -> "https://itunes.apple.com/search?media=music&entity=song&limit=20&country=HK&term=" + q;
            case BILIBILI -> "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=" + q + "&page=1&tids=3";
            case QOBUZ -> "https://www.qobuz.com/us-en/search/tracks/" + q;
            case YTMUSIC -> "https://www.youtube.com/results?search_query=" + q + "%20music";
            default -> throw new IOException("该音源暂无备用目录");
        };
        boolean html = source == MusicSource.QOBUZ || source == MusicSource.YTMUSIC;
        var response = MusicApi.get(url, Collections.singletonMap("Accept", html ? "text/html" : "application/json"));
        if (source == MusicSource.BILIBILI && (response.status() == 200 || response.status() == 412)) {
            if (response.status() == 200) {
                try {
                    var rows = parse(source, response.body(), count);
                    if (!rows.isEmpty()) return rows;
                } catch (SectionUnavailable error) {
                    // 分区接口也可能用 HTTP 200 和业务码 -412 表示不可用，继续尝试综合搜索。
                }
            }
            if (Thread.currentThread().isInterrupted()) throw new IOException("搜索已取消");
            response = MusicApi.get("https://api.bilibili.com/x/web-interface/search/all/v2?keyword=" + q + "&page=1",
                    Collections.emptyMap());
        }
        if (response.status() != 200) throw new IOException("备用目录不可用（HTTP " + response.status() + "）");
        return parse(source, response.body(), count);
    }

    static List<MusicApi.Track> parse(MusicSource source, String body, int count) throws IOException {
        List<MusicApi.Track> tracks = new ArrayList<>();
        try {
            if (source == MusicSource.QOBUZ) {
                var items = Jsoup.parse(body).select(".ListItem");
                if (items.isEmpty()) throw new IOException("Qobuz 目录无可识别的曲目");
                for (Element item : items) {
                    var link = item.selectFirst("[" + PURCHASE + "]");
                    if (link == null) continue;
                    var id = TRACK.matcher(link.attr(PURCHASE));
                    if (!id.find()) continue;
                    String artist = item.select(".ListItem__artists").text().split("•", 2)[0];
                    add(tracks, source, id.group(1), item.select(".ListItem__title").text(), artist, "", "Qobuz 美国目录");
                    if (tracks.size() >= count) break;
                }
            } else if (source == MusicSource.YTMUSIC) {
                videos(body, tracks, count);
            } else {
                JSONObject data = new JSONObject(body);
                if (source == MusicSource.BILIBILI && data.optInt("code") == -412) throw new SectionUnavailable();
                JSONArray rows;
                if (source == MusicSource.NETEASE && data.optInt("code") == 200) {
                    var result = data.getJSONObject("result");
                    if (result.optInt("songCount", -1) == 0) return tracks;
                    rows = result.getJSONArray("songs");
                } else if (source == MusicSource.APPLE) {
                    rows = data.getJSONArray("results");
                } else if (source == MusicSource.BILIBILI && data.getInt("code") == 0) {
                    var result = data.getJSONObject("data");
                    if (result.optInt("numResults", -1) == 0) return tracks;
                    rows = result.getJSONArray("result");
                    rows = musicVideos(rows);
                } else throw new IOException("备用目录暂不可用");
                for (int i = 0; i < rows.length() && tracks.size() < count; i++) {
                    var row = rows.optJSONObject(i);
                    if (row == null) continue;
                    if (source == MusicSource.NETEASE) {
                        List<String> names = new ArrayList<>();
                        var artists = row.optJSONArray("artists");
                        for (int j = 0; artists != null && j < artists.length(); j++) {
                            var artist = artists.optJSONObject(j);
                            if (artist != null) names.add(artist.optString("name"));
                        }
                        add(tracks, source, row.optString("id"), row.optString("name"), String.join(" / ", names),
                                MusicApi.access(source, row), "网易云目录");
                    } else if (source == MusicSource.APPLE) {
                        add(tracks, source, row.optString("trackId"), row.optString("trackName"),
                                row.optString("artistName"), "", "Apple 香港目录");
                    } else {
                        add(tracks, source, row.optString("bvid"), Jsoup.parse(row.optString("title")).text(),
                                row.optString("author"), row.optInt("is_pay") == 0 ? "" : "付费", "B站音乐视频");
                    }
                }
            }
        } catch (JSONException error) {
            throw new IOException("备用目录格式异常", error);
        }
        return tracks;
    }

    private static JSONArray musicVideos(JSONArray rows) {
        JSONArray grouped = new JSONArray();
        boolean combined = false;
        for (int i = 0; i < rows.length(); i++) {
            var group = rows.optJSONObject(i);
            if (group == null || !group.has("result_type")) continue;
            combined = true;
            if (!"video".equals(group.optString("result_type"))) continue;
            var videos = group.optJSONArray("data");
            for (int j = 0; videos != null && j < videos.length(); j++) {
                var video = videos.optJSONObject(j);
                if (video != null && MUSIC_SECTIONS.contains(video.optString("typename"))) grouped.put(video);
            }
        }
        return combined ? grouped : rows;
    }

    private static void videos(String body, List<MusicApi.Track> tracks, int count) throws JSONException, IOException {
        String marker = "var ytInitialData = ";
        int start = body.indexOf(marker);
        int end = body.indexOf("</script>", start);
        if (start < 0 || end < start + marker.length()) throw new IOException("YouTube 视频目录暂不可用");
        var data = new JSONObject(body.substring(start + marker.length(), end).trim().replaceFirst(";$", ""));
        var sections = data.getJSONObject("contents").getJSONObject("twoColumnSearchResultsRenderer")
                .getJSONObject("primaryContents").getJSONObject("sectionListRenderer").getJSONArray("contents");
        for (int i = 0; i < sections.length() && tracks.size() < count; i++) {
            var section = sections.getJSONObject(i).optJSONObject("itemSectionRenderer");
            if (section == null) continue;
            var rows = section.getJSONArray("contents");
            for (int j = 0; j < rows.length() && tracks.size() < count; j++) {
                var video = rows.getJSONObject(j).optJSONObject("videoRenderer");
                if (video == null) continue;
                add(tracks, MusicSource.YTMUSIC, video.optString("videoId"), firstText(video, "title"),
                        firstText(video, "ownerText"), "", "YouTube 视频");
            }
        }
    }

    private static String firstText(JSONObject row, String field) {
        var value = row.optJSONObject(field);
        var runs = value == null ? null : value.optJSONArray("runs");
        var first = runs == null ? null : runs.optJSONObject(0);
        return first == null ? "" : first.optString("text");
    }

    private static void add(List<MusicApi.Track> tracks, MusicSource source, String id, String title,
                            String artist, String access, String catalog) {
        if (id.trim().isEmpty() || "null".equals(id) || title.trim().isEmpty()) return;
        tracks.add(new MusicApi.Track(source, id, id, id, title.trim(), artist.trim(), "", access, catalog));
    }
}
