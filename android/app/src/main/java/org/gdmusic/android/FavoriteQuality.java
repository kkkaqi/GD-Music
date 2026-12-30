package org.gdmusic.android;

import java.io.IOException;
import java.util.function.Predicate;

final class FavoriteQuality {
    private static final Quality[] DESCENDING = {
            Quality.HI_RES, Quality.LOSSLESS, Quality.PREMIUM, Quality.HIGHER, Quality.STANDARD
    };

    interface Attempt { void run(Quality quality) throws IOException; }

    // 仅在该档没有地址时降档。限流、网络中断、权限和文件错误交回原下载任务处理。
    static void download(FavoriteLibrary.Entry entry, Attempt attempt) throws IOException {
        if (!entry.autoDownloadHighest() || entry.track().source().direct()) {
            attempt.run(entry.downloadQuality());
            return;
        }
        for (Quality quality : DESCENDING) {
            try {
                attempt.run(quality);
                return;
            } catch (MusicApi.NoAudio unavailable) {
                if (quality == Quality.STANDARD) throw unavailable;
            }
        }
    }

    static Quality existing(Quality preferred, Predicate<Quality> present) {
        if (present.test(preferred)) return preferred;
        for (Quality quality : DESCENDING) {
            if (quality != preferred && present.test(quality)) return quality;
        }
        return null;
    }
}
