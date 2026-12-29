package org.gdmusic.android;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import java.util.function.Consumer;

final class DiscoveryView {
    private final MainActivity host;
    private final MusicViews views;
    private final List<String> searchHistory = new ArrayList<>();
    private final Runnable surprise;
    private final Runnable secondary;
    private final Consumer<Recommendations.Flavor> flavorSelected;
    private final Consumer<String> search;
    private LinearLayout historySection;
    private LinearLayout historyRow;
    private Button heroSecondaryButton;

    DiscoveryView(MusicViews views, Runnable surprise, Runnable secondary,
                  Consumer<Recommendations.Flavor> flavorSelected, Consumer<String> search) {
        this.host = views.host;
        this.views = views;
        this.surprise = surprise;
        this.secondary = secondary;
        this.flavorSelected = flavorSelected;
        this.search = search;
        loadSearchHistory();
    }

    void setHasFavorites(boolean hasFavorites) {
        heroSecondaryButton.setText(hasFavorites ? "随机播收藏" : "搜索歌曲");
    }

    ScrollView build() {
        ScrollView scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout container = views.column();
        container.setPadding(views.dp(20), views.dp(6), views.dp(20), views.dp(18));

        // Hero card: 桌面端同款「今天想听点什么？」+ 随便听听
        LinearLayout hero = views.column();
        GradientDrawable heroBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{host.getColor(R.color.featured_background), host.getColor(R.color.featured_end)});
        heroBg.setCornerRadius(views.dp(22));
        heroBg.setStroke(views.dp(1), views.borderAccent);
        hero.setBackground(heroBg);
        hero.setPadding(views.dp(20), views.dp(18), views.dp(20), views.dp(18));

        TextView kicker = views.label("GD MUSIC", 10.5f, host.getColor(R.color.featured_ink), true);
        kicker.setLetterSpacing(0.14f);
        kicker.setPadding(views.dp(10), views.dp(3), views.dp(10), views.dp(3));
        kicker.setBackground(views.outlined(0xFF281D4D, views.borderAccent, 999));
        hero.addView(kicker, new LinearLayout.LayoutParams(-2, -2));

        TextView heroTitle = views.label("今天想听点什么？", 22, views.primaryText, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.topMargin = views.dp(10);
        hero.addView(heroTitle, titleParams);

        TextView heroSub = views.label("按当前音源随心搜歌，或挑一个口味开听", 13, views.secondaryText, false);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.topMargin = views.dp(4);
        subParams.bottomMargin = views.dp(16);
        hero.addView(heroSub, subParams);

        LinearLayout heroActions = new LinearLayout(host);
        heroActions.setGravity(Gravity.CENTER_VERTICAL);

        Button surpriseBtn = new Button(host);
        surpriseBtn.setAllCaps(false);
        surpriseBtn.setText("▶  随便听听");
        surpriseBtn.setTextSize(13.5f);
        surpriseBtn.setTextColor(Color.WHITE);
        surpriseBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        surpriseBtn.setPadding(views.dp(18), 0, views.dp(18), 0);
        surpriseBtn.setBackground(views.touchSurface(views.accentGradient(999)));
        surpriseBtn.setElevation(views.dp(3));
        surpriseBtn.setOnClickListener(view -> surprise.run());
        heroActions.addView(surpriseBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(40)));

        heroSecondaryButton = new Button(host);
        heroSecondaryButton.setAllCaps(false);
        heroSecondaryButton.setText("搜索歌曲");
        heroSecondaryButton.setTextSize(13.5f);
        heroSecondaryButton.setTextColor(views.primaryText);
        heroSecondaryButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heroSecondaryButton.setPadding(views.dp(16), 0, views.dp(16), 0);
        heroSecondaryButton.setBackground(views.touchSurface(views.outlined(0xFF1A1530, views.borderAccent, 999)));
        heroSecondaryButton.setOnClickListener(view -> secondary.run());
        LinearLayout.LayoutParams secParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(40));
        secParams.setMarginStart(views.dp(10));
        heroActions.addView(heroSecondaryButton, secParams);

        hero.addView(heroActions);
        container.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        // 最近搜索胶囊条（有记录时展示）
        historySection = views.column();
        LinearLayout historyHead = new LinearLayout(host);
        historyHead.setGravity(Gravity.CENTER_VERTICAL);
        historyHead.setPadding(0, views.dp(18), 0, views.dp(8));
        historyHead.addView(views.label("最近搜索", 15.5f, views.primaryText, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button clearHistoryBtn = views.textButton("清空", 12.5f);
        clearHistoryBtn.setTextColor(views.secondaryText);
        clearHistoryBtn.setPadding(views.dp(8), 0, views.dp(8), 0);
        clearHistoryBtn.setOnClickListener(view -> clearSearchHistory());
        historyHead.addView(clearHistoryBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(28)));
        historySection.addView(historyHead);

        HorizontalScrollView historyScroll = new HorizontalScrollView(host);
        historyScroll.setHorizontalScrollBarEnabled(false);
        historyRow = new LinearLayout(host);
        historyRow.setGravity(Gravity.CENTER_VERTICAL);
        historyScroll.addView(historyRow, new FrameLayout.LayoutParams(-2, -2));
        historySection.addView(historyScroll, new LinearLayout.LayoutParams(-1, -2));
        container.addView(historySection, new LinearLayout.LayoutParams(-1, -2));

        // 为你推荐：2 列柔和渐变口味卡片网格
        LinearLayout flavorHead = new LinearLayout(host);
        flavorHead.setGravity(Gravity.CENTER_VERTICAL);
        flavorHead.setPadding(0, views.dp(20), 0, views.dp(10));
        flavorHead.addView(views.label("为你推荐", 17, views.primaryText, true), new LinearLayout.LayoutParams(0, -2, 1));
        flavorHead.addView(views.label("点选按当前音源搜歌", 12, views.secondaryText, false), new LinearLayout.LayoutParams(-2, -2));
        container.addView(flavorHead);

        var flavors = Recommendations.FLAVORS;
        for (int i = 0; i < flavors.size(); i += 2) {
            LinearLayout pair = new LinearLayout(host);
            pair.addView(buildFlavorCard(flavors.get(i)), new LinearLayout.LayoutParams(0, views.dp(86), 1));
            View gap = new View(host);
            pair.addView(gap, new LinearLayout.LayoutParams(views.dp(10), 1));
            if (i + 1 < flavors.size()) {
                pair.addView(buildFlavorCard(flavors.get(i + 1)), new LinearLayout.LayoutParams(0, views.dp(86), 1));
            } else {
                pair.addView(new View(host), new LinearLayout.LayoutParams(0, views.dp(86), 1));
            }
            LinearLayout.LayoutParams pairParams = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) pairParams.topMargin = views.dp(10);
            container.addView(pair, pairParams);
        }

        scroll.addView(container, new FrameLayout.LayoutParams(-1, -2));
        refreshHistoryChips();
        return scroll;
    }

    private FrameLayout buildFlavorCard(Recommendations.Flavor flavor) {
        FrameLayout card = new FrameLayout(host);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{flavor.startColor(), flavor.endColor()});
        bg.setCornerRadius(views.dp(16));
        int stroke = (flavor.accentColor() & 0x00FFFFFF) | 0x33000000;
        bg.setStroke(views.dp(1), stroke);
        card.setBackground(views.touchSurface(bg));
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(flavor.title() + "，" + flavor.subtitle());

        LinearLayout texts = views.column();
        texts.setPadding(views.dp(14), views.dp(14), views.dp(40), views.dp(12));
        TextView titleView = views.label(flavor.title(), 16, views.primaryText, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleView);
        TextView subView = views.label(flavor.subtitle(), 12, flavor.accentColor(), false);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.topMargin = views.dp(4);
        texts.addView(subView, subParams);
        card.addView(texts, new FrameLayout.LayoutParams(-1, -1));

        ImageView playBadge = new ImageView(host);
        playBadge.setImageResource(R.drawable.media_play);
        playBadge.setImageTintList(ColorStateList.valueOf(flavor.accentColor()));
        playBadge.setBackground(views.shaped(0x24C4B5FD, 999));
        playBadge.setPadding(views.dp(7), views.dp(6), views.dp(5), views.dp(6));
        playBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(views.dp(28), views.dp(28), Gravity.BOTTOM | Gravity.END);
        badgeParams.setMargins(views.dp(10), views.dp(10), views.dp(12), views.dp(12));
        card.addView(playBadge, badgeParams);

        card.setOnClickListener(view -> flavorSelected.accept(flavor));
        return card;
    }

    private void loadSearchHistory() {
        searchHistory.clear();
        String raw = host.getPreferences(0).getString("searchHistory", "");
        if (raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length() && searchHistory.size() < 10; i++) {
                String item = array.optString(i, "").trim();
                if (!item.isEmpty() && !searchHistory.contains(item)) searchHistory.add(item);
            }
        } catch (org.json.JSONException invalid) {
            android.util.Log.w("GDMusicSearch", "搜索记录损坏，跳过加载");
        }
    }

    private void saveSearchHistory() {
        JSONArray array = new JSONArray();
        for (String item : searchHistory) array.put(item);
        host.getPreferences(0).edit().putString("searchHistory", array.toString()).apply();
    }

    void recordSearchHistory(String query) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) return;
        searchHistory.remove(trimmed);
        searchHistory.add(0, trimmed);
        while (searchHistory.size() > 10) searchHistory.remove(searchHistory.size() - 1);
        saveSearchHistory();
        refreshHistoryChips();
    }

    private void clearSearchHistory() {
        searchHistory.clear();
        saveSearchHistory();
        refreshHistoryChips();
    }

    private void refreshHistoryChips() {
        if (historySection == null || historyRow == null) return;
        historyRow.removeAllViews();
        historySection.setVisibility(searchHistory.isEmpty() ? View.GONE : View.VISIBLE);
        for (int i = 0; i < searchHistory.size(); i++) {
            String term = searchHistory.get(i);
            Button chip = new Button(host);
            chip.setAllCaps(false);
            chip.setText(term);
            chip.setTextSize(13f);
            chip.setTextColor(views.primaryText);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(views.dp(160));
            chip.setPadding(views.dp(14), 0, views.dp(14), 0);
            chip.setBackground(views.touchSurface(views.outlined(views.panelColor, views.borderSubtle, 999)));
            chip.setOnClickListener(view -> search.accept(term));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(34));
            if (i + 1 < searchHistory.size()) params.setMarginEnd(views.dp(8));
            historyRow.addView(chip, params);
        }
    }
}
