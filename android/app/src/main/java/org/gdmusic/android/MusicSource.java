package org.gdmusic.android;

enum MusicSource {
    NETEASE("netease", "网易云"),
    KUGOU("kugou", "酷狗音乐"),
    MIGU("migu", "咪咕音乐"),
    STREETVOICE("streetvoice", "街声"),
    AUDIUS("audius", "Audius"),
    TIDAL("tidal", "TIDAL"),
    QOBUZ("qobuz", "Qobuz"),
    BILIBILI("bilibili", "哔哩哔哩"),
    APPLE("apple", "Apple Music"),
    YTMUSIC("ytmusic", "YouTube Music"),
    EMBEAT("embeat", "Embeat"),
    JOOX("joox", "JOOX"),
    // 已有收藏和下载仍通过原音源 ID 定位。
    TENCENT("tencent", "QQ 音乐"),
    KUWO("kuwo", "酷我"),
    LOCAL("local", "本地音乐");

    static final java.util.List<MusicSource> ACTIVE = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList(NETEASE, KUGOU, MIGU, STREETVOICE, AUDIUS, TIDAL, QOBUZ, BILIBILI, APPLE, YTMUSIC, EMBEAT));

    // 搜索和播放恢复 JOOX，收藏下载仍使用原来的 ACTIVE 集合判断换源。
    static final java.util.List<MusicSource> ONLINE;
    static {
        var choices = new java.util.ArrayList<>(ACTIVE);
        choices.add(choices.indexOf(MIGU) + 1, JOOX);
        ONLINE = java.util.Collections.unmodifiableList(choices);
    }

    boolean publicApi() {
        return this == NETEASE || this == JOOX || this == BILIBILI;
    }

    java.util.List<MusicSource> searchBackups() {
        return this == TIDAL || this == QOBUZ ? java.util.Arrays.asList(JOOX, KUGOU, MIGU)
                : java.util.Arrays.asList(MIGU, KUGOU, JOOX);
    }

    java.util.List<MusicSource> playbackBackups() {
        if (this == LOCAL) return java.util.Collections.emptyList();
        if (direct() || publicApi()) return ONLINE;
        var choices = new java.util.ArrayList<>(ONLINE);
        var preferred = java.util.Arrays.asList(KUGOU, MIGU, NETEASE, JOOX, BILIBILI);
        choices.removeAll(preferred);
        choices.addAll(0, preferred);
        return choices;
    }

    boolean direct() {
        return this == KUGOU || this == MIGU || this == STREETVOICE || this == AUDIUS;
    }

    boolean streamOnly() {
        return this == LOCAL || this == EMBEAT || this == STREETVOICE || this == AUDIUS;
    }

    final String id;
    final String label;

    MusicSource(String id, String label) {
        this.id = id;
        this.label = label;
    }

    static MusicSource fromId(String id, MusicSource fallback) {
        for (MusicSource source : values()) {
            if (source.id.equals(id)) return source;
        }
        return fallback;
    }
}
