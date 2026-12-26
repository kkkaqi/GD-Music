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
    // 已有收藏和下载仍通过原音源 ID 定位。
    TENCENT("tencent", "QQ 音乐"),
    KUWO("kuwo", "酷我"),
    JOOX("joox", "JOOX");

    static final java.util.List<MusicSource> ACTIVE = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList(NETEASE, KUGOU, MIGU, STREETVOICE, AUDIUS, TIDAL, QOBUZ, BILIBILI, APPLE, YTMUSIC, EMBEAT));

    boolean direct() {
        return this == KUGOU || this == MIGU || this == STREETVOICE || this == AUDIUS;
    }

    boolean streamOnly() {
        return this == EMBEAT || this == STREETVOICE || this == AUDIUS;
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
