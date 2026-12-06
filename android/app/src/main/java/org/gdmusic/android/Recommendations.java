package org.gdmusic.android;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class Recommendations {
    record Flavor(String title, String subtitle, String query, int startColor, int endColor, int accentColor) {}

    static final List<Flavor> FLAVORS = Collections.unmodifiableList(Arrays.asList(
            new Flavor("华语流行", "热歌精选", "华语流行", 0xFF21173E, 0xFF131020, 0xFFC4B5FD),
            new Flavor("欧美热歌", "Billboard 风向", "top hits", 0xFF1B173A, 0xFF11101F, 0xFFA5B4FC),
            new Flavor("粤语经典", "黄金年代", "粤语经典老歌", 0xFF261740, 0xFF141022, 0xFFD8B4FE),
            new Flavor("日系治愈", "City Pop", "日系治愈", 0xFF2A1638, 0xFF151020, 0xFFF0ABFC),
            new Flavor("民谣时光", "吉他与人声", "民谣", 0xFF1E1535, 0xFF12101E, 0xFFB8A9FF),
            new Flavor("中文说唱", "Underground", "中文说唱", 0xFF2B1531, 0xFF16101E, 0xFFF472B6),
            new Flavor("电子律动", "深夜节拍", "electronic dance", 0xFF171A3C, 0xFF101122, 0xFF93A5FF),
            new Flavor("影视原声", "故事的声音", "电影原声", 0xFF23183C, 0xFF131020, 0xFFC084FC)
    ));
}
