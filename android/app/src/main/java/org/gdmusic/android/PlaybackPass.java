package org.gdmusic.android;

import java.util.HashSet;
import java.util.Set;

/** 限制自动跳过的范围，手动选择和成功播放后重新开始。 */
final class PlaybackPass {
    private final Set<String> failed = new HashSet<>();

    boolean advance(String failedId, String nextId) {
        failed.add(failedId);
        return nextId != null && !failed.contains(nextId);
    }

    void reset() { failed.clear(); }
}
