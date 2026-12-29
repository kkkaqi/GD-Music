package org.gdmusic.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.google.common.util.concurrent.ListenableFuture;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.json.JSONArray;

public final class MainActivity extends Activity {
    private int pageColor;
    private int panelColor;
    private int controlColor;
    private int primaryText;
    private int secondaryText;
    private int accentPrimary;
    private int accentSecondary;
    private int accentLight;
    private int accentSoft;
    private int heartActive;
    private int borderSubtle;
    private int borderAccent;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BlockingQueue<Runnable> searchQueue = new LinkedBlockingQueue<>();
    private final ThreadPoolExecutor searchExecutor =
            new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, searchQueue);
    private Future<?> searchTask;
    private int searchGeneration;
    private String lastQuery = "";
    private MusicSource source = MusicSource.NETEASE;
    private Quality quality = Quality.STANDARD;
    private List<MusicApi.Track> results = Collections.emptyList();
    private List<MusicApi.Track> visibleTracks = Collections.emptyList();
    private boolean showingFavorites;
    private String playingTrackKey = "";
    private String searchMessage = "搜索歌曲或歌手开始播放";
    private final Map<String, WorkInfo> downloads = new HashMap<>();
    private final ArtworkLoader artwork = new ArtworkLoader();
    private final ExecutorService lyricExecutor = Executors.newSingleThreadExecutor();
    private final List<String> searchHistory = new ArrayList<>();
    private final Random random = new Random();
    private String artworkKey = "";
    private Future<?> artworkTask;
    private String lyricTrackKey = "";
    private Future<?> lyricTask;
    private List<Lyrics.Line> detailLyrics = Collections.emptyList();
    private int activeLyricIndex = -1;
    private long resumeLyricFollowAt;
    private int detailTopColor = 0xFF1A1233;
    private int detailBottomColor = 0xFF0A090F;
    private LiveData<List<WorkInfo>> downloadWork;
    private final Observer<List<WorkInfo>> downloadObserver = this::updateDownloads;

    private ListenableFuture<MediaController> connection;
    private MediaController player;
    private FrameLayout rootLayout;
    private EditText search;
    private Button sourceButton;
    private Button searchTab;
    private Button favoriteTab;
    private LinearLayout tabBar;
    private View tabDivider;
    private ImageView brandLogo;
    private TextView brand;
    private LinearLayout searchForm;
    private Switch deleteOnUnlike;
    private LinearLayout statusRow;
    private TextView searchStatus;
    private Button clearSearchButton;
    private ScrollView discoverView;
    private LinearLayout historySection;
    private LinearLayout historyRow;
    private Button heroSecondaryButton;
    private ListView list;
    private TextView title;
    private TextView detail;
    private TextView elapsed;
    private TextView total;
    private LinearLayout libraryPage;
    private LinearLayout stagePage;
    private LinearLayout playerPage;
    private TextView stageSourceLabel;
    private ImageView stageCover;
    private LinearLayout stageEmptyCard;
    private TextView stageLyricCurrent;
    private TextView stageLyricNext;
    private TextView stageTitle;
    private TextView stageArtist;
    private Button stageQualityButton;
    private ImageButton stageHeart;
    private ImageButton stagePrev;
    private ImageButton stageNext;
    private ImageButton stagePlay;
    private SeekBar stageSeek;
    private TextView stageElapsed;
    private TextView stageTotal;
    private ListView detailLyricsList;
    private TextView detailLyricsMessage;
    private LinearLayout miniPlayer;
    private LinearLayout miniTrack;
    private ImageView miniCover;
    private ImageView playerCover;
    private TextView miniTitle;
    private TextView miniDetail;
    private ImageButton miniPlay;
    private ImageButton miniHeart;
    private ImageButton miniQueue;
    private ProgressBar miniProgress;
    private Button qualityButton;
    private ImageButton heart;
    private SeekBar seek;
    private ImageButton previous;
    private ImageButton play;
    private ImageButton next;
    private boolean dragging;
    private android.window.OnBackInvokedCallback closePlayer;

    private final Runnable refreshProgress = new Runnable() {
        @Override public void run() {
            updateProgress();
            main.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        pageColor = getColor(R.color.page_background);
        panelColor = getColor(R.color.panel_background);
        controlColor = getColor(R.color.control_background);
        primaryText = getColor(R.color.primary_text);
        secondaryText = getColor(R.color.secondary_text);
        accentPrimary = getColor(R.color.accent_primary);
        accentSecondary = getColor(R.color.accent_secondary);
        accentLight = getColor(R.color.accent_light);
        accentSoft = getColor(R.color.accent_soft);
        heartActive = getColor(R.color.heart_active);
        borderSubtle = getColor(R.color.border_subtle);
        borderAccent = getColor(R.color.border_accent);
        source = MusicSource.fromId(getPreferences(MODE_PRIVATE).getString("musicSource", ""),
                MusicSource.NETEASE);
        if (!MusicSource.ONLINE.contains(source)) source = MusicSource.KUGOU;
        quality = Quality.fromCode(getPreferences(MODE_PRIVATE).getString("quality", ""));
        loadSearchHistory();
        buildScreen();
        connectPlayer();
        downloadWork = WorkManager.getInstance(this).getWorkInfosByTagLiveData(FavoriteLibrary.WORK_TAG);
        var savedFavorites = FavoriteLibrary.list(this);
        for (var favorite : savedFavorites) {
            FavoriteLibrary.enqueue(this, favorite.track(), favorite.quality());
        }
        lyricExecutor.execute(() -> {
            for (var favorite : savedFavorites) {
                if (Thread.currentThread().isInterrupted()) return;
                var track = favorite.track();
                AudioFiles.organize(getApplicationContext(), FavoriteLibrary.key(track.source(), track.id()),
                        favorite.quality(), track);
            }
        });
        if (saved != null) {
            String query = saved.getString("query", "");
            search.setText(saved.getString("input", query));
            if (!query.isEmpty()) searchFor(query, false);
            if (saved.getBoolean("lyricsPage")) showLyricsPage(true);
            else if (saved.getBoolean("libraryPage")) showLibraryPage(saved.getBoolean("favorites"));
            else showStagePage();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        main.post(refreshProgress);
        downloadWork.observeForever(downloadObserver);
    }

    @Override protected void onStop() {
        main.removeCallbacks(refreshProgress);
        downloadWork.removeObserver(downloadObserver);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("query", lastQuery);
        out.putString("input", search.getText().toString());
        out.putBoolean("favorites", showingFavorites);
        out.putBoolean("libraryPage", libraryPage.getVisibility() == View.VISIBLE);
        out.putBoolean("lyricsPage", playerPage.getVisibility() == View.VISIBLE);
    }

    @Override protected void onDestroy() {
        searchExecutor.shutdownNow();
        lyricExecutor.shutdownNow();
        artwork.close();
        unregisterBackCallback();
        if (connection != null) MediaController.releaseFuture(connection);
        super.onDestroy();
    }

    private void buildScreen() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(pageColor);
        rootLayout.setFocusable(true);
        rootLayout.setFocusableInTouchMode(true);
        rootLayout.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                int bottom = Math.max(bars.bottom, imeBottom);
                view.setPadding(bars.left, 0, bars.right, bottom);
                if (stagePage != null) stagePage.setPadding(0, bars.top, 0, 0);
                if (libraryPage != null) libraryPage.setPadding(0, bars.top, 0, 0);
                if (playerPage != null) playerPage.setPadding(0, bars.top, 0, 0);
                boolean imeVisible = imeBottom > bars.bottom;
                if (tabBar != null) tabBar.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
                if (tabDivider != null) tabDivider.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
            }
            return insets;
        });
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        setContentView(rootLayout);
        rootLayout.requestFocus();
        stagePage = column();
        rootLayout.addView(stagePage, new FrameLayout.LayoutParams(-1, -1));
        libraryPage = column();
        libraryPage.setBackgroundColor(pageColor);
        libraryPage.setVisibility(View.GONE);
        rootLayout.addView(libraryPage, new FrameLayout.LayoutParams(-1, -1));
        playerPage = column();
        playerPage.setVisibility(View.GONE);
        applyDetailBackdrop(null);
        rootLayout.addView(playerPage, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(12), dp(20), dp(10));
        brandLogo = new ImageView(this);
        brandLogo.setImageResource(R.drawable.brand_icon);
        brandLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        brandLogo.setBackground(shaped(0xFF180F2B, 8));
        brandLogo.setClipToOutline(true);
        brandLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(dp(28), dp(28));
        logoParams.setMarginEnd(dp(10));
        header.addView(brandLogo, logoParams);
        brand = label("GD Music", 22, primaryText, true);
        header.addView(brand, new LinearLayout.LayoutParams(-2, -2));
        View spacer = new View(this);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        sourceButton = new Button(this);
        sourceButton.setAllCaps(false);
        sourceButton.setTextColor(accentLight);
        sourceButton.setTextSize(13f);
        sourceButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        sourceButton.setSingleLine(true);
        sourceButton.setEllipsize(TextUtils.TruncateAt.END);
        sourceButton.setMinWidth(dp(86));
        sourceButton.setMaxWidth(dp(164));
        sourceButton.setPadding(dp(14), 0, dp(14), 0);
        sourceButton.setBackground(touchSurface(outlined(panelColor, borderSubtle, 20)));
        sourceButton.setOnClickListener(view -> selectSource());
        header.addView(sourceButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
        updateSourceButton();
        libraryPage.addView(header);

        deleteOnUnlike = new Switch(this);
        deleteOnUnlike.setText("取消喜欢时自动删除本地音频");
        deleteOnUnlike.setTextSize(14);
        deleteOnUnlike.setTextColor(primaryText);
        deleteOnUnlike.setPadding(dp(20), 0, dp(20), 0);
        deleteOnUnlike.setMinHeight(dp(48));
        deleteOnUnlike.setSwitchPadding(dp(12));
        deleteOnUnlike.setChecked(getPreferences(MODE_PRIVATE).getBoolean("deleteOnUnlike", false));
        deleteOnUnlike.setOnCheckedChangeListener((button, enabled) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean("deleteOnUnlike", enabled).apply());
        libraryPage.addView(deleteOnUnlike, new LinearLayout.LayoutParams(-1, -2));

        tabBar = new LinearLayout(this);
        tabBar.setBackgroundColor(pageColor);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setPadding(dp(16), dp(4), dp(16), dp(4));
        searchTab = navigationButton("发现", R.drawable.nav_home);
        searchTab.setOnClickListener(view -> {
            if (!showingFavorites && !lastQuery.isEmpty()) clearSearch();
            showLibraryPage(false);
        });
        Button stageTab = navigationButton("播放", R.drawable.nav_disc);
        stageTab.setTextColor(secondaryText);
        stageTab.setCompoundDrawableTintList(ColorStateList.valueOf(secondaryText));
        stageTab.setOnClickListener(view -> showStagePage());
        favoriteTab = navigationButton("我的", R.drawable.nav_person);
        favoriteTab.setOnClickListener(view -> showLibraryPage(true));
        tabBar.addView(searchTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabBar.addView(stageTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabBar.addView(favoriteTab, new LinearLayout.LayoutParams(0, dp(48), 1));

        LinearLayout form = new LinearLayout(this);
        searchForm = form;
        form.setGravity(Gravity.CENTER_VERTICAL);
        form.setPadding(dp(20), 0, dp(20), dp(8));
        search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(15.5f);
        search.setTextColor(primaryText);
        search.setHintTextColor(secondaryText);
        search.setHint("搜索歌曲或歌手");
        search.setContentDescription("搜索歌曲或歌手");
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(dp(14), 0, dp(12), 0);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.search_glyph, 0, 0, 0);
        search.setCompoundDrawableTintList(ColorStateList.valueOf(secondaryText));
        search.setCompoundDrawablePadding(dp(8));
        search.setBackground(outlined(panelColor, borderSubtle, 24));
        form.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1));
        Button searchButton = new Button(this);
        searchButton.setText("搜索");
        searchButton.setTextColor(Color.WHITE);
        searchButton.setTextSize(14.5f);
        searchButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        searchButton.setBackground(touchSurface(accentGradient(24)));
        searchButton.setElevation(dp(2));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(dp(74), dp(46));
        searchParams.leftMargin = dp(8);
        form.addView(searchButton, searchParams);
        libraryPage.addView(form);
        searchButton.setOnClickListener(view -> submitSearch());
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            submitSearch();
            return true;
        });

        statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(20), dp(10), dp(16), dp(6));
        searchStatus = label("", 18, primaryText, true);
        searchStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        searchStatus.setSingleLine(true);
        searchStatus.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(searchStatus, new LinearLayout.LayoutParams(0, -2, 1));
        clearSearchButton = textButton("返回发现", 12.5f);
        clearSearchButton.setTextColor(accentLight);
        clearSearchButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        clearSearchButton.setPadding(dp(12), 0, dp(12), 0);
        clearSearchButton.setBackground(touchSurface(outlined(accentSoft, borderAccent, 18)));
        clearSearchButton.setOnClickListener(view -> clearSearch());
        clearSearchButton.setVisibility(View.GONE);
        statusRow.addView(clearSearchButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        libraryPage.addView(statusRow);

        discoverView = buildDiscoverView();
        libraryPage.addView(discoverView, new LinearLayout.LayoutParams(-1, 0, 1));

        list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(dp(4));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setClipToPadding(false);
        list.setPadding(dp(14), dp(2), dp(14), dp(10));
        list.setOnItemClickListener((parent, view, position, id) -> playResults(position));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            showSongActions(visibleTracks.get(position));
            return true;
        });
        libraryPage.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        libraryPage.addView(buildMiniPlayer());
        tabDivider = new View(this);
        tabDivider.setBackgroundColor(borderSubtle);
        libraryPage.addView(tabDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        libraryPage.addView(tabBar);

        buildStagePage();
        buildMusicDetailPage();
        applyDetailBackdrop(null);
        showLibrary(false);
        showStagePage();
        updateSourceButton();
        updatePlayer();
    }

    private LinearLayout buildMiniPlayer() {
        miniPlayer = column();
        var tray = shaped(panelColor, 0);
        float radius = dp(20);
        tray.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        miniPlayer.setBackground(tray);
        miniPlayer.setClipToOutline(true);
        miniPlayer.setElevation(dp(6));
        miniProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setMax(1000);
        miniProgress.setProgressTintList(ColorStateList.valueOf(accentPrimary));
        miniProgress.setProgressBackgroundTintList(ColorStateList.valueOf(accentSoft));
        miniProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        miniPlayer.addView(miniProgress, new LinearLayout.LayoutParams(-1, dp(2)));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(5), dp(10), dp(5));
        miniTrack = new LinearLayout(this);
        miniTrack.setGravity(Gravity.CENTER_VERTICAL);
        miniTrack.setOnClickListener(view -> showStagePage());
        miniTrack.setFocusable(true);
        miniTrack.setMinimumHeight(dp(52));
        miniTrack.setBackground(touchSurface(12));
        miniCover = new ImageView(this);
        miniCover.setTag(8);
        setArtwork(miniCover, null, 10);
        miniTrack.addView(miniCover, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout names = column();
        names.setGravity(Gravity.CENTER_VERTICAL);
        names.setPadding(dp(11), 0, dp(5), 0);
        miniTitle = label("", 15, primaryText, true);
        miniDetail = label("", 12, secondaryText, false);
        for (TextView name : new TextView[]{miniTitle, miniDetail}) {
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            names.addView(name);
        }
        miniTrack.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(miniTrack, new LinearLayout.LayoutParams(0, -2, 1));
        miniHeart = iconButton(R.drawable.heart_off, "加入我的喜欢");
        miniHeart.setOnClickListener(view -> likeCurrent());
        miniPlay = iconButton(R.drawable.media_play, "播放");
        miniPlay.setOnClickListener(view -> togglePlayback());
        miniQueue = iconButton(R.drawable.media_queue, "播放队列");
        miniQueue.setOnClickListener(view -> showQueue());
        for (ImageButton action : new ImageButton[]{miniHeart, miniPlay, miniQueue}) {
            row.addView(action, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        miniPlayer.addView(row);
        return miniPlayer;
    }

    private void buildStagePage() {
        // 一级页面顶栏（全局黑紫风格）：左侧「≡ 当前音源」，右侧「🔍 搜索」
        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(20), dp(12), dp(20), dp(8));

        LinearLayout sourceTrigger = new LinearLayout(this);
        sourceTrigger.setGravity(Gravity.CENTER_VERTICAL);
        sourceTrigger.setPadding(dp(12), dp(8), dp(14), dp(8));
        sourceTrigger.setBackground(touchSurface(outlined(panelColor, borderSubtle, 20)));
        sourceTrigger.setClickable(true);
        sourceTrigger.setFocusable(true);
        sourceTrigger.setOnClickListener(view -> selectSource());
        ImageView menuIcon = new ImageView(this);
        menuIcon.setImageResource(R.drawable.nav_menu);
        menuIcon.setImageTintList(ColorStateList.valueOf(accentLight));
        menuIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(dp(18), dp(18));
        menuParams.setMarginEnd(dp(8));
        sourceTrigger.addView(menuIcon, menuParams);
        stageSourceLabel = label(source.label, 14.5f, primaryText, true);
        sourceTrigger.addView(stageSourceLabel);
        topBar.addView(sourceTrigger, new LinearLayout.LayoutParams(-2, dp(40)));

        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        ImageButton searchBtn = new ImageButton(this);
        searchBtn.setImageResource(R.drawable.search_glyph);
        searchBtn.setContentDescription("搜索音乐");
        searchBtn.setImageTintList(ColorStateList.valueOf(primaryText));
        searchBtn.setBackground(touchSurface(outlined(panelColor, borderSubtle, 999)));
        searchBtn.setOnClickListener(view -> {
            showLibraryPage(false);
            search.post(() -> {
                search.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            });
        });
        topBar.addView(searchBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        stagePage.addView(topBar);

        // 中央大封面卡片区（黑紫星云渐变引导卡）
        FrameLayout coverArea = new FrameLayout(this);
        coverArea.setPadding(dp(24), dp(6), dp(24), dp(10));

        stageCover = new ImageView(this);
        stageCover.setTag(24);
        stageCover.setContentDescription("歌曲封面，点击进入全屏歌词");
        stageCover.setBackground(outlined(panelColor, borderSubtle, 24));
        stageCover.setClipToOutline(true);
        stageCover.setElevation(dp(10));
        stageCover.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) showLyricsPage(true);
            else surprisePlay();
        });
        setArtwork(stageCover, null, 44);
        coverArea.addView(stageCover, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));

        stageEmptyCard = column();
        stageEmptyCard.setGravity(Gravity.CENTER);
        stageEmptyCard.setPadding(dp(24), dp(24), dp(24), dp(24));
        GradientDrawable emptyBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{getColor(R.color.featured_background), getColor(R.color.featured_end)});
        emptyBg.setCornerRadius(dp(24));
        emptyBg.setStroke(dp(1), borderAccent);
        stageEmptyCard.setBackground(emptyBg);
        stageEmptyCard.setElevation(dp(4));

        ImageView emptyLogo = new ImageView(this);
        emptyLogo.setImageResource(R.drawable.brand_icon);
        emptyLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        emptyLogo.setBackground(shaped(0xFF180F2B, 16));
        emptyLogo.setClipToOutline(true);
        emptyLogo.setElevation(dp(4));
        emptyLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stageEmptyCard.addView(emptyLogo, new LinearLayout.LayoutParams(dp(60), dp(60)));
        TextView emptyHeading = label("今天想听点什么？", 20.5f, primaryText, true);
        LinearLayout.LayoutParams ehParams = new LinearLayout.LayoutParams(-2, -2);
        ehParams.topMargin = dp(16);
        stageEmptyCard.addView(emptyHeading, ehParams);
        TextView emptySub = label("点击随便听听，或进入发现搜歌", 13f, secondaryText, false);
        LinearLayout.LayoutParams esParams = new LinearLayout.LayoutParams(-2, -2);
        esParams.topMargin = dp(6);
        esParams.bottomMargin = dp(20);
        stageEmptyCard.addView(emptySub, esParams);
        Button emptyPlay = new Button(this);
        emptyPlay.setAllCaps(false);
        emptyPlay.setText("▶  随便听听");
        emptyPlay.setTextSize(14f);
        emptyPlay.setTextColor(Color.WHITE);
        emptyPlay.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        emptyPlay.setPadding(dp(24), 0, dp(24), 0);
        emptyPlay.setBackground(touchSurface(accentGradient(999)));
        emptyPlay.setElevation(dp(3));
        emptyPlay.setOnClickListener(view -> surprisePlay());
        stageEmptyCard.addView(emptyPlay, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        coverArea.addView(stageEmptyCard, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));

        coverArea.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int side = Math.max(0, Math.min(Math.min(right - left - dp(48), bottom - top - dp(16)), dp(328)));
            for (View card : new View[]{stageCover, stageEmptyCard}) {
                var params = (FrameLayout.LayoutParams) card.getLayoutParams();
                if (params.width != side) {
                    params.width = params.height = side;
                    card.setLayoutParams(params);
                }
            }
        });
        stagePage.addView(coverArea, new LinearLayout.LayoutParams(-1, 0, 1));

        // 2 行实时歌词预览（点击进入二级全屏歌词页）
        LinearLayout lyricsPreview = column();
        lyricsPreview.setPadding(dp(24), dp(8), dp(24), dp(12));
        lyricsPreview.setBackground(touchSurface(14));
        lyricsPreview.setClickable(true);
        lyricsPreview.setFocusable(true);
        lyricsPreview.setContentDescription("点击进入全屏歌词");
        lyricsPreview.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) showLyricsPage(true);
        });
        stageLyricCurrent = label("点击进入全屏歌词", 15.5f, primaryText, true);
        stageLyricCurrent.setSingleLine(true);
        stageLyricCurrent.setEllipsize(TextUtils.TruncateAt.END);
        lyricsPreview.addView(stageLyricCurrent);
        stageLyricNext = label("", 13.5f, secondaryText, false);
        stageLyricNext.setSingleLine(true);
        stageLyricNext.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nextLyParams = new LinearLayout.LayoutParams(-1, -2);
        nextLyParams.topMargin = dp(4);
        lyricsPreview.addView(stageLyricNext, nextLyParams);
        stagePage.addView(lyricsPreview);

        // 歌曲标题 + 紧凑音质胶囊 + 歌手
        LinearLayout songInfo = column();
        songInfo.setPadding(dp(24), dp(2), dp(24), dp(8));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        stageTitle = label("未在播放", 22f, primaryText, true);
        stageTitle.setSingleLine(true);
        stageTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(stageTitle, new LinearLayout.LayoutParams(0, -2, 1));
        stageQualityButton = new Button(this);
        stageQualityButton.setAllCaps(false);
        stageQualityButton.setSingleLine(true);
        stageQualityButton.setMinWidth(0);
        stageQualityButton.setMinimumWidth(0);
        stageQualityButton.setMinHeight(0);
        stageQualityButton.setMinimumHeight(0);
        stageQualityButton.setText(quality.label);
        stageQualityButton.setTextSize(11.5f);
        stageQualityButton.setTextColor(accentLight);
        stageQualityButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        stageQualityButton.setPadding(dp(12), 0, dp(12), 0);
        stageQualityButton.setBackground(touchSurface(outlined(accentSoft, borderAccent, 999)));
        stageQualityButton.setOnClickListener(view -> chooseQuality());
        LinearLayout.LayoutParams sqParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        sqParams.setMarginStart(dp(10));
        titleRow.addView(stageQualityButton, sqParams);
        songInfo.addView(titleRow);
        stageArtist = label("点「发现」或「随便听听」开始播放", 13.5f, secondaryText, false);
        stageArtist.setSingleLine(true);
        stageArtist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams saParams = new LinearLayout.LayoutParams(-1, -2);
        saParams.topMargin = dp(3);
        songInfo.addView(stageArtist, saParams);
        stagePage.addView(songInfo);

        // 真实功能图标行：喜欢 / 上一首 / 下一首 / 播放队列
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(dp(16), dp(2), dp(16), dp(2));
        stageHeart = stageIconButton(R.drawable.heart_off, "加入我的喜欢");
        stageHeart.setOnClickListener(view -> likeCurrent());
        actions.addView(stageHeart, new LinearLayout.LayoutParams(dp(46), dp(46)));
        stagePrev = stageIconButton(R.drawable.media_previous, "上一首");
        stagePrev.setOnClickListener(view -> step(false));
        LinearLayout.LayoutParams spParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        spParams.setMarginStart(dp(10));
        actions.addView(stagePrev, spParams);
        stageNext = stageIconButton(R.drawable.media_next, "下一首");
        stageNext.setOnClickListener(view -> step(true));
        LinearLayout.LayoutParams snParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        snParams.setMarginStart(dp(10));
        actions.addView(stageNext, snParams);
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ImageButton stageQueue = stageIconButton(R.drawable.media_queue, "播放队列");
        stageQueue.setOnClickListener(view -> showQueue());
        actions.addView(stageQueue, new LinearLayout.LayoutParams(dp(46), dp(46)));
        stagePage.addView(actions);

        // 进度条
        LinearLayout progress = new LinearLayout(this);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        progress.setPadding(dp(22), 0, dp(22), dp(4));
        stageElapsed = label("0:00", 11.5f, secondaryText, false);
        progress.addView(stageElapsed, new LinearLayout.LayoutParams(dp(38), -2));
        stageSeek = new SeekBar(this);
        stageSeek.setContentDescription("播放进度");
        stageSeek.setMax(1000);
        stageSeek.setProgressTintList(ColorStateList.valueOf(accentPrimary));
        stageSeek.setThumbTintList(ColorStateList.valueOf(accentLight));
        stageSeek.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF282240));
        progress.addView(stageSeek, new LinearLayout.LayoutParams(0, dp(32), 1));
        stageTotal = label("0:00", 11.5f, secondaryText, false);
        stageTotal.setGravity(Gravity.END);
        progress.addView(stageTotal, new LinearLayout.LayoutParams(dp(38), -2));
        stageSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && player != null && player.getDuration() > 0) {
                    String formatted = time(player.getDuration() * value / bar.getMax());
                    stageElapsed.setText(formatted);
                    elapsed.setText(formatted);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (player != null && player.getDuration() > 0 && player.isCurrentMediaItemSeekable()) {
                    player.seekTo(player.getDuration() * bar.getProgress() / bar.getMax());
                }
            }
        });
        stagePage.addView(progress);

        View stageNavDivider = new View(this);
        stageNavDivider.setBackgroundColor(borderSubtle);
        stagePage.addView(stageNavDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        // 底部导航栏：与发现/我的页完全对齐同位置同样式（发现 · 中央音浪能量环 · 我的）
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setBackgroundColor(pageColor);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setClipChildren(false);
        bottomBar.setPadding(dp(16), dp(4), dp(16), dp(4));

        Button discoverNav = navigationButton("发现", R.drawable.nav_home);
        discoverNav.setTextColor(secondaryText);
        discoverNav.setCompoundDrawableTintList(ColorStateList.valueOf(secondaryText));
        discoverNav.setOnClickListener(view -> showLibraryPage(false));
        bottomBar.addView(discoverNav, new LinearLayout.LayoutParams(0, dp(48), 1));

        FrameLayout centerPlaySlot = new FrameLayout(this);
        centerPlaySlot.setClipChildren(false);
        stagePlay = new ImageButton(this);
        stagePlay.setImageResource(R.drawable.media_play);
        stagePlay.setContentDescription("播放");
        stagePlay.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        stagePlay.setPadding(dp(11), dp(11), dp(11), dp(11));
        stagePlay.setImageTintList(ColorStateList.valueOf(accentLight));
        GradientDrawable stagePlayBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF281C52, 0xFF100D1D});
        stagePlayBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        stagePlayBg.setGradientCenter(0.32f, 0.28f);
        stagePlayBg.setGradientRadius(dp(38));
        stagePlayBg.setCornerRadius(dp(999));
        stagePlayBg.setStroke(dp(2), accentPrimary);
        stagePlay.setBackground(touchSurface(stagePlayBg));
        stagePlay.setElevation(dp(8));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            stagePlay.setOutlineSpotShadowColor(accentPrimary);
            stagePlay.setOutlineAmbientShadowColor(accentPrimary);
        }
        stagePlay.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) togglePlayback();
            else surprisePlay();
        });
        centerPlaySlot.addView(stagePlay, new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER));
        bottomBar.addView(centerPlaySlot, new LinearLayout.LayoutParams(0, dp(48), 1));

        Button mineNav = navigationButton("我的", R.drawable.nav_person);
        mineNav.setTextColor(secondaryText);
        mineNav.setCompoundDrawableTintList(ColorStateList.valueOf(secondaryText));
        mineNav.setOnClickListener(view -> showLibraryPage(true));
        bottomBar.addView(mineNav, new LinearLayout.LayoutParams(0, dp(48), 1));

        stagePage.addView(bottomBar);
    }

    private void buildMusicDetailPage() {
        // 顶部返回与队列按钮
        LinearLayout topBar = new LinearLayout(this);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(4));
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton back = darkIconButton(R.drawable.nav_back, "返回");
        back.setOnClickListener(view -> showLyricsPage(false));
        topBar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ImageButton queue = darkIconButton(R.drawable.media_queue, "播放队列");
        queue.setOnClickListener(view -> showQueue());
        topBar.addView(queue, new LinearLayout.LayoutParams(dp(44), dp(44)));
        playerPage.addView(topBar);

        // 紧凑歌曲信息栏：封面 + 歌名/歌手 + 播放/暂停圆钮
        LinearLayout songCard = new LinearLayout(this);
        songCard.setGravity(Gravity.CENTER_VERTICAL);
        songCard.setPadding(dp(22), dp(4), dp(22), dp(14));

        playerCover = new ImageView(this);
        playerCover.setTag(12);
        playerCover.setBackground(outlined(0xFF2B2440, 0x2AFFFFFF, 12));
        playerCover.setClipToOutline(true);
        playerCover.setElevation(dp(6));
        playerCover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setArtwork(playerCover, null, 14);
        songCard.addView(playerCover, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout meta = column();
        meta.setPadding(dp(14), 0, dp(12), 0);
        title = label("未在播放", 19f, Color.WHITE, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);
        detail = label("", 13.5f, 0xA8FFFFFF, false);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = dp(3);
        meta.addView(detail, detailParams);
        songCard.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));

        play = new ImageButton(this);
        play.setImageResource(R.drawable.media_play);
        play.setContentDescription("播放");
        play.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{0x4DFFFFFF, Color.WHITE}));
        play.setBackground(darkTouchSurface(outlined(0x24FFFFFF, 0x2EFFFFFF, 999)));
        play.setOnClickListener(view -> togglePlayback());
        songCard.addView(play, new LinearLayout.LayoutParams(dp(44), dp(44)));
        playerPage.addView(songCard);

        // 沉浸式双语滚动歌词区
        FrameLayout lyricsArea = new FrameLayout(this);
        detailLyricsList = new ListView(this);
        detailLyricsList.setDivider(new ColorDrawable(Color.TRANSPARENT));
        detailLyricsList.setDividerHeight(dp(4));
        detailLyricsList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        detailLyricsList.setVerticalScrollBarEnabled(false);
        detailLyricsList.setVerticalFadingEdgeEnabled(true);
        detailLyricsList.setFadingEdgeLength(dp(44));
        detailLyricsList.setClipToPadding(false);
        detailLyricsList.setPadding(dp(24), dp(48), dp(24), dp(120));
        detailLyricsList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) {
                    resumeLyricFollowAt = Long.MAX_VALUE;
                } else if (state == SCROLL_STATE_IDLE && resumeLyricFollowAt == Long.MAX_VALUE) {
                    resumeLyricFollowAt = SystemClock.elapsedRealtime() + 3_000;
                }
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        detailLyricsList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= detailLyrics.size() || player == null) return;
            long at = detailLyrics.get(position).at();
            if (at >= 0 && player.isCurrentMediaItemSeekable()) {
                resumeLyricFollowAt = 0;
                player.seekTo(at);
            }
        });
        lyricsArea.addView(detailLyricsList, new FrameLayout.LayoutParams(-1, -1));

        detailLyricsMessage = label("暂无歌词", 15f, 0x80FFFFFF, false);
        detailLyricsMessage.setGravity(Gravity.CENTER);
        detailLyricsMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        lyricsArea.addView(detailLyricsMessage, new FrameLayout.LayoutParams(-1, -1));
        playerPage.addView(lyricsArea, new LinearLayout.LayoutParams(-1, 0, 1));

        // 底部播放进度与真实功能控制栏
        LinearLayout bottomDock = column();
        bottomDock.setPadding(dp(22), dp(6), dp(22), dp(14));

        LinearLayout progress = new LinearLayout(this);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        elapsed = label("0:00", 11.5f, 0x8CFFFFFF, false);
        progress.addView(elapsed, new LinearLayout.LayoutParams(dp(40), -2));
        seek = new SeekBar(this);
        seek.setContentDescription("播放进度");
        seek.setMax(1000);
        seek.setProgressTintList(ColorStateList.valueOf(0xFFC4B5FD));
        seek.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x2EFFFFFF));
        progress.addView(seek, new LinearLayout.LayoutParams(0, dp(36), 1));
        total = label("0:00", 11.5f, 0x8CFFFFFF, false);
        total.setGravity(Gravity.END);
        progress.addView(total, new LinearLayout.LayoutParams(dp(40), -2));
        bottomDock.addView(progress);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && player != null && player.getDuration() > 0) {
                    String formatted = time(player.getDuration() * value / bar.getMax());
                    elapsed.setText(formatted);
                    if (stageElapsed != null) stageElapsed.setText(formatted);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (player != null && player.getDuration() > 0 && player.isCurrentMediaItemSeekable()) {
                    player.seekTo(player.getDuration() * bar.getProgress() / bar.getMax());
                }
            }
        });

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.setPadding(0, dp(4), 0, 0);

        qualityButton = new Button(this);
        qualityButton.setAllCaps(false);
        qualityButton.setSingleLine(true);
        qualityButton.setMinWidth(0);
        qualityButton.setMinimumWidth(0);
        qualityButton.setMinHeight(0);
        qualityButton.setMinimumHeight(0);
        qualityButton.setText(quality.label);
        qualityButton.setTextSize(12f);
        qualityButton.setTextColor(0xEBFFFFFF);
        qualityButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        qualityButton.setContentDescription("音质，" + quality.label);
        qualityButton.setPadding(dp(12), 0, dp(12), 0);
        qualityButton.setBackground(darkTouchSurface(outlined(0x1CFFFFFF, 0x2AFFFFFF, 10)));
        qualityButton.setOnClickListener(view -> chooseQuality());
        actionRow.addView(qualityButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        actionRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        previous = darkIconButton(R.drawable.media_previous, "上一首");
        previous.setOnClickListener(view -> step(false));
        actionRow.addView(previous, new LinearLayout.LayoutParams(dp(46), dp(46)));

        next = darkIconButton(R.drawable.media_next, "下一首");
        next.setOnClickListener(view -> step(true));
        LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        nextParams.setMarginStart(dp(6));
        actionRow.addView(next, nextParams);

        heart = darkIconButton(R.drawable.heart_off, "加入我的喜欢");
        heart.setOnClickListener(view -> likeCurrent());
        LinearLayout.LayoutParams heartParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        heartParams.setMarginStart(dp(6));
        actionRow.addView(heart, heartParams);

        bottomDock.addView(actionRow);
        playerPage.addView(bottomDock);
    }

    private void showStagePage() {
        stagePage.setVisibility(View.VISIBLE);
        libraryPage.setVisibility(View.GONE);
        playerPage.setVisibility(View.GONE);
        applySystemBars(true);
        unregisterBackCallback();
    }

    private void showLibraryPage(boolean favorites) {
        stagePage.setVisibility(View.GONE);
        playerPage.setVisibility(View.GONE);
        libraryPage.setVisibility(View.VISIBLE);
        applySystemBars(false);
        showLibrary(favorites);
        registerBackCallback();
    }

    private void showLyricsPage(boolean expanded) {
        if (expanded) {
            stagePage.setVisibility(View.GONE);
            libraryPage.setVisibility(View.GONE);
            playerPage.setVisibility(View.VISIBLE);
            applySystemBars(true);
            resumeLyricFollowAt = 0;
            if (activeLyricIndex >= 0) scrollDetailLyricsToActive(false);
            registerBackCallback();
        } else {
            showStagePage();
        }
    }

    private void registerBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && closePlayer == null) {
            closePlayer = this::handleBackNavigation;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, closePlayer);
        }
    }

    private void unregisterBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && closePlayer != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(closePlayer);
            closePlayer = null;
        }
    }

    private void handleBackNavigation() {
        if (playerPage.getVisibility() == View.VISIBLE) {
            showLyricsPage(false);
        } else if (libraryPage.getVisibility() == View.VISIBLE) {
            if (!showingFavorites && !lastQuery.isEmpty()) clearSearch();
            else showStagePage();
        }
    }

    private void applySystemBars(boolean useDetailTop) {
        int top = useDetailTop ? detailTopColor : pageColor;
        if (rootLayout != null) {
            rootLayout.setBackgroundColor(pageColor);
        }
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(android.os.Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : top);
        window.setNavigationBarColor(pageColor);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(0, mask);
            }
        }
    }

    private void applyDetailBackdrop(Bitmap art) {
        int top = 0xFF1A1233;
        int mid = 0xFF110D20;
        int bottom = pageColor;
        if (art != null && art.getWidth() > 0 && art.getHeight() > 0) {
            long r = 0, g = 0, b = 0, count = 0;
            int w = art.getWidth(), h = art.getHeight();
            for (int y = 1; y <= 5; y++) {
                for (int x = 1; x <= 5; x++) {
                    int px = art.getPixel(w * x / 6, h * y / 6);
                    r += Color.red(px);
                    g += Color.green(px);
                    b += Color.blue(px);
                    count++;
                }
            }
            if (count > 0) {
                int ar = (int) (r / count);
                int ag = (int) (g / count);
                int ab = (int) (b / count);
                top = Color.rgb(clampDark(ar, 0.22f, 22), clampDark(ag, 0.18f, 16), clampDark(ab, 0.26f, 34));
                mid = Color.rgb(clampDark(ar, 0.12f, 14), clampDark(ag, 0.10f, 12), clampDark(ab, 0.16f, 22));
            }
        }
        detailTopColor = top;
        detailBottomColor = bottom;
        int[] colors = new int[]{top, mid, bottom};
        if (stagePage != null) {
            stagePage.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors));
        }
        if (playerPage != null) {
            playerPage.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors));
        }
        boolean detailVisible = (stagePage != null && stagePage.getVisibility() == View.VISIBLE)
                || (playerPage != null && playerPage.getVisibility() == View.VISIBLE);
        if (detailVisible) applySystemBars(true);
    }

    private static int clampDark(int channel, float factor, int base) {
        return Math.max(10, Math.min(72, Math.round(channel * factor + base * 0.45f)));
    }

    @Override public void onBackPressed() {
        if (playerPage.getVisibility() == View.VISIBLE || libraryPage.getVisibility() == View.VISIBLE) {
            handleBackNavigation();
        } else {
            super.onBackPressed();
        }
    }

    private void showQueue() {
        if (player == null || player.getMediaItemCount() == 0) return;
        int count = player.getMediaItemCount();
        String[] names = new String[count];
        String[] artists = new String[count];
        for (int i = 0; i < count; i++) {
            var item = player.getMediaItemAt(i).mediaMetadata;
            names[i] = String.format(Locale.ROOT, "%02d  %s", i + 1, item.title == null ? "" : item.title);
            artists[i] = TextUtils.isEmpty(item.artist) ? "" : item.artist.toString();
        }
        showOptionSheet("播放队列 · " + count + " 首", names, artists, player.getCurrentMediaItemIndex(), index -> {
            player.seekToDefaultPosition(index);
            if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
            player.play();
        });
    }

    private ScrollView buildDiscoverView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout container = column();
        container.setPadding(dp(20), dp(6), dp(20), dp(18));

        // Hero card: 桌面端同款「今天想听点什么？」+ 随便听听
        LinearLayout hero = column();
        GradientDrawable heroBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{getColor(R.color.featured_background), getColor(R.color.featured_end)});
        heroBg.setCornerRadius(dp(22));
        heroBg.setStroke(dp(1), borderAccent);
        hero.setBackground(heroBg);
        hero.setPadding(dp(20), dp(18), dp(20), dp(18));

        TextView kicker = label("GD MUSIC", 10.5f, accentLight, true);
        kicker.setLetterSpacing(0.14f);
        kicker.setPadding(dp(10), dp(3), dp(10), dp(3));
        kicker.setBackground(outlined(0xFF281D4D, borderAccent, 999));
        hero.addView(kicker, new LinearLayout.LayoutParams(-2, -2));

        TextView heroTitle = label("今天想听点什么？", 22, primaryText, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.topMargin = dp(10);
        hero.addView(heroTitle, titleParams);

        TextView heroSub = label("按当前音源随心搜歌，或挑一个口味开听", 13, secondaryText, false);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.topMargin = dp(4);
        subParams.bottomMargin = dp(16);
        hero.addView(heroSub, subParams);

        LinearLayout heroActions = new LinearLayout(this);
        heroActions.setGravity(Gravity.CENTER_VERTICAL);

        Button surpriseBtn = new Button(this);
        surpriseBtn.setAllCaps(false);
        surpriseBtn.setText("▶  随便听听");
        surpriseBtn.setTextSize(13.5f);
        surpriseBtn.setTextColor(Color.WHITE);
        surpriseBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        surpriseBtn.setPadding(dp(18), 0, dp(18), 0);
        surpriseBtn.setBackground(touchSurface(accentGradient(999)));
        surpriseBtn.setElevation(dp(3));
        surpriseBtn.setOnClickListener(view -> surprisePlay());
        heroActions.addView(surpriseBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        heroSecondaryButton = new Button(this);
        heroSecondaryButton.setAllCaps(false);
        heroSecondaryButton.setText("搜索歌曲");
        heroSecondaryButton.setTextSize(13.5f);
        heroSecondaryButton.setTextColor(primaryText);
        heroSecondaryButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heroSecondaryButton.setPadding(dp(16), 0, dp(16), 0);
        heroSecondaryButton.setBackground(touchSurface(outlined(0xFF1A1530, borderAccent, 999)));
        heroSecondaryButton.setOnClickListener(view -> onHeroSecondaryClick());
        LinearLayout.LayoutParams secParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        secParams.setMarginStart(dp(10));
        heroActions.addView(heroSecondaryButton, secParams);

        hero.addView(heroActions);
        container.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        // 最近搜索胶囊条（有记录时展示）
        historySection = column();
        LinearLayout historyHead = new LinearLayout(this);
        historyHead.setGravity(Gravity.CENTER_VERTICAL);
        historyHead.setPadding(0, dp(18), 0, dp(8));
        historyHead.addView(label("最近搜索", 15.5f, primaryText, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button clearHistoryBtn = textButton("清空", 12.5f);
        clearHistoryBtn.setTextColor(secondaryText);
        clearHistoryBtn.setPadding(dp(8), 0, dp(8), 0);
        clearHistoryBtn.setOnClickListener(view -> clearSearchHistory());
        historyHead.addView(clearHistoryBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        historySection.addView(historyHead);

        HorizontalScrollView historyScroll = new HorizontalScrollView(this);
        historyScroll.setHorizontalScrollBarEnabled(false);
        historyRow = new LinearLayout(this);
        historyRow.setGravity(Gravity.CENTER_VERTICAL);
        historyScroll.addView(historyRow, new FrameLayout.LayoutParams(-2, -2));
        historySection.addView(historyScroll, new LinearLayout.LayoutParams(-1, -2));
        container.addView(historySection, new LinearLayout.LayoutParams(-1, -2));

        // 为你推荐：2 列柔和渐变口味卡片网格
        LinearLayout flavorHead = new LinearLayout(this);
        flavorHead.setGravity(Gravity.CENTER_VERTICAL);
        flavorHead.setPadding(0, dp(20), 0, dp(10));
        flavorHead.addView(label("为你推荐", 17, primaryText, true), new LinearLayout.LayoutParams(0, -2, 1));
        flavorHead.addView(label("点选按当前音源搜歌", 12, secondaryText, false), new LinearLayout.LayoutParams(-2, -2));
        container.addView(flavorHead);

        var flavors = Recommendations.FLAVORS;
        for (int i = 0; i < flavors.size(); i += 2) {
            LinearLayout pair = new LinearLayout(this);
            pair.addView(buildFlavorCard(flavors.get(i)), new LinearLayout.LayoutParams(0, dp(86), 1));
            View gap = new View(this);
            pair.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
            if (i + 1 < flavors.size()) {
                pair.addView(buildFlavorCard(flavors.get(i + 1)), new LinearLayout.LayoutParams(0, dp(86), 1));
            } else {
                pair.addView(new View(this), new LinearLayout.LayoutParams(0, dp(86), 1));
            }
            LinearLayout.LayoutParams pairParams = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) pairParams.topMargin = dp(10);
            container.addView(pair, pairParams);
        }

        scroll.addView(container, new FrameLayout.LayoutParams(-1, -2));
        refreshHistoryChips();
        return scroll;
    }

    private FrameLayout buildFlavorCard(Recommendations.Flavor flavor) {
        FrameLayout card = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{flavor.startColor(), flavor.endColor()});
        bg.setCornerRadius(dp(16));
        int stroke = (flavor.accentColor() & 0x00FFFFFF) | 0x33000000;
        bg.setStroke(dp(1), stroke);
        card.setBackground(touchSurface(bg));
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(flavor.title() + "，" + flavor.subtitle());

        LinearLayout texts = column();
        texts.setPadding(dp(14), dp(14), dp(40), dp(12));
        TextView titleView = label(flavor.title(), 16, primaryText, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleView);
        TextView subView = label(flavor.subtitle(), 12, flavor.accentColor(), false);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.topMargin = dp(4);
        texts.addView(subView, subParams);
        card.addView(texts, new FrameLayout.LayoutParams(-1, -1));

        ImageView playBadge = new ImageView(this);
        playBadge.setImageResource(R.drawable.media_play);
        playBadge.setImageTintList(ColorStateList.valueOf(flavor.accentColor()));
        playBadge.setBackground(shaped(0x24C4B5FD, 999));
        playBadge.setPadding(dp(7), dp(6), dp(5), dp(6));
        playBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM | Gravity.END);
        badgeParams.setMargins(dp(10), dp(10), dp(12), dp(12));
        card.addView(playBadge, badgeParams);

        card.setOnClickListener(view -> openFlavor(flavor, false));
        return card;
    }

    private void openFlavor(Recommendations.Flavor flavor, boolean autoPlay) {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
        search.setText(flavor.title());
        searchFor(flavor.query(), autoPlay);
    }

    private void surprisePlay() {
        var flavors = Recommendations.FLAVORS;
        var pick = flavors.get(random.nextInt(flavors.size()));
        Toast.makeText(this, "正在为你挑选「" + pick.title() + "」…", Toast.LENGTH_SHORT).show();
        openFlavor(pick, true);
    }

    private void onHeroSecondaryClick() {
        var favorites = FavoriteLibrary.list(this);
        if (!favorites.isEmpty()) {
            showLibrary(true);
            if (!visibleTracks.isEmpty()) {
                playResults(random.nextInt(visibleTracks.size()));
            }
            return;
        }
        search.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
    }

    private void loadSearchHistory() {
        searchHistory.clear();
        String raw = getPreferences(MODE_PRIVATE).getString("searchHistory", "");
        if (raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length() && searchHistory.size() < 10; i++) {
                String item = array.optString(i, "").trim();
                if (!item.isEmpty() && !searchHistory.contains(item)) searchHistory.add(item);
            }
        } catch (Exception ignored) {}
    }

    private void saveSearchHistory() {
        JSONArray array = new JSONArray();
        for (String item : searchHistory) array.put(item);
        getPreferences(MODE_PRIVATE).edit().putString("searchHistory", array.toString()).apply();
    }

    private void recordSearchHistory(String query) {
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
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setText(term);
            chip.setTextSize(13f);
            chip.setTextColor(primaryText);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(dp(160));
            chip.setPadding(dp(14), 0, dp(14), 0);
            chip.setBackground(touchSurface(outlined(panelColor, borderSubtle, 999)));
            chip.setOnClickListener(view -> {
                search.setText(term);
                submitSearch();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (i + 1 < searchHistory.size()) params.setMarginEnd(dp(8));
            historyRow.addView(chip, params);
        }
    }

    private void submitSearch() {
        String query = search.getText().toString().trim();
        if (query.isEmpty()) {
            clearSearch();
            return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
        recordSearchHistory(query);
        searchFor(query, false);
    }

    private void clearSearch() {
        searchGeneration++;
        lastQuery = "";
        if (searchTask != null) searchTask.cancel(true);
        searchQueue.clear();
        results = Collections.emptyList();
        search.setText("");
        search.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        if (!showingFavorites) renderLibrary();
    }

    private void searchFor(String query, boolean autoPlay) {
        lastQuery = query;
        MusicSource selected = source;
        int generation = ++searchGeneration;
        if (searchTask != null) searchTask.cancel(true);
        searchQueue.clear();
        results = Collections.emptyList();
        searchMessage = "正在搜索 " + selected.label + "…";
        if (!showingFavorites) renderLibrary();
        searchTask = searchExecutor.submit(() -> {
            try {
                List<MusicApi.Track> found = MusicApi.INSTANCE.search(this, selected, query);
                main.post(() -> {
                    if (isDestroyed() || generation != searchGeneration) return;
                    results = found;
                    searchMessage = selected.label + " · " + (found.isEmpty() ? "没有找到歌曲" : found.size() + " 首");
                    if (!found.isEmpty()) {
                        var first = found.get(0);
                        if (first.source() != selected) {
                            searchMessage = selected.label + " 未返回歌曲 · 以下来自" + first.source().label + " · " + found.size() + " 首";
                        } else {
                            String route = selected.direct() ? "平台直连" : "GD";
                            searchMessage += " · " + (first.catalog().isEmpty() ? route : first.catalog());
                        }
                    }
                    if (!showingFavorites) {
                        renderLibrary();
                    }
                    if (autoPlay && !found.isEmpty()) {
                        playQueue(found, random.nextInt(Math.min(6, found.size())), false);
                    }
                });
            } catch (IOException error) {
                main.post(() -> {
                    if (!isDestroyed() && generation == searchGeneration) {
                        searchMessage = error.getMessage() == null ? "搜索失败，请重试" : error.getMessage();
                        if (!showingFavorites) renderLibrary();
                    }
                });
            }
        });
    }

    private void selectSource() {
        MusicSource[] sources = MusicSource.ONLINE.toArray(new MusicSource[0]);
        String[] labels = new String[sources.length];
        for (int i = 0; i < sources.length; i++) labels[i] = sources[i].label;
        showOptionSheet("选择音源", labels, null, MusicSource.ONLINE.indexOf(source), index -> {
            if (source == sources[index]) return;
            source = sources[index];
            getPreferences(MODE_PRIVATE).edit().putString("musicSource", source.id).apply();
            updateSourceButton();
            String query = search.getText().toString().trim();
            if (!query.isEmpty()) submitSearch();
            else clearSearch();
        });
    }

    private void updateSourceButton() {
        sourceButton.setText(source.label + " ▾");
        sourceButton.setContentDescription("音源：" + source.label);
        if (stageSourceLabel != null) {
            stageSourceLabel.setText(source.label);
            stageSourceLabel.setContentDescription("切换音源，当前：" + source.label);
        }
    }

    private void showLibrary(boolean favorites) {
        showingFavorites = favorites;
        brandLogo.setVisibility(favorites ? View.GONE : View.VISIBLE);
        brand.setText(favorites ? "我的" : "GD Music");
        searchForm.setVisibility(favorites ? View.GONE : View.VISIBLE);
        deleteOnUnlike.setVisibility(favorites ? View.VISIBLE : View.GONE);
        sourceButton.setVisibility(favorites ? View.INVISIBLE : View.VISIBLE);
        searchTab.setSelected(!favorites);
        favoriteTab.setSelected(favorites);
        searchTab.setTextColor(favorites ? secondaryText : accentLight);
        favoriteTab.setTextColor(favorites ? accentLight : secondaryText);
        searchTab.setTypeface(Typeface.DEFAULT, favorites ? Typeface.NORMAL : Typeface.BOLD);
        favoriteTab.setTypeface(Typeface.DEFAULT, favorites ? Typeface.BOLD : Typeface.NORMAL);
        searchTab.setCompoundDrawableTintList(ColorStateList.valueOf(favorites ? secondaryText : accentLight));
        favoriteTab.setCompoundDrawableTintList(ColorStateList.valueOf(favorites ? accentLight : secondaryText));
        renderLibrary();
    }

    private void renderLibrary() {
        boolean discoverMode = !showingFavorites && lastQuery.isEmpty();
        if (heroSecondaryButton != null) {
            boolean hasFavorites = !FavoriteLibrary.list(this).isEmpty();
            heroSecondaryButton.setText(hasFavorites ? "随机播收藏" : "搜索歌曲");
        }
        discoverView.setVisibility(discoverMode ? View.VISIBLE : View.GONE);
        statusRow.setVisibility(discoverMode ? View.GONE : View.VISIBLE);
        list.setVisibility(discoverMode ? View.GONE : View.VISIBLE);
        clearSearchButton.setVisibility(!showingFavorites && !lastQuery.isEmpty() ? View.VISIBLE : View.GONE);

        if (discoverMode) {
            visibleTracks = Collections.emptyList();
            refreshHistoryChips();
            return;
        }
        if (showingFavorites) {
            List<MusicApi.Track> favorites = new ArrayList<>();
            for (var entry : FavoriteLibrary.list(this)) favorites.add(entry.track());
            visibleTracks = favorites;
            searchStatus.setText(favorites.isEmpty() ? "我的喜欢 · 暂无收藏" : "我的喜欢 · " + favorites.size() + " 首");
        } else {
            visibleTracks = results;
            searchStatus.setText(searchMessage);
        }
        searchStatus.setTextSize(showingFavorites ? 19 : 13.5f);
        searchStatus.setTextColor(showingFavorites ? primaryText : secondaryText);
        searchStatus.setTypeface(Typeface.DEFAULT, showingFavorites ? Typeface.BOLD : Typeface.NORMAL);
        list.setAdapter(new ArrayAdapter<MusicApi.Track>(this, android.R.layout.simple_list_item_1, visibleTracks) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                MusicApi.Track track = getItem(position);
                SongRow row = convertView == null ? new SongRow() : (SongRow) convertView;
                row.index.setText(String.format(Locale.ROOT, "%02d", position + 1));
                row.title.setText(track.title());
                String artist = track.artist().isEmpty() ? "未知歌手" : track.artist();
                row.subtitle.setText(showingFavorites ? artist + " · " + downloadLabel(track)
                        : track.restricted() ? track.access() + " · " + artist : artist);
                boolean playing = playingTrackKey.equals(trackKey(track));
                row.index.setTextColor(playing ? accentLight : secondaryText);
                row.title.setTextColor(playing ? accentLight : primaryText);
                row.title.setTypeface(Typeface.DEFAULT, playing ? Typeface.BOLD : Typeface.NORMAL);
                row.subtitle.setTextColor(playing ? accentLight : secondaryText);
                row.setBackground(playing
                        ? touchSurface(outlined(accentSoft, borderAccent, 14))
                        : touchSurface(14));
                return row;
            }
        });
    }

    private void updateDownloads(List<WorkInfo> jobs) {
        downloads.clear();
        for (WorkInfo job : jobs) {
            for (String tag : job.getTags()) {
                if (!tag.startsWith(FavoriteLibrary.SONG_TAG)) continue;
                String key = tag.substring(FavoriteLibrary.SONG_TAG.length());
                if (!downloads.containsKey(key) || !job.getState().isFinished()) {
                    downloads.put(key, job);
                }
            }
        }
        if (showingFavorites && list.getAdapter() instanceof ArrayAdapter<?> adapter) adapter.notifyDataSetChanged();
    }

    private String downloadLabel(MusicApi.Track track) {
        if (track.restricted()) return track.access() + " · 不自动下载";
        if (track.source().streamOnly()) return "仅在线播放";
        String key = FavoriteLibrary.key(track.source(), track.id());
        var entry = FavoriteLibrary.get(this, key);
        if (entry != null && FavoriteLibrary.localFile(this, key, entry.quality()).length() > 0) return "已下载";
        WorkInfo job = downloads.get(key);
        if (job != null && job.getState() == WorkInfo.State.RUNNING) return "下载中";
        if (job != null && job.getState() == WorkInfo.State.FAILED) {
            String reason = job.getOutputData().getString(FavoriteDownload.FAILURE_REASON);
            return (reason == null ? "下载失败" : reason) + "，可长按重试";
        }
        if (job != null && job.getRunAttemptCount() > 0) return "下载中断，等待重试";
        return "等待下载";
    }

    private void showSongActions(MusicApi.Track track) {
        String key = FavoriteLibrary.key(track.source(), track.id());
        var entry = FavoriteLibrary.get(this, key);
        String page = PlatformCatalog.platformPage(track.source(), track.id());
        List<String> actions = new ArrayList<>();
        actions.add(entry == null ? "加入我的喜欢" : "移出我的喜欢");
        WorkInfo job = downloads.get(key);
        boolean canRetry = entry != null && !track.restricted() && !track.source().streamOnly()
                && FavoriteLibrary.localFile(this, key, entry.quality()).length() == 0
                && (job == null || job.getState() != WorkInfo.State.RUNNING);
        if (canRetry) actions.add("重试下载");
        if (!page.isEmpty()) actions.add("在原平台打开");
        showOptionSheet(track.title(), actions.toArray(new String[0]), null, -1, index -> {
            if (index == 0) toggleFavorite(track);
            else if (index == 1 && canRetry) FavoriteLibrary.retry(this, track, entry.quality());
            else if (!page.isEmpty()) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
                } catch (ActivityNotFoundException error) {
                    Toast.makeText(this, "没有可用的浏览器或音乐应用", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void toggleFavorite(MusicApi.Track track) {
        String key = FavoriteLibrary.key(track.source(), track.id());
        if (FavoriteLibrary.get(this, key) != null) {
            boolean cleaned = FavoriteLibrary.remove(this, track, deleteOnUnlike.isChecked());
            Toast.makeText(this, cleaned ? "已移出我的喜欢" : "已移出我的喜欢，部分本地音频未能删除",
                    Toast.LENGTH_SHORT).show();
        } else {
            FavoriteLibrary.add(this, track, quality);
            Toast.makeText(this, track.restricted() ? "已收藏 · 受限歌曲不自动下载"
                    : track.source().streamOnly() ? "已收藏 · 仅在线播放" : "已收藏 · 自动下载到本地",
                    Toast.LENGTH_SHORT).show();
        }
        if (showingFavorites) renderLibrary();
        updateHeart();
    }

    private void chooseQuality() {
        Quality[] qualities = Quality.values();
        String[] labels = new String[qualities.length];
        String[] formats = new String[qualities.length];
        for (int i = 0; i < qualities.length; i++) {
            labels[i] = qualities[i].label;
            formats[i] = qualities[i].format;
        }
        Quality current = TrackMedia.quality(player == null ? null : player.getCurrentMediaItem(), quality);
        showOptionSheet("选择播放音质", labels, formats, current.ordinal(), index -> {
            if (current == qualities[index] && quality == current) return;
            quality = qualities[index];
            getPreferences(MODE_PRIVATE).edit().putString("quality", quality.code).apply();
            if (player == null || player.getCurrentMediaItem() == null) {
                updateQualityBadge(quality);
                return;
            }
            List<MediaItem> items = new ArrayList<>();
            for (int i = 0; i < player.getMediaItemCount(); i++) {
                MediaItem item = player.getMediaItemAt(i);
                MusicApi.Track track = TrackMedia.read(item);
                items.add(track == null ? item : TrackMedia.create(track, quality, false));
            }
            int position = player.getCurrentMediaItemIndex();
            long time = player.getCurrentPosition();
            boolean resume = player.getPlayWhenReady();
            player.setMediaItems(items, position, time);
            player.prepare();
            player.setPlayWhenReady(resume);
        });
    }

    private void showOptionSheet(String heading, String[] labels, String[] subtitles, int selectedIndex, IntConsumer onSelect) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout sheet = column();
        GradientDrawable bg = shaped(panelColor, 0);
        float topRadius = dp(26);
        bg.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(0, dp(10), 0, dp(24));

        View handle = new View(this);
        handle.setBackground(shaped(borderSubtle, 999));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(12);
        sheet.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), 0, dp(16), dp(12));
        TextView headingView = label(heading, 17.5f, primaryText, true);
        headingView.setSingleLine(true);
        headingView.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(headingView, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = textButton("关闭", 13);
        close.setTextColor(secondaryText);
        close.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        close.setPadding(dp(12), 0, dp(12), 0);
        close.setBackground(touchSurface(controlColor, 18));
        close.setOnClickListener(view -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        sheet.addView(header);

        View divider = new View(this);
        divider.setBackgroundColor(borderSubtle);
        sheet.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        ListView optionList = new ListView(this);
        optionList.setDivider(new ColorDrawable(Color.TRANSPARENT));
        optionList.setDividerHeight(dp(4));
        optionList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        optionList.setClipToPadding(false);
        optionList.setPadding(dp(14), dp(10), dp(14), dp(4));
        optionList.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(50));
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                boolean selected = position == selectedIndex;
                row.setBackground(selected
                        ? touchSurface(outlined(accentSoft, borderAccent, 14))
                        : touchSurface(14));

                LinearLayout texts = column();
                TextView primary = label(labels[position], 15.5f, selected ? accentLight : primaryText, selected);
                primary.setSingleLine(true);
                primary.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(primary);
                if (subtitles != null && position < subtitles.length && !TextUtils.isEmpty(subtitles[position])) {
                    TextView sub = label(subtitles[position], 12f, selected ? accentLight : secondaryText, false);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(sub);
                }
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

                if (selected) {
                    TextView check = label("✓", 13f, Color.WHITE, true);
                    check.setGravity(Gravity.CENTER);
                    check.setBackground(accentGradient(999));
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(dp(22), dp(22));
                    checkParams.setMarginStart(dp(10));
                    row.addView(check, checkParams);
                }
                return row;
            }
        });
        optionList.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            onSelect.accept(position);
        });

        int maxHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.58f);
        int estimatedHeight = labels.length * dp(56) + dp(18);
        sheet.addView(optionList, new LinearLayout.LayoutParams(-1, Math.min(maxHeight, estimatedHeight)));

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.62f);
        }
        dialog.show();
        if (selectedIndex > 4) optionList.setSelectionFromTop(selectedIndex, dp(96));
    }

    private final class SongRow extends LinearLayout {
        final TextView index;
        final TextView title;
        final TextView subtitle;

        SongRow() {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(62));
            setPadding(dp(12), dp(10), dp(14), dp(10));
            index = label("", 12.5f, secondaryText, false);
            index.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams idxParams = new LinearLayout.LayoutParams(dp(28), -2);
            idxParams.setMarginEnd(dp(10));
            addView(index, idxParams);
            LinearLayout names = column();
            title = label("", 15.5f, primaryText, false);
            subtitle = label("", 12.5f, secondaryText, false);
            for (TextView item : new TextView[]{title, subtitle}) {
                item.setSingleLine(true);
                item.setEllipsize(TextUtils.TruncateAt.END);
                names.addView(item);
            }
            addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void connectPlayer() {
        var token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        connection = new MediaController.Builder(this, token).buildAsync();
        connection.addListener(() -> {
            if (isDestroyed()) return;
            try {
                player = connection.get();
                player.addListener(new Player.Listener() {
                    @Override public void onEvents(Player player, Player.Events events) { updatePlayer(); }
                });
                updatePlayer();
            } catch (ExecutionException | InterruptedException error) {
                detail.setVisibility(View.VISIBLE);
                detail.setText("播放器连接失败，请重新打开");
                Toast.makeText(this, "播放器连接失败，请重新打开", Toast.LENGTH_SHORT).show();
            }
        }, main::post);
    }

    private void playResults(int position) {
        playQueue(visibleTracks, position, showingFavorites);
    }

    private void playQueue(List<MusicApi.Track> tracks, int position, boolean fromFavorites) {
        if (player == null) {
            Toast.makeText(this, "播放器暂未就绪", Toast.LENGTH_SHORT).show();
            return;
        }
        if (tracks.isEmpty() || position < 0 || position >= tracks.size()) return;
        List<MediaItem> queue = new ArrayList<>();
        for (MusicApi.Track track : tracks) {
            Quality requested = quality;
            if (fromFavorites) {
                String key = FavoriteLibrary.key(track.source(), track.id());
                var entry = FavoriteLibrary.get(this, key);
                if (entry != null && FavoriteLibrary.localFile(this, key, entry.quality()).length() > 0) {
                    requested = entry.quality();
                }
            }
            queue.add(TrackMedia.create(track, requested, fromFavorites));
        }
        player.setMediaItems(queue, position, C.TIME_UNSET);
        player.prepare();
        player.play();
        showStagePage();
    }

    private void togglePlayback() {
        if (player.getPlayerError() != null) {
            player.prepare();
            player.play();
        } else if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED) {
            player.pause();
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) player.seekToDefaultPosition();
            player.play();
        }
    }

    private void step(boolean forward) {
        boolean failed = player.getPlayerError() != null;
        if (forward) player.seekToNextMediaItem();
        else player.seekToPreviousMediaItem();
        if (failed) {
            player.prepare();
            player.play();
        }
    }

    private void updatePlayer() {
        boolean hasSong = player != null && player.getCurrentMediaItem() != null;
        miniPlayer.setVisibility(hasSong ? View.VISIBLE : View.GONE);
        miniPlay.setEnabled(hasSong);
        miniHeart.setEnabled(hasSong);
        miniQueue.setEnabled(hasSong);
        play.setEnabled(hasSong);
        heart.setEnabled(hasSong);
        stageCover.setVisibility(hasSong ? View.VISIBLE : View.GONE);
        stageEmptyCard.setVisibility(hasSong ? View.GONE : View.VISIBLE);
        stageHeart.setEnabled(hasSong);
        updateHeart();
        updateQualityBadge(TrackMedia.quality(hasSong ? player.getCurrentMediaItem() : null, quality));
        boolean hasPrev = hasSong && player.hasPreviousMediaItem();
        boolean hasNext = hasSong && player.hasNextMediaItem();
        previous.setEnabled(hasPrev);
        next.setEnabled(hasNext);
        stagePrev.setEnabled(hasPrev);
        stageNext.setEnabled(hasNext);
        if (hasSong) {
            var metadata = player.getMediaMetadata();
            title.setText(metadata.title == null ? "" : metadata.title);
            String message = metadata.artist == null ? "" : metadata.artist.toString();
            if (player.getPlayerError() != null) message = "播放失败，可重试或切歌";
            else if (player.getPlaybackState() == Player.STATE_BUFFERING) message = "缓冲中…";
            detail.setText(message);
            detail.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
            stageTitle.setText(title.getText());
            stageArtist.setText(message.isEmpty() ? "未知歌手" : message);
            miniTitle.setText(title.getText());
            miniDetail.setText(message);
            miniTrack.setContentDescription("展开播放页，" + title.getText()
                    + (message.isEmpty() ? "" : "，" + message));
        } else {
            title.setText("未在播放");
            detail.setText("");
            detail.setVisibility(View.GONE);
            stageTitle.setText("未在播放");
            stageArtist.setText("点「发现」或「随便听听」开始播放");
        }
        boolean canPause = hasSong && player.getPlayerError() == null && player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;
        for (ImageButton button : new ImageButton[]{play, miniPlay}) {
            button.setImageResource(canPause ? R.drawable.media_pause : R.drawable.media_play);
            button.setContentDescription(canPause ? "暂停" : "播放");
        }
        stagePlay.setImageResource(canPause ? R.drawable.media_wave : R.drawable.media_play);
        stagePlay.setImageTintList(canPause ? null : ColorStateList.valueOf(accentLight));
        stagePlay.setContentDescription(canPause ? "暂停" : "播放");
        MusicApi.Track track = hasSong ? TrackMedia.read(player.getCurrentMediaItem()) : null;
        String activeKey = track == null ? "" : trackKey(track);
        if (!playingTrackKey.equals(activeKey)) {
            playingTrackKey = activeKey;
            if (list.getAdapter() instanceof ArrayAdapter<?> adapter) adapter.notifyDataSetChanged();
        }
        updateTrackArtwork(track);
        updateDetailLyrics(track);
        updateProgress();
    }

    private void updateProgress() {
        long duration = player == null ? 0 : Math.max(0, player.getDuration());
        long position = player == null ? 0 : player.getCurrentPosition();
        String totalText = time(duration);
        setTextIfChanged(total, totalText);
        setTextIfChanged(stageTotal, totalText);
        boolean seekable = duration > 0 && player.isCurrentMediaItemSeekable();
        seek.setEnabled(seekable);
        stageSeek.setEnabled(seekable);
        int progress = duration > 0 ? (int) (position * seek.getMax() / duration) : 0;
        if (miniProgress.getProgress() != progress) miniProgress.setProgress(progress);
        if (!dragging) {
            String elapsedText = time(position);
            setTextIfChanged(elapsed, elapsedText);
            setTextIfChanged(stageElapsed, elapsedText);
            if (seek.getProgress() != progress) seek.setProgress(progress);
            if (stageSeek.getProgress() != progress) stageSeek.setProgress(progress);
        }
        syncDetailLyricProgress(position);
    }

    private void updateDetailLyrics(MusicApi.Track track) {
        String key = track == null ? "" : track.source().id + ":" + track.lyricId();
        if (Objects.equals(lyricTrackKey, key)) return;
        lyricTrackKey = key;
        if (lyricTask != null) lyricTask.cancel(true);
        detailLyrics = Collections.emptyList();
        activeLyricIndex = -1;
        resumeLyricFollowAt = 0;
        detailLyricsList.setAdapter(null);
        detailLyricsMessage.setVisibility(View.VISIBLE);
        detailLyricsMessage.setText(track == null ? "未在播放" : "正在加载歌词…");
        setTextIfChanged(stageLyricCurrent, track == null ? "点击进入全屏歌词" : "正在加载歌词…");
        setTextIfChanged(stageLyricNext, "");
        if (track == null) return;
        lyricTask = lyricExecutor.submit(() -> {
            try {
                List<Lyrics.Line> parsed = MusicApi.INSTANCE.lyrics(this, track);
                main.post(() -> {
                    if (!isDestroyed() && key.equals(lyricTrackKey)) showDetailLyrics(parsed);
                });
            } catch (IOException error) {
                main.post(() -> {
                    if (!isDestroyed() && key.equals(lyricTrackKey)) {
                        detailLyricsMessage.setText("歌词加载失败，请重试");
                        setTextIfChanged(stageLyricCurrent, "歌词加载失败");
                        setTextIfChanged(stageLyricNext, "");
                    }
                });
            }
        });
    }

    private void showDetailLyrics(List<Lyrics.Line> parsed) {
        detailLyrics = parsed;
        activeLyricIndex = -1;
        if (parsed.isEmpty()) {
            detailLyricsList.setAdapter(null);
            detailLyricsMessage.setVisibility(View.VISIBLE);
            detailLyricsMessage.setText("暂无歌词");
            setTextIfChanged(stageLyricCurrent, "暂无歌词");
            setTextIfChanged(stageLyricNext, "点击封面查看详情");
            return;
        }
        detailLyricsMessage.setVisibility(View.GONE);
        detailLyricsList.setAdapter(new ArrayAdapter<Lyrics.Line>(this, android.R.layout.simple_list_item_1, parsed) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LyricRow row = convertView == null ? new LyricRow() : (LyricRow) convertView;
                row.bind(getItem(position), position);
                return row;
            }
        });
        syncDetailLyricProgress(player == null ? 0 : player.getCurrentPosition());
        updateStageLyricPreview();
    }

    private void syncDetailLyricProgress(long position) {
        if (detailLyrics.isEmpty()) return;
        int nextIndex = Lyrics.active(detailLyrics, position);
        if (nextIndex != activeLyricIndex) {
            activeLyricIndex = nextIndex;
            updateStageLyricPreview();
            for (int i = 0; i < detailLyricsList.getChildCount(); i++) {
                View child = detailLyricsList.getChildAt(i);
                if (child instanceof LyricRow row) {
                    row.paint(detailLyricsList.getFirstVisiblePosition() + i);
                }
            }
            if (resumeLyricFollowAt == 0 && activeLyricIndex >= 0 && playerPage.getVisibility() == View.VISIBLE) {
                scrollDetailLyricsToActive(true);
            }
        }
        if (resumeLyricFollowAt != 0 && SystemClock.elapsedRealtime() >= resumeLyricFollowAt) {
            resumeLyricFollowAt = 0;
            if (activeLyricIndex >= 0 && playerPage.getVisibility() == View.VISIBLE) {
                scrollDetailLyricsToActive(true);
            }
        }
    }

    private void updateStageLyricPreview() {
        if (stageLyricCurrent == null || stageLyricNext == null || detailLyrics.isEmpty()) return;
        int idx = activeLyricIndex >= 0 ? activeLyricIndex : 0;
        String[] parts = detailLyrics.get(idx).text().split("\n", 2);
        String line1 = parts[0].trim();
        String line2 = "";
        if (parts.length > 1 && !parts[1].trim().isEmpty()) {
            line2 = parts[1].trim();
        } else if (idx + 1 < detailLyrics.size()) {
            line2 = detailLyrics.get(idx + 1).text().split("\n", 2)[0].trim();
        }
        setTextIfChanged(stageLyricCurrent, line1.isEmpty() ? "♪" : line1);
        setTextIfChanged(stageLyricNext, line2);
    }

    private void scrollDetailLyricsToActive(boolean smooth) {
        int offset = Math.max(dp(48), detailLyricsList.getHeight() / 4);
        if (smooth) detailLyricsList.smoothScrollToPositionFromTop(activeLyricIndex, offset, 260);
        else detailLyricsList.setSelectionFromTop(activeLyricIndex, offset);
    }

    private final class LyricRow extends LinearLayout {
        final TextView primary;
        final TextView translation;

        LyricRow() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setPadding(0, dp(11), 0, dp(11));
            primary = new TextView(MainActivity.this);
            primary.setLineSpacing(dp(2), 1.05f);
            addView(primary, new LayoutParams(-1, -2));
            translation = new TextView(MainActivity.this);
            translation.setLineSpacing(dp(1), 1.05f);
            LayoutParams trParams = new LayoutParams(-1, -2);
            trParams.topMargin = dp(4);
            addView(translation, trParams);
        }

        void bind(Lyrics.Line line, int position) {
            String[] parts = line.text().split("\n", 2);
            primary.setText(parts[0]);
            if (parts.length > 1 && !parts[1].trim().isEmpty()) {
                translation.setText(parts[1]);
                translation.setVisibility(View.VISIBLE);
            } else {
                translation.setVisibility(View.GONE);
            }
            paint(position);
        }

        void paint(int position) {
            boolean isActive = position == activeLyricIndex;
            boolean isPast = activeLyricIndex >= 0 && position < activeLyricIndex;
            primary.setTextSize(isActive ? 23f : 18.5f);
            primary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            primary.setTextColor(isActive ? Color.WHITE : (isPast ? 0x4DFFFFFF : 0x73FFFFFF));
            translation.setTextSize(isActive ? 15.5f : 13.5f);
            translation.setTypeface(Typeface.DEFAULT, isActive ? Typeface.BOLD : Typeface.NORMAL);
            translation.setTextColor(isActive ? 0xE0FFFFFF : (isPast ? 0x42FFFFFF : 0x5CFFFFFF));
        }
    }

    private void updateHeart() {
        MusicApi.Track track = player == null ? null : TrackMedia.read(player.getCurrentMediaItem());
        boolean liked = track != null && FavoriteLibrary.get(this, FavoriteLibrary.key(track.source(), track.id())) != null;
        heart.setImageResource(liked ? R.drawable.heart_on : R.drawable.heart_off);
        heart.setImageTintList(ColorStateList.valueOf(liked ? 0xFFFF5C8A : 0xE0FFFFFF));
        heart.setContentDescription(liked ? "移出我的喜欢" : "加入我的喜欢");
        for (ImageButton btn : new ImageButton[]{miniHeart, stageHeart}) {
            btn.setImageResource(liked ? R.drawable.heart_on : R.drawable.heart_off);
            btn.setImageTintList(ColorStateList.valueOf(liked ? heartActive : secondaryText));
            btn.setContentDescription(liked ? "移出我的喜欢" : "加入我的喜欢");
        }
    }

    private void likeCurrent() {
        MusicApi.Track track = player == null ? null : TrackMedia.read(player.getCurrentMediaItem());
        if (track != null) toggleFavorite(track);
    }

    private static String trackKey(MusicApi.Track track) {
        return track.source().id + ":" + track.id();
    }

    private void updateTrackArtwork(MusicApi.Track track) {
        String key = track == null ? "" : track.source().id + ":" + track.coverId();
        if (key.equals(artworkKey)) return;
        artworkKey = key;
        if (artworkTask != null) artworkTask.cancel(true);
        updateArtwork(null);
        if (track == null || track.coverId().isEmpty()) return;
        artworkTask = artwork.load(this, track, image -> {
            if (!isDestroyed() && key.equals(artworkKey)) updateArtwork(image);
        });
    }

    private void updateArtwork(Bitmap art) {
        setArtwork(miniCover, art, 10);
        setArtwork(playerCover, art, 14);
        setArtwork(stageCover, art, 44);
        applyDetailBackdrop(art);
    }

    private void setArtwork(ImageView image, Bitmap art, int pad) {
        if (image.getBackground() == null) {
            image.setBackground(shaped(controlColor, (int) image.getTag()));
            image.setClipToOutline(true);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        int inset = art == null ? dp(pad) : 0;
        image.setPadding(inset, inset, inset, inset);
        if (art == null) {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setImageResource(R.drawable.music_note);
            image.setImageTintList(ColorStateList.valueOf(accentLight));
        } else {
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageTintList(null);
            image.setImageBitmap(art);
        }
    }

    private static void setTextIfChanged(TextView view, String text) {
        if (!TextUtils.equals(text, view.getText())) view.setText(text);
    }

    private void updateQualityBadge(Quality selection) {
        qualityButton.setText(selection.label);
        qualityButton.setContentDescription("音质，" + selection.label);
        if (stageQualityButton != null) {
            stageQualityButton.setText(selection.label);
            stageQualityButton.setContentDescription("音质，" + selection.label);
        }
    }

    private Button textButton(String text, float size) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(size);
        button.setTextColor(primaryText);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setPadding(0, 0, 0, 0);
        button.setBackground(touchSurface(10));
        return button;
    }

    private Button navigationButton(String text, int icon) {
        Button button = textButton(text, 11f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, dp(4), 0, dp(2));
        button.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        button.setCompoundDrawablePadding(dp(1));
        return button;
    }

    private ImageButton iconButton(int icon, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(ColorStateList.valueOf(primaryText));
        button.setBackground(touchSurface(12));
        return button;
    }

    private ImageButton stageIconButton(int icon, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{getColor(R.color.disabled_content), primaryText}));
        button.setBackground(touchSurface(999));
        return button;
    }

    private ImageButton darkIconButton(int icon, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{0x42FFFFFF, 0xE6FFFFFF}));
        button.setBackground(darkTouchSurface(shaped(Color.TRANSPARENT, 999)));
        return button;
    }

    private RippleDrawable darkTouchSurface(GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, shaped(Color.WHITE, 999));
    }

    private RippleDrawable touchSurface(int radius) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.touch_ripple)), null, shaped(panelColor, radius));
    }

    private RippleDrawable touchSurface(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.touch_ripple)), shaped(fill, radius), null);
    }

    private RippleDrawable touchSurface(GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.touch_ripple)), content, null);
    }

    private ImageButton control(int icon, String description, boolean primary) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{getColor(R.color.disabled_content), primary ? Color.WHITE : primaryText}));
        button.setBackground(touchSurface(primary ? accentGradient(30) : outlined(panelColor, borderSubtle, 26)));
        button.setElevation(dp(primary ? 5 : 2));
        return button;
    }

    private TextView label(String text, float sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private GradientDrawable accentGradient(int radius) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{accentPrimary, accentSecondary});
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private GradientDrawable outlined(int fill, int stroke, int radius) {
        GradientDrawable drawable = shaped(fill, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private GradientDrawable shaped(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static String time(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
