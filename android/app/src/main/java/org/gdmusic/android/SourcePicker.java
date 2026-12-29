package org.gdmusic.android;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class SourcePicker {
    private final MainActivity host;
    SourcePicker(MainActivity host) { this.host = host; }

    void select(MusicSource source, Consumer<MusicSource> selected) {
        MusicSource[] sources = MusicSource.ONLINE.toArray(new MusicSource[0]);
        String[] labels = new String[sources.length + 1];
        String[] subtitles = new String[labels.length];
        for (int i = 0; i < sources.length; i++) {
            labels[i] = sources[i].label;
            subtitles[i] = sourceSummary(sources[i]);
        }
        labels[sources.length] = "自动换源顺序";
        host.showOptionSheet("选择音源", labels, subtitles, MusicSource.ONLINE.indexOf(source), index -> {
            if (index == sources.length) { editSourceOrder(); return; }
            if (source == sources[index]) return;
            var next = sources[index];
            host.getPreferences(0).edit().putString("musicSource", next.id).apply();
            selected.accept(next);
        });
    }

    private String sourceSummary(MusicSource item) {
        var health = MusicApi.INSTANCE.health;
        return "搜索 " + health.label(item, false) + "  ·  播放 " + health.label(item, true);
    }

    void editSourceOrder() {
        var candidates = MusicApi.INSTANCE.health.all();
        String[] names = new String[candidates.size() + 1];
        String[] subtitles = new String[names.length];
        names[0] = "智能排序";
        subtitles[0] = "优先选近期播放成功、响应快的音源";
        for (int i = 0; i < candidates.size(); i++) {
            names[i + 1] = (i + 1) + "   " + candidates.get(i).label;
            subtitles[i + 1] = sourceSummary(candidates.get(i));
        }
        boolean smart = MusicSettings.text(host.getPreferences(0), "sourceOrder", "").isEmpty();
        host.showOptionSheet("自动换源 · 点选调整顺序", names, subtitles, smart ? 0 : -1, index -> {
            if (index == 0) { saveSourceOrder(""); return; }
            int from = index - 1;
            String[] positions = new String[candidates.size()];
            for (int i = 0; i < positions.length; i++) positions[i] = "第 " + (i + 1) + " 位";
            host.showOptionSheet("移动 " + candidates.get(from).label, positions, null, from, target -> {
                candidates.add(target, candidates.remove(from));
                List<String> ids = new ArrayList<>();
                for (var candidate : candidates) ids.add(candidate.id);
                saveSourceOrder(String.join(",", ids));
                editSourceOrder();
            });
        });
    }

    private void saveSourceOrder(String ids) {
        host.getPreferences(0).edit().putString("sourceOrder", ids).apply();
        MusicApi.INSTANCE.health.setOrder(ids);
    }
}
