package org.gdmusic.android;

import android.app.Activity;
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
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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

import com.google.common.util.concurrent.ListenableFuture;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;

public final class MainActivity extends Activity {
    private MusicViews views;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TrackSearch trackSearch = new TrackSearch();
    private String lastQuery = "";
    private final SourcePicker sourcePicker = new SourcePicker(this);
    private MusicSource source = MusicSource.NETEASE;
    private Quality quality = Quality.STANDARD;
    private List<MusicApi.Track> results = Collections.emptyList();
    private List<MusicApi.Track> visibleTracks = Collections.emptyList();
    private boolean showingFavorites;
    private String playingTrackKey = "";
    private String searchMessage = "搜索歌曲或歌手开始播放";
    private final ArtworkLoader artwork = new ArtworkLoader();
    private final ExecutorService libraryExecutor = Executors.newSingleThreadExecutor();
    private FavoriteMonitor favorites;
    private LibraryBackups backups;
    private LibraryTools libraryTools;
    private LocalLibraryScreen localLibrary;
    private ReleaseCheck updates;
    private Button playlistButton;
    private final Runnable snapshot = () -> saveBackup(false);
    private DiscoveryView discovery;
    private final Random random = new Random();
    private String artworkKey = "";
    private Future<?> artworkTask;
    private LyricsPane lyrics;
    private int detailTopColor = 0xFF1A1233;
    private int detailBottomColor = 0xFF0A090F;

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
        views = new MusicViews(this);
        source = MusicSource.fromId(MusicSettings.text(getPreferences(MODE_PRIVATE), "musicSource", ""),
                MusicSource.NETEASE);
        if (!MusicSource.ONLINE.contains(source)) source = MusicSource.KUGOU;
        quality = Quality.fromCode(MusicSettings.text(getPreferences(MODE_PRIVATE), "quality", ""));
        MusicApi.INSTANCE.health.setOrder(MusicSettings.text(getPreferences(MODE_PRIVATE), "sourceOrder", ""));

        favorites = new FavoriteMonitor(this, libraryExecutor, this::favoritesChanged, this::downloadStatusChanged);
        buildScreen();
        connectPlayer();
        backups = new LibraryBackups(getFilesDir(), FavoriteLibrary.prefs(this), getPreferences(MODE_PRIVATE), () -> {
            main.removeCallbacks(snapshot);
            main.postDelayed(snapshot, 800);
        });
        libraryTools = new LibraryTools(this, libraryExecutor, backups);
        localLibrary = new LocalLibraryScreen(this, libraryExecutor);
        updates = new ReleaseCheck(this);
        libraryExecutor.execute(() -> {
            try {
                if (backups.initialize()) main.post(() -> {
                    if (isDestroyed()) return;
                    notifyUser("本地资料异常，已从最近有效备份恢复");
                    recreate();
                });
            } catch (IOException | org.json.JSONException error) {
                notifyUser("本地资料无法备份，请到设置检查备份");
            }
        });
        refreshFavorites(true);
        if (saved != null) {
            String query = saved.getString("query", "");
            search.setText(saved.getString("input", query));
            if (!query.isEmpty()) searchFor(query, false);
            if (saved.getBoolean("lyricsPage")) showLyricsPage(true);
            else if (saved.getBoolean("libraryPage")) showLibraryPage(saved.getBoolean("favorites"));
            else showStagePage();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == LibraryTools.EXPORT || requestCode == LibraryTools.SYNC)
            libraryTools.document(requestCode, data.getData());
        else if (requestCode == LocalLibraryScreen.SCAN || requestCode == LocalLibraryScreen.STORE)
            localLibrary.result(requestCode, data.getData());
    }

    @Override protected void onStart() {
        super.onStart();
        main.post(refreshProgress);
        favorites.start();
        updates.start();
    }

    @Override protected void onStop() {
        updates.stop();
        main.removeCallbacks(refreshProgress);
        favorites.stop();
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
        favorites.close();
        main.removeCallbacks(snapshot);
        backups.close();
        updates.close();
        saveBackup(false);
        libraryExecutor.shutdown();
        trackSearch.close();
        lyrics.close();
        artwork.close();
        unregisterBackCallback();
        if (connection != null) MediaController.releaseFuture(connection);
        super.onDestroy();
    }

    private void buildScreen() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(views.pageColor);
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
        stagePage = views.column();
        rootLayout.addView(stagePage, new FrameLayout.LayoutParams(-1, -1));
        libraryPage = views.column();
        libraryPage.setBackgroundColor(views.pageColor);
        libraryPage.setVisibility(View.GONE);
        rootLayout.addView(libraryPage, new FrameLayout.LayoutParams(-1, -1));
        playerPage = views.column();
        playerPage.setVisibility(View.GONE);
        applyDetailBackdrop(null);
        rootLayout.addView(playerPage, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(views.dp(20), views.dp(12), views.dp(20), views.dp(10));
        brandLogo = new ImageView(this);
        brandLogo.setImageResource(R.drawable.brand_icon);
        brandLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        brandLogo.setBackground(views.shaped(0xFF180F2B, 8));
        brandLogo.setClipToOutline(true);
        brandLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(views.dp(28), views.dp(28));
        logoParams.setMarginEnd(views.dp(10));
        header.addView(brandLogo, logoParams);
        brand = views.label("GD Music", 22, views.primaryText, true);
        header.addView(brand, new LinearLayout.LayoutParams(-2, -2));
        View spacer = new View(this);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        playlistButton = new Button(this);
        playlistButton.setText("歌单");
        playlistButton.setTextColor(views.accentLight);
        playlistButton.setBackground(views.touchSurface(views.shaped(views.controlColor, 20)));
        playlistButton.setOnClickListener(v -> libraryTools.lists(null));
        var playlistParams = new LinearLayout.LayoutParams(views.dp(68), views.dp(38));
        playlistParams.setMarginEnd(views.dp(8));
        header.addView(playlistButton, playlistParams);
        sourceButton = new Button(this);
        sourceButton.setAllCaps(false);
        sourceButton.setTextColor(views.accentLight);
        sourceButton.setTextSize(13f);
        sourceButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        sourceButton.setSingleLine(true);
        sourceButton.setEllipsize(TextUtils.TruncateAt.END);
        sourceButton.setMinWidth(views.dp(86));
        sourceButton.setMaxWidth(views.dp(164));
        sourceButton.setPadding(views.dp(14), 0, views.dp(14), 0);
        sourceButton.setBackground(views.touchSurface(views.outlined(views.panelColor, views.borderSubtle, 20)));
        sourceButton.setOnClickListener(view -> {
            if (showingFavorites) showSettings();
            else selectSource();
        });
        header.addView(sourceButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(38)));
        updateSourceButton();
        libraryPage.addView(header);

        deleteOnUnlike = new Switch(this);
        deleteOnUnlike.setText("取消喜欢时自动删除本地音频");
        deleteOnUnlike.setTextSize(14);
        deleteOnUnlike.setTextColor(views.primaryText);
        deleteOnUnlike.setPadding(views.dp(20), 0, views.dp(20), 0);
        deleteOnUnlike.setMinHeight(views.dp(48));
        deleteOnUnlike.setSwitchPadding(views.dp(12));
        deleteOnUnlike.setChecked(MusicSettings.flag(getPreferences(MODE_PRIVATE), "deleteOnUnlike", false));
        deleteOnUnlike.setOnCheckedChangeListener((button, enabled) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean("deleteOnUnlike", enabled).apply());
        libraryPage.addView(deleteOnUnlike, new LinearLayout.LayoutParams(-1, -2));

        tabBar = new LinearLayout(this);
        tabBar.setBackgroundColor(views.pageColor);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setPadding(views.dp(16), views.dp(4), views.dp(16), views.dp(4));
        searchTab = views.navigationButton("发现", R.drawable.nav_home);
        searchTab.setOnClickListener(view -> {
            if (!showingFavorites && !lastQuery.isEmpty()) clearSearch();
            showLibraryPage(false);
        });
        Button stageTab = views.navigationButton("播放", R.drawable.nav_disc);
        stageTab.setTextColor(views.secondaryText);
        stageTab.setCompoundDrawableTintList(ColorStateList.valueOf(views.secondaryText));
        stageTab.setOnClickListener(view -> showStagePage());
        favoriteTab = views.navigationButton("我的", R.drawable.nav_person);
        favoriteTab.setOnClickListener(view -> showLibraryPage(true));
        tabBar.addView(searchTab, new LinearLayout.LayoutParams(0, views.dp(48), 1));
        tabBar.addView(stageTab, new LinearLayout.LayoutParams(0, views.dp(48), 1));
        tabBar.addView(favoriteTab, new LinearLayout.LayoutParams(0, views.dp(48), 1));

        LinearLayout form = new LinearLayout(this);
        searchForm = form;
        form.setGravity(Gravity.CENTER_VERTICAL);
        form.setPadding(views.dp(20), 0, views.dp(20), views.dp(8));
        search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(15.5f);
        search.setTextColor(views.primaryText);
        search.setHintTextColor(views.secondaryText);
        search.setHint("搜索歌曲或歌手");
        search.setContentDescription("搜索歌曲或歌手");
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(views.dp(14), 0, views.dp(12), 0);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.search_glyph, 0, 0, 0);
        search.setCompoundDrawableTintList(ColorStateList.valueOf(views.secondaryText));
        search.setCompoundDrawablePadding(views.dp(8));
        search.setBackground(views.outlined(views.panelColor, views.borderSubtle, 24));
        form.addView(search, new LinearLayout.LayoutParams(0, views.dp(46), 1));
        Button searchButton = new Button(this);
        searchButton.setText("搜索");
        searchButton.setTextColor(Color.WHITE);
        searchButton.setTextSize(14.5f);
        searchButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        searchButton.setBackground(views.touchSurface(views.accentGradient(24)));
        searchButton.setElevation(views.dp(2));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(views.dp(74), views.dp(46));
        searchParams.leftMargin = views.dp(8);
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
        statusRow.setPadding(views.dp(20), views.dp(10), views.dp(16), views.dp(6));
        searchStatus = views.label("", 18, views.primaryText, true);
        searchStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        searchStatus.setSingleLine(true);
        searchStatus.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(searchStatus, new LinearLayout.LayoutParams(0, -2, 1));
        clearSearchButton = views.textButton("返回发现", 12.5f);
        clearSearchButton.setTextColor(views.accentLight);
        clearSearchButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        clearSearchButton.setPadding(views.dp(12), 0, views.dp(12), 0);
        clearSearchButton.setBackground(views.touchSurface(views.outlined(views.accentSoft, views.borderAccent, 18)));
        clearSearchButton.setOnClickListener(view -> clearSearch());
        clearSearchButton.setVisibility(View.GONE);
        statusRow.addView(clearSearchButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(32)));
        libraryPage.addView(statusRow);

        discovery = new DiscoveryView(views, this::surprisePlay, this::onHeroSecondaryClick,
                flavor -> openFlavor(flavor, false), term -> {
                    search.setText(term);
                    submitSearch();
                });
        discoverView = discovery.build();
        libraryPage.addView(discoverView, new LinearLayout.LayoutParams(-1, 0, 1));

        list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(views.dp(4));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setClipToPadding(false);
        list.setPadding(views.dp(14), views.dp(2), views.dp(14), views.dp(10));
        list.setOnItemClickListener((parent, view, position, id) -> playResults(position));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            showSongActions(visibleTracks.get(position));
            return true;
        });
        libraryPage.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        libraryPage.addView(buildMiniPlayer());
        tabDivider = new View(this);
        tabDivider.setBackgroundColor(views.borderSubtle);
        libraryPage.addView(tabDivider, new LinearLayout.LayoutParams(-1, Math.max(1, views.dp(1))));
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
        miniPlayer = views.column();
        var tray = views.shaped(views.panelColor, 0);
        float radius = views.dp(20);
        tray.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        miniPlayer.setBackground(tray);
        miniPlayer.setClipToOutline(true);
        miniPlayer.setElevation(views.dp(6));
        miniProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setMax(1000);
        miniProgress.setProgressTintList(ColorStateList.valueOf(views.accentPrimary));
        miniProgress.setProgressBackgroundTintList(ColorStateList.valueOf(views.accentSoft));
        miniProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        miniPlayer.addView(miniProgress, new LinearLayout.LayoutParams(-1, views.dp(2)));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(views.dp(14), views.dp(5), views.dp(10), views.dp(5));
        miniTrack = new LinearLayout(this);
        miniTrack.setGravity(Gravity.CENTER_VERTICAL);
        miniTrack.setOnClickListener(view -> showStagePage());
        miniTrack.setFocusable(true);
        miniTrack.setMinimumHeight(views.dp(52));
        miniTrack.setBackground(views.touchSurface(12));
        miniCover = new ImageView(this);
        miniCover.setTag(8);
        setArtwork(miniCover, null, 10);
        miniTrack.addView(miniCover, new LinearLayout.LayoutParams(views.dp(44), views.dp(44)));
        LinearLayout names = views.column();
        names.setGravity(Gravity.CENTER_VERTICAL);
        names.setPadding(views.dp(11), 0, views.dp(5), 0);
        miniTitle = views.label("", 15, views.primaryText, true);
        miniDetail = views.label("", 12, views.secondaryText, false);
        for (TextView name : new TextView[]{miniTitle, miniDetail}) {
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            names.addView(name);
        }
        miniTrack.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(miniTrack, new LinearLayout.LayoutParams(0, -2, 1));
        miniHeart = views.iconButton(R.drawable.heart_off, "加入我的喜欢");
        miniHeart.setOnClickListener(view -> likeCurrent());
        miniPlay = views.iconButton(R.drawable.media_play, "播放");
        miniPlay.setOnClickListener(view -> togglePlayback());
        miniQueue = views.iconButton(R.drawable.media_queue, "播放队列");
        miniQueue.setOnClickListener(view -> showQueue());
        for (ImageButton action : new ImageButton[]{miniHeart, miniPlay, miniQueue}) {
            row.addView(action, new LinearLayout.LayoutParams(views.dp(48), views.dp(48)));
        }
        miniPlayer.addView(row);
        return miniPlayer;
    }

    private void buildStagePage() {
        // 一级页面顶栏（全局黑紫风格）：左侧「≡ 当前音源」，右侧「🔍 搜索」
        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(views.dp(20), views.dp(12), views.dp(20), views.dp(8));

        LinearLayout sourceTrigger = new LinearLayout(this);
        sourceTrigger.setGravity(Gravity.CENTER_VERTICAL);
        sourceTrigger.setPadding(views.dp(12), views.dp(8), views.dp(14), views.dp(8));
        sourceTrigger.setBackground(views.touchSurface(views.outlined(views.panelColor, views.borderSubtle, 20)));
        sourceTrigger.setClickable(true);
        sourceTrigger.setFocusable(true);
        sourceTrigger.setOnClickListener(view -> selectSource());
        ImageView menuIcon = new ImageView(this);
        menuIcon.setImageResource(R.drawable.nav_menu);
        menuIcon.setImageTintList(ColorStateList.valueOf(views.accentLight));
        menuIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(views.dp(18), views.dp(18));
        menuParams.setMarginEnd(views.dp(8));
        sourceTrigger.addView(menuIcon, menuParams);
        stageSourceLabel = views.label(source.label, 14.5f, views.primaryText, true);
        sourceTrigger.addView(stageSourceLabel);
        topBar.addView(sourceTrigger, new LinearLayout.LayoutParams(-2, views.dp(40)));

        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        ImageButton searchBtn = new ImageButton(this);
        searchBtn.setImageResource(R.drawable.search_glyph);
        searchBtn.setContentDescription("搜索音乐");
        searchBtn.setImageTintList(ColorStateList.valueOf(views.primaryText));
        searchBtn.setBackground(views.touchSurface(views.outlined(views.panelColor, views.borderSubtle, 999)));
        searchBtn.setOnClickListener(view -> {
            showLibraryPage(false);
            search.post(() -> {
                search.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            });
        });
        topBar.addView(searchBtn, new LinearLayout.LayoutParams(views.dp(40), views.dp(40)));
        stagePage.addView(topBar);

        // 中央大封面卡片区（黑紫星云渐变引导卡）
        FrameLayout coverArea = new FrameLayout(this);
        coverArea.setPadding(views.dp(24), views.dp(6), views.dp(24), views.dp(10));

        stageCover = new ImageView(this);
        stageCover.setTag(24);
        stageCover.setContentDescription("歌曲封面，点击进入全屏歌词");
        stageCover.setBackground(views.outlined(views.panelColor, views.borderSubtle, 24));
        stageCover.setClipToOutline(true);
        stageCover.setElevation(views.dp(10));
        stageCover.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) showLyricsPage(true);
            else surprisePlay();
        });
        setArtwork(stageCover, null, 44);
        coverArea.addView(stageCover, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));

        stageEmptyCard = views.column();
        stageEmptyCard.setGravity(Gravity.CENTER);
        stageEmptyCard.setPadding(views.dp(24), views.dp(24), views.dp(24), views.dp(24));
        GradientDrawable emptyBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{getColor(R.color.featured_background), getColor(R.color.featured_end)});
        emptyBg.setCornerRadius(views.dp(24));
        emptyBg.setStroke(views.dp(1), views.borderAccent);
        stageEmptyCard.setBackground(emptyBg);
        stageEmptyCard.setElevation(views.dp(4));

        ImageView emptyLogo = new ImageView(this);
        emptyLogo.setImageResource(R.drawable.brand_icon);
        emptyLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        emptyLogo.setBackground(views.shaped(0xFF180F2B, 16));
        emptyLogo.setClipToOutline(true);
        emptyLogo.setElevation(views.dp(4));
        emptyLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stageEmptyCard.addView(emptyLogo, new LinearLayout.LayoutParams(views.dp(60), views.dp(60)));
        TextView emptyHeading = views.label("今天想听点什么？", 20.5f, views.primaryText, true);
        LinearLayout.LayoutParams ehParams = new LinearLayout.LayoutParams(-2, -2);
        ehParams.topMargin = views.dp(16);
        stageEmptyCard.addView(emptyHeading, ehParams);
        TextView emptySub = views.label("点击随便听听，或进入发现搜歌", 13f, views.secondaryText, false);
        LinearLayout.LayoutParams esParams = new LinearLayout.LayoutParams(-2, -2);
        esParams.topMargin = views.dp(6);
        esParams.bottomMargin = views.dp(20);
        stageEmptyCard.addView(emptySub, esParams);
        Button emptyPlay = new Button(this);
        emptyPlay.setAllCaps(false);
        emptyPlay.setText("▶  随便听听");
        emptyPlay.setTextSize(14f);
        emptyPlay.setTextColor(Color.WHITE);
        emptyPlay.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        emptyPlay.setPadding(views.dp(24), 0, views.dp(24), 0);
        emptyPlay.setBackground(views.touchSurface(views.accentGradient(999)));
        emptyPlay.setElevation(views.dp(3));
        emptyPlay.setOnClickListener(view -> surprisePlay());
        stageEmptyCard.addView(emptyPlay, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(42)));
        coverArea.addView(stageEmptyCard, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));

        coverArea.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int side = Math.max(0, Math.min(Math.min(right - left - views.dp(48), bottom - top - views.dp(16)), views.dp(328)));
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
        LinearLayout lyricsPreview = views.column();
        lyricsPreview.setPadding(views.dp(24), views.dp(8), views.dp(24), views.dp(12));
        lyricsPreview.setBackground(views.touchSurface(14));
        lyricsPreview.setClickable(true);
        lyricsPreview.setFocusable(true);
        lyricsPreview.setContentDescription("点击进入全屏歌词");
        lyricsPreview.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) showLyricsPage(true);
        });
        stageLyricCurrent = views.label("点击进入全屏歌词", 15.5f, views.primaryText, true);
        stageLyricCurrent.setSingleLine(true);
        stageLyricCurrent.setEllipsize(TextUtils.TruncateAt.END);
        lyricsPreview.addView(stageLyricCurrent);
        stageLyricNext = views.label("", 13.5f, views.secondaryText, false);
        stageLyricNext.setSingleLine(true);
        stageLyricNext.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nextLyParams = new LinearLayout.LayoutParams(-1, -2);
        nextLyParams.topMargin = views.dp(4);
        lyricsPreview.addView(stageLyricNext, nextLyParams);
        stagePage.addView(lyricsPreview);

        // 歌曲标题 + 紧凑音质胶囊 + 歌手
        LinearLayout songInfo = views.column();
        songInfo.setPadding(views.dp(24), views.dp(2), views.dp(24), views.dp(8));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        stageTitle = views.label("未在播放", 22f, views.primaryText, true);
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
        stageQualityButton.setTextColor(views.accentLight);
        stageQualityButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        stageQualityButton.setPadding(views.dp(12), 0, views.dp(12), 0);
        stageQualityButton.setBackground(views.touchSurface(views.outlined(views.accentSoft, views.borderAccent, 999)));
        stageQualityButton.setOnClickListener(view -> chooseQuality());
        LinearLayout.LayoutParams sqParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(28));
        sqParams.setMarginStart(views.dp(10));
        titleRow.addView(stageQualityButton, sqParams);
        songInfo.addView(titleRow);
        stageArtist = views.label("点「发现」或「随便听听」开始播放", 13.5f, views.secondaryText, false);
        stageArtist.setSingleLine(true);
        stageArtist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams saParams = new LinearLayout.LayoutParams(-1, -2);
        saParams.topMargin = views.dp(3);
        songInfo.addView(stageArtist, saParams);
        stagePage.addView(songInfo);

        // 真实功能图标行：喜欢 / 上一首 / 下一首 / 播放队列
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(views.dp(16), views.dp(2), views.dp(16), views.dp(2));
        stageHeart = views.stageIconButton(R.drawable.heart_off, "加入我的喜欢");
        stageHeart.setOnClickListener(view -> likeCurrent());
        actions.addView(stageHeart, new LinearLayout.LayoutParams(views.dp(46), views.dp(46)));
        stagePrev = views.stageIconButton(R.drawable.media_previous, "上一首");
        stagePrev.setOnClickListener(view -> step(false));
        LinearLayout.LayoutParams spParams = new LinearLayout.LayoutParams(views.dp(46), views.dp(46));
        spParams.setMarginStart(views.dp(10));
        actions.addView(stagePrev, spParams);
        stageNext = views.stageIconButton(R.drawable.media_next, "下一首");
        stageNext.setOnClickListener(view -> step(true));
        LinearLayout.LayoutParams snParams = new LinearLayout.LayoutParams(views.dp(46), views.dp(46));
        snParams.setMarginStart(views.dp(10));
        actions.addView(stageNext, snParams);
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ImageButton stageQueue = views.stageIconButton(R.drawable.media_queue, "播放队列");
        stageQueue.setOnClickListener(view -> showQueue());
        actions.addView(stageQueue, new LinearLayout.LayoutParams(views.dp(46), views.dp(46)));
        stagePage.addView(actions);

        // 进度条
        LinearLayout progress = new LinearLayout(this);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        progress.setPadding(views.dp(22), 0, views.dp(22), views.dp(4));
        stageElapsed = views.label("0:00", 11.5f, views.secondaryText, false);
        progress.addView(stageElapsed, new LinearLayout.LayoutParams(views.dp(38), -2));
        stageSeek = new SeekBar(this);
        stageSeek.setContentDescription("播放进度");
        stageSeek.setMax(1000);
        stageSeek.setProgressTintList(ColorStateList.valueOf(views.accentPrimary));
        stageSeek.setThumbTintList(ColorStateList.valueOf(views.accentLight));
        stageSeek.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF282240));
        progress.addView(stageSeek, new LinearLayout.LayoutParams(0, views.dp(32), 1));
        stageTotal = views.label("0:00", 11.5f, views.secondaryText, false);
        stageTotal.setGravity(Gravity.END);
        progress.addView(stageTotal, new LinearLayout.LayoutParams(views.dp(38), -2));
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
        stageNavDivider.setBackgroundColor(views.borderSubtle);
        stagePage.addView(stageNavDivider, new LinearLayout.LayoutParams(-1, Math.max(1, views.dp(1))));

        // 底部导航栏：与发现/我的页完全对齐同位置同样式（发现 · 中央音浪能量环 · 我的）
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setBackgroundColor(views.pageColor);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setClipChildren(false);
        bottomBar.setPadding(views.dp(16), views.dp(4), views.dp(16), views.dp(4));

        Button discoverNav = views.navigationButton("发现", R.drawable.nav_home);
        discoverNav.setTextColor(views.secondaryText);
        discoverNav.setCompoundDrawableTintList(ColorStateList.valueOf(views.secondaryText));
        discoverNav.setOnClickListener(view -> showLibraryPage(false));
        bottomBar.addView(discoverNav, new LinearLayout.LayoutParams(0, views.dp(48), 1));

        FrameLayout centerPlaySlot = new FrameLayout(this);
        centerPlaySlot.setClipChildren(false);
        stagePlay = new ImageButton(this);
        stagePlay.setImageResource(R.drawable.media_play);
        stagePlay.setContentDescription("播放");
        stagePlay.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        stagePlay.setPadding(views.dp(11), views.dp(11), views.dp(11), views.dp(11));
        stagePlay.setImageTintList(ColorStateList.valueOf(views.accentLight));
        GradientDrawable stagePlayBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF281C52, 0xFF100D1D});
        stagePlayBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        stagePlayBg.setGradientCenter(0.32f, 0.28f);
        stagePlayBg.setGradientRadius(views.dp(38));
        stagePlayBg.setCornerRadius(views.dp(999));
        stagePlayBg.setStroke(views.dp(2), views.accentPrimary);
        stagePlay.setBackground(views.touchSurface(stagePlayBg));
        stagePlay.setElevation(views.dp(8));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            stagePlay.setOutlineSpotShadowColor(views.accentPrimary);
            stagePlay.setOutlineAmbientShadowColor(views.accentPrimary);
        }
        stagePlay.setOnClickListener(view -> {
            if (player != null && player.getCurrentMediaItem() != null) togglePlayback();
            else surprisePlay();
        });
        centerPlaySlot.addView(stagePlay, new FrameLayout.LayoutParams(views.dp(46), views.dp(46), Gravity.CENTER));
        bottomBar.addView(centerPlaySlot, new LinearLayout.LayoutParams(0, views.dp(48), 1));

        Button mineNav = views.navigationButton("我的", R.drawable.nav_person);
        mineNav.setTextColor(views.secondaryText);
        mineNav.setCompoundDrawableTintList(ColorStateList.valueOf(views.secondaryText));
        mineNav.setOnClickListener(view -> showLibraryPage(true));
        bottomBar.addView(mineNav, new LinearLayout.LayoutParams(0, views.dp(48), 1));

        stagePage.addView(bottomBar);
    }

    private void buildMusicDetailPage() {
        // 顶部返回与队列按钮
        LinearLayout topBar = new LinearLayout(this);
        topBar.setPadding(views.dp(12), views.dp(8), views.dp(12), views.dp(4));
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton back = views.darkIconButton(R.drawable.nav_back, "返回");
        back.setOnClickListener(view -> showLyricsPage(false));
        topBar.addView(back, new LinearLayout.LayoutParams(views.dp(44), views.dp(44)));
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ImageButton queue = views.darkIconButton(R.drawable.media_queue, "播放队列");
        queue.setOnClickListener(view -> showQueue());
        topBar.addView(queue, new LinearLayout.LayoutParams(views.dp(44), views.dp(44)));
        playerPage.addView(topBar);

        // 紧凑歌曲信息栏：封面 + 歌名/歌手 + 播放/暂停圆钮
        LinearLayout songCard = new LinearLayout(this);
        songCard.setGravity(Gravity.CENTER_VERTICAL);
        songCard.setPadding(views.dp(22), views.dp(4), views.dp(22), views.dp(14));

        playerCover = new ImageView(this);
        playerCover.setTag(12);
        playerCover.setBackground(views.outlined(0xFF2B2440, 0x2AFFFFFF, 12));
        playerCover.setClipToOutline(true);
        playerCover.setElevation(views.dp(6));
        playerCover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setArtwork(playerCover, null, 14);
        songCard.addView(playerCover, new LinearLayout.LayoutParams(views.dp(56), views.dp(56)));

        LinearLayout meta = views.column();
        meta.setPadding(views.dp(14), 0, views.dp(12), 0);
        title = views.label("未在播放", 19f, Color.WHITE, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);
        detail = views.label("", 13.5f, 0xA8FFFFFF, false);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = views.dp(3);
        meta.addView(detail, detailParams);
        songCard.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));

        play = new ImageButton(this);
        play.setImageResource(R.drawable.media_play);
        play.setContentDescription("播放");
        play.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{0x4DFFFFFF, Color.WHITE}));
        play.setBackground(views.darkTouchSurface(views.outlined(0x24FFFFFF, 0x2EFFFFFF, 999)));
        play.setOnClickListener(view -> togglePlayback());
        songCard.addView(play, new LinearLayout.LayoutParams(views.dp(44), views.dp(44)));
        playerPage.addView(songCard);

        // 沉浸式双语滚动歌词区
        lyrics = new LyricsPane(views, stageLyricCurrent, stageLyricNext, () -> player, this::updateTrackArtwork);
        FrameLayout lyricsArea = lyrics.build();
        playerPage.addView(lyricsArea, new LinearLayout.LayoutParams(-1, 0, 1));

        // 底部播放进度与真实功能控制栏
        LinearLayout bottomDock = views.column();
        bottomDock.setPadding(views.dp(22), views.dp(6), views.dp(22), views.dp(14));

        LinearLayout progress = new LinearLayout(this);
        progress.setGravity(Gravity.CENTER_VERTICAL);
        elapsed = views.label("0:00", 11.5f, 0x8CFFFFFF, false);
        progress.addView(elapsed, new LinearLayout.LayoutParams(views.dp(40), -2));
        seek = new SeekBar(this);
        seek.setContentDescription("播放进度");
        seek.setMax(1000);
        seek.setProgressTintList(ColorStateList.valueOf(0xFFC4B5FD));
        seek.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x2EFFFFFF));
        progress.addView(seek, new LinearLayout.LayoutParams(0, views.dp(36), 1));
        total = views.label("0:00", 11.5f, 0x8CFFFFFF, false);
        total.setGravity(Gravity.END);
        progress.addView(total, new LinearLayout.LayoutParams(views.dp(40), -2));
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
        actionRow.setPadding(0, views.dp(4), 0, 0);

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
        qualityButton.setPadding(views.dp(12), 0, views.dp(12), 0);
        qualityButton.setBackground(views.darkTouchSurface(views.outlined(0x1CFFFFFF, 0x2AFFFFFF, 10)));
        qualityButton.setOnClickListener(view -> chooseQuality());
        actionRow.addView(qualityButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(34)));

        actionRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        previous = views.darkIconButton(R.drawable.media_previous, "上一首");
        previous.setOnClickListener(view -> step(false));
        actionRow.addView(previous, new LinearLayout.LayoutParams(views.dp(46), views.dp(46)));

        next = views.darkIconButton(R.drawable.media_next, "下一首");
        next.setOnClickListener(view -> step(true));
        LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(views.dp(46), views.dp(46));
        nextParams.setMarginStart(views.dp(6));
        actionRow.addView(next, nextParams);

        heart = views.darkIconButton(R.drawable.heart_off, "加入我的喜欢");
        heart.setOnClickListener(view -> likeCurrent());
        LinearLayout.LayoutParams heartParams = new LinearLayout.LayoutParams(views.dp(46), views.dp(46));
        heartParams.setMarginStart(views.dp(6));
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
            lyrics.show();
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
        int top = useDetailTop ? detailTopColor : views.pageColor;
        if (rootLayout != null) {
            rootLayout.setBackgroundColor(views.pageColor);
        }
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(android.os.Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : top);
        window.setNavigationBarColor(views.pageColor);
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
        int bottom = views.pageColor;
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
        if (!favorites.entries().isEmpty()) {
            showLibrary(true);
            if (!visibleTracks.isEmpty()) {
                playResults(random.nextInt(visibleTracks.size()));
            }
            return;
        }
        search.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
    }

    private void submitSearch() {
        String query = search.getText().toString().trim();
        if (query.isEmpty()) {
            clearSearch();
            return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
        discovery.recordSearchHistory(query);
        searchFor(query, false);
    }

    private void clearSearch() {
        trackSearch.cancel();
        lastQuery = "";
        results = Collections.emptyList();
        search.setText("");
        search.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        if (!showingFavorites) renderLibrary();
    }

    private void searchFor(String query, boolean autoPlay) {
        lastQuery = query;
        results = Collections.emptyList();
        searchMessage = "正在搜索 " + source.label + "…";
        if (!showingFavorites) renderLibrary();
        trackSearch.start(this, source, query, (found, message) -> {
            results = found;
            searchMessage = message;
            if (!showingFavorites) renderLibrary();
            if (autoPlay && !found.isEmpty()) playQueue(found, random.nextInt(Math.min(6, found.size())), false);
        });
    }

    private void selectSource() {
        sourcePicker.select(source, next -> {
            source = next;
            updateSourceButton();
            if (!search.getText().toString().trim().isEmpty()) submitSearch();
            else clearSearch();
        });
    }

    private void updateSourceButton() {
        sourceButton.setText(showingFavorites ? "设置" : source.label + " ▾");
        sourceButton.setContentDescription(showingFavorites ? "设置" : "音源：" + source.label);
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
        playlistButton.setVisibility(favorites ? View.VISIBLE : View.GONE);
        updateSourceButton();
        searchTab.setSelected(!favorites);
        favoriteTab.setSelected(favorites);
        searchTab.setTextColor(favorites ? views.secondaryText : views.accentLight);
        favoriteTab.setTextColor(favorites ? views.accentLight : views.secondaryText);
        searchTab.setTypeface(Typeface.DEFAULT, favorites ? Typeface.NORMAL : Typeface.BOLD);
        favoriteTab.setTypeface(Typeface.DEFAULT, favorites ? Typeface.BOLD : Typeface.NORMAL);
        searchTab.setCompoundDrawableTintList(ColorStateList.valueOf(favorites ? views.secondaryText : views.accentLight));
        favoriteTab.setCompoundDrawableTintList(ColorStateList.valueOf(favorites ? views.accentLight : views.secondaryText));
        renderLibrary();
    }

    private void showSettings() {
        SettingsScreen screen = new SettingsScreen(this);
        screen.section("播放偏好");
        screen.action("首选音质", quality.label + " · " + quality.format, this::chooseQuality);
        new PlaybackOptionsScreen(this).settings(screen);
        screen.action("音源管理", "查看各平台的搜索和播放状态", this::selectSource);
        screen.action("自动换源", MusicSettings.text(getPreferences(MODE_PRIVATE), "sourceOrder", "").isEmpty()
                ? "智能排序" : "自定义优先级", sourcePicker::editSourceOrder);
        screen.section("本地音乐");
        localLibrary.settings(screen);
        var prefs = getPreferences(MODE_PRIVATE);
        screen.toggle("自动下载最高音质", "新收藏优先下载 24bit 无损，缺少该音质时逐级降低。关闭后按点喜欢时的播放音质下载。",
                MusicSettings.flag(prefs, "autoDownloadHighest", true),
                enabled -> prefs.edit().putBoolean("autoDownloadHighest", enabled).apply());
        screen.toggle("取消喜欢时删除本地音频", "保留导入的原文件", deleteOnUnlike.isChecked(), deleteOnUnlike::setChecked);
        screen.section("资料管理");
        libraryTools.settings(screen);
        screen.action("立即备份", "收藏、歌单和设置变更后自动备份，保留最近 16 份", () -> saveBackup(true));
        screen.action("恢复备份", "恢复前先保存当前资料，保留本机音频", this::chooseBackup);
        updates.settings(screen);
        screen.show();
    }

    void notifyUser(String message) {
        main.post(() -> {
            if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private void saveBackup(boolean force) {
        libraryExecutor.execute(() -> {
            try {
                backups.backup(force);
                if (force) notifyUser("已保存本机备份");
            } catch (IOException | org.json.JSONException error) { notifyUser("备份失败，原有资料保留"); }
        });
    }

    private void chooseBackup() {
        libraryExecutor.execute(() -> {
            List<String> ids = backups.available();
            if (ids.isEmpty()) { notifyUser("暂无可恢复的备份"); return; }
            var formatter = java.text.DateFormat.getDateTimeInstance();
            String[] labels = new String[ids.size()];
            for (int i = 0; i < ids.size(); i++) labels[i] = formatter.format(new java.util.Date(BackupFiles.date(ids.get(i))));
            main.post(() -> {
                if (isDestroyed()) return;
                showOptionSheet("恢复本机备份", labels, null, -1, index -> new android.app.AlertDialog.Builder(this)
                        .setTitle("恢复 " + labels[index] + " 的资料？")
                        .setMessage("先备份现有资料，再替换收藏、歌单和设置。音频文件会保留。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("恢复", (dialog, button) -> libraryExecutor.execute(() -> {
                            try {
                                backups.restore(ids.get(index));
                                main.post(() -> { if (!isDestroyed()) recreate(); });
                            } catch (IOException | org.json.JSONException e) { notifyUser("恢复失败，请检查备份及存储空间"); }
                        })).show());
            });
        });
    }

    void refreshFavorites(boolean resume) {
        favorites.refresh(resume);
    }

    private void favoritesChanged() {
        if (showingFavorites || lastQuery.isEmpty()) renderLibrary();
        updateHeart();
    }

    private void downloadStatusChanged() {
        if (showingFavorites && list.getAdapter() instanceof ArrayAdapter<?> adapter) adapter.notifyDataSetChanged();
    }

    private void renderLibrary() {
        boolean discoverMode = !showingFavorites && lastQuery.isEmpty();
        discovery.setHasFavorites(!favorites.entries().isEmpty());
        discoverView.setVisibility(discoverMode ? View.VISIBLE : View.GONE);
        statusRow.setVisibility(discoverMode ? View.GONE : View.VISIBLE);
        list.setVisibility(discoverMode ? View.GONE : View.VISIBLE);
        clearSearchButton.setVisibility(!showingFavorites && !lastQuery.isEmpty() ? View.VISIBLE : View.GONE);

        if (discoverMode) {
            visibleTracks = Collections.emptyList();
            return;
        }
        if (showingFavorites) {
            visibleTracks = new ArrayList<>();
            for (var entry : favorites.entries()) visibleTracks.add(entry.track());
            searchStatus.setText(!favorites.loaded() ? "正在读取收藏…" : visibleTracks.isEmpty()
                    ? "我的喜欢 · 暂无收藏" : "我的喜欢 · " + visibleTracks.size() + " 首");
        } else {
            visibleTracks = results;
            searchStatus.setText(searchMessage);
        }
        searchStatus.setTextSize(showingFavorites ? 19 : 13.5f);
        searchStatus.setTextColor(showingFavorites ? views.primaryText : views.secondaryText);
        searchStatus.setTypeface(Typeface.DEFAULT, showingFavorites ? Typeface.BOLD : Typeface.NORMAL);
        list.setAdapter(new SongAdapter(views, visibleTracks, showingFavorites ? favorites : null, () -> playingTrackKey));
    }

    void showSongActions(MusicApi.Track track) {
        String key = FavoriteLibrary.key(track.source(), track.id());
        var entry = FavoriteLibrary.get(this, key);
        String page = PlatformCatalog.platformPage(track.source(), track.id());
        List<String> actions = new ArrayList<>();
        actions.add(entry == null ? "加入我的喜欢" : "移出我的喜欢");
        boolean canRetry = favorites.canRetry(key, entry);
        if (canRetry) actions.add("重试下载");
        if (!page.isEmpty()) actions.add("在原平台打开");
        actions.add("加入歌单");
        showOptionSheet(track.title(), actions.toArray(new String[0]), null, -1, index -> {
            if (index == 0) toggleFavorite(track);
            else if (index == actions.size() - 1) libraryTools.lists(track);
            else if (index == 1 && canRetry) FavoriteLibrary.retry(this, track, entry.downloadQuality());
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
            if (track.source() != MusicSource.LOCAL && deleteOnUnlike.isChecked()) {
                var app = getApplicationContext();
                libraryExecutor.execute(() -> {
                    if (!StoredAudio.remove(app, key)) notifyUser("已保留无法验证或已修改的文件");
                });
            }
            Toast.makeText(this, cleaned ? "已移出我的喜欢" : "已移出我的喜欢，部分本地音频未能删除",
                    Toast.LENGTH_SHORT).show();
        } else {
            FavoriteLibrary.add(this, track, quality, MusicSettings.flag(getPreferences(MODE_PRIVATE), "autoDownloadHighest", true));
            Toast.makeText(this, track.restricted() ? "已收藏 · 受限歌曲不自动下载"
                    : track.source() == MusicSource.LOCAL ? "已收藏本地音乐"
                    : track.source().streamOnly() ? "已收藏 · 仅在线播放" : "已收藏 · 自动下载到本地",
                    Toast.LENGTH_SHORT).show();
        }
        refreshFavorites(false);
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
                MusicApi.Track track = TrackMedia.original(item);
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

    void showOptionSheet(String heading, String[] labels, String[] subtitles, int selectedIndex, IntConsumer onSelect) {
        new OptionSheet(views).show(heading, labels, subtitles, selectedIndex, onSelect);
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

    void playQueue(List<MusicApi.Track> tracks, int position, boolean fromFavorites) {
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
                requested = favorites.quality(key, quality);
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
            String artist = message.isEmpty() ? "未知歌手" : message;
            String info = StreamInfo.describe(player);
            stageArtist.setText(info.isEmpty() ? artist : artist + " · " + info);
            stageArtist.setContentDescription(stageArtist.getText());
            stageArtist.setOnClickListener(v -> Toast.makeText(this, stageArtist.getText(), Toast.LENGTH_LONG).show());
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
        stagePlay.setImageTintList(canPause ? null : ColorStateList.valueOf(views.accentLight));
        stagePlay.setContentDescription(canPause ? "暂停" : "播放");
        MusicApi.Track track = hasSong ? TrackMedia.read(player.getCurrentMediaItem()) : null;
        String activeKey = track == null ? "" : TrackMedia.libraryId(player.getCurrentMediaItem());
        if (!playingTrackKey.equals(activeKey)) {
            playingTrackKey = activeKey;
            if (list.getAdapter() instanceof ArrayAdapter<?> adapter) adapter.notifyDataSetChanged();
        }
        // 先让播放器拿到地址，避免封面和歌词抢占播放请求。
        boolean ready = track != null && player.getPlaybackState() == Player.STATE_READY;
        lyrics.bind(track, ready);
        updateProgress();
    }

    private void updateProgress() {
        long duration = player == null ? 0 : Math.max(0, player.getDuration());
        long position = player == null ? 0 : player.getCurrentPosition();
        String totalText = time(duration);
        MusicViews.setTextIfChanged(total, totalText);
        MusicViews.setTextIfChanged(stageTotal, totalText);
        boolean seekable = duration > 0 && player.isCurrentMediaItemSeekable();
        seek.setEnabled(seekable);
        stageSeek.setEnabled(seekable);
        int progress = duration > 0 ? (int) (position * seek.getMax() / duration) : 0;
        if (miniProgress.getProgress() != progress) miniProgress.setProgress(progress);
        if (!dragging) {
            String elapsedText = time(position);
            MusicViews.setTextIfChanged(elapsed, elapsedText);
            MusicViews.setTextIfChanged(stageElapsed, elapsedText);
            if (seek.getProgress() != progress) seek.setProgress(progress);
            if (stageSeek.getProgress() != progress) stageSeek.setProgress(progress);
        }
        lyrics.syncDetailLyricProgress(position);
    }

    private void updateHeart() {
        MusicApi.Track track = player == null ? null : TrackMedia.original(player.getCurrentMediaItem());
        boolean liked = track != null && FavoriteLibrary.get(this, FavoriteLibrary.key(track.source(), track.id())) != null;
        heart.setImageResource(liked ? R.drawable.heart_on : R.drawable.heart_off);
        heart.setImageTintList(ColorStateList.valueOf(liked ? 0xFFFF5C8A : 0xE0FFFFFF));
        heart.setContentDescription(liked ? "移出我的喜欢" : "加入我的喜欢");
        for (ImageButton btn : new ImageButton[]{miniHeart, stageHeart}) {
            btn.setImageResource(liked ? R.drawable.heart_on : R.drawable.heart_off);
            btn.setImageTintList(ColorStateList.valueOf(liked ? views.heartActive : views.secondaryText));
            btn.setContentDescription(liked ? "移出我的喜欢" : "加入我的喜欢");
        }
    }

    private void likeCurrent() {
        MusicApi.Track track = player == null ? null : TrackMedia.original(player.getCurrentMediaItem());
        if (track != null) toggleFavorite(track);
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
            image.setBackground(views.shaped(views.controlColor, (int) image.getTag()));
            image.setClipToOutline(true);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        int inset = art == null ? views.dp(pad) : 0;
        image.setPadding(inset, inset, inset, inset);
        if (art == null) {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setImageResource(R.drawable.music_note);
            image.setImageTintList(ColorStateList.valueOf(views.accentLight));
        } else {
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageTintList(null);
            image.setImageBitmap(art);
        }
    }

    private void updateQualityBadge(Quality selection) {
        qualityButton.setText(selection.label);
        qualityButton.setContentDescription("音质，" + selection.label);
        if (stageQualityButton != null) {
            stageQualityButton.setText(selection.label);
            stageQualityButton.setContentDescription("音质，" + selection.label);
        }
    }

    private static String time(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
