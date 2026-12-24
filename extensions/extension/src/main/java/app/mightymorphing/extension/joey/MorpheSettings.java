package app.mightymorphing.extension.joey;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PorterDuff;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Proxy;

/**
 * Adds the Morphe Settings row at the top of Joey's Content section.
 */
public final class MorpheSettings {
    private static final String PREFS = "mighty_morphing";
    private static final String ROW = "morphe_settings";
    private static final String KEY_RESIZE = "comment_resize";
    private static final String KEY_INVISIBLE = "comment_resize_invisible";
    private static final String KEY_SIZE = "comment_size";
    private static final String KEY_INLINE = "comment_inline";
    private static final String KEY_PROFILE = "comment_profile_inline";
    private static final String KEY_AUTOPLAY = "comment_autoplay";
    private static final String KEY_DOWNLOAD_GIF = "comment_download_gif";
    private static final String KEY_YOUTUBE_INLINE = "comment_youtube_inline";
    private static final String KEY_YT_EXO = "youtube_exoplayer";
    private static final String KEY_YT_FEED_AUTOPLAY = "youtube_exoplayer_feed_autoplay";
    private static final String KEY_YT_QUALITY = "youtube_exoplayer_quality";
    private static final String KEY_LIMIT = "comment_media_limit_mb";
    private static final String KEY_LINK_PREVIEW_LIMIT = "link_preview_limit";
    private static final String KEY_TOOLTIPS = "tooltips_disabled";
    private static final String KEY_UNDELETE = "undelete_arctic_shift";
    static final String KEY_DEFER_COMMENTS = "defer_neighbour_comments";
    static final String KEY_WAIT_RATE_LIMIT = "wait_out_rate_limit";
    private static final int ACCENT = 0xFFF0A202;

    static final int SIZE_SMALL = 160;
    private static final int SIZE_MEDIUM = 240;
    private static final int SIZE_LARGE = 320;

    private static boolean mediaControls;
    private static boolean backupControls;
    private static boolean showHideControls;
    private static boolean modernUiControls;
    private static boolean undeleteControls;
    private static boolean rateLimitControls;
    private static boolean mediaEnhancementControls;
    private static boolean linkPreviewControls;
    private static boolean youtubePlayerControls;

    private static volatile Boolean sResizeEnabled;
    private static volatile Boolean sInvisibleHand;
    private static volatile Boolean sInlineComments;
    private static volatile Boolean sAutoplay;
    private static volatile Boolean sYoutubeExoPlayer;
    private static volatile Boolean sYoutubeFeedAutoplay;
    private static volatile boolean sPrefsWatched;
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFS_WATCH =
            (sp, key) -> clearCache(key);

    private MorpheSettings() {
    }

    public static void enableMedia() {
        mediaControls = true;
    }

    public static void enableBackup() {
        backupControls = true;
    }

    /** Shared media hooks are patched (Modern UI or Media enhancements). */
    public static void enableMediaEnhancements() {
        mediaEnhancementControls = true;
    }

    public static boolean mediaEnhancementControls() {
        return mediaEnhancementControls;
    }

    public static void enableRateLimit() {
        rateLimitControls = true;
    }

    public static boolean rateLimitControls() {
        return rateLimitControls;
    }

    /** Neighbouring posts in the pager load their comments only once they are on screen. Off by default. */
    public static boolean deferComments(Context context) {
        return prefs(context).getBoolean(KEY_DEFER_COMMENTS, false);
    }

    /** Wait out Reddit's rate limit: say how long, and stop retrying until then. Off by default. */
    public static boolean waitOutRateLimit(Context context) {
        return context != null && prefs(context).getBoolean(KEY_WAIT_RATE_LIMIT, false);
    }

    /** Same, for hooks that have no context to hand. */
    public static boolean waitOutRateLimit() {
        return waitOutRateLimit(ModernUi.getContext());
    }

    public static void saveWaitOutRateLimit(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_WAIT_RATE_LIMIT, on).apply();
    }

    public static void saveDeferComments(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_DEFER_COMMENTS, on).apply();
    }

    public static void enableUndelete() {
        undeleteControls = true;
    }

    public static boolean undeleteControls() {
        return undeleteControls;
    }

    /** Restore via Arctic Shift. Off until turned on; it only ever fetches on a tap. */
    public static boolean undelete(Context context) {
        return prefs(context).getBoolean(KEY_UNDELETE, false);
    }

    public static void saveUndelete(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_UNDELETE, on).apply();
        Undelete.setEnabled(on);
    }

    public static void enableShowHide() {
        showHideControls = true;
    }

    public static void enableModernUi() {
        modernUiControls = true;
        ModernUi.enableControls();
    }

    public static boolean pictureControls() {
        return mediaControls;
    }

    public static boolean backupControls() {
        return backupControls;
    }

    public static boolean showHideControls() {
        return showHideControls;
    }

    public static boolean modernUiControls() {
        return modernUiControls;
    }

    public static void enableLinkPreviews() {
        linkPreviewControls = true;
    }

    public static boolean linkPreviewControls() {
        return linkPreviewControls;
    }

    public static void enableYouTubePlayer() {
        youtubePlayerControls = true;
    }

    public static boolean youtubePlayerControls() {
        return youtubePlayerControls;
    }

    public static void attach(Activity activity) {
        if (modernUiControls && ModernUi.isModernUiEnabled(activity)) {
            try {
                int themeSettingId = activity.getResources().getIdentifier(
                        "setting_item_theme_clickable", "id", activity.getPackageName());
                if (themeSettingId != 0) {
                    View themeSetting = activity.findViewById(themeSettingId);
                    if (themeSetting != null) {
                        themeSetting.setVisibility(View.GONE);
                    }
                }
                int postTypeId = activity.getResources().getIdentifier(
                        "post_type_clickable", "id", activity.getPackageName());
                if (postTypeId != 0) {
                    View postType = activity.findViewById(postTypeId);
                    if (postType != null) postType.setVisibility(View.GONE);
                }
            } catch (Throwable ignored) {
            }
        }

        if (!mediaControls && !backupControls && !showHideControls && !modernUiControls
                && !undeleteControls && !rateLimitControls && !linkPreviewControls
                && !youtubePlayerControls) return;
        try {
            int id = activity.getResources().getIdentifier(
                    "setting_item_comments_clickable", "id", activity.getPackageName());
            if (id == 0) return;
            View comments = activity.findViewById(id);
            if (!(comments instanceof ViewGroup) || !(comments.getParent() instanceof ViewGroup)) return;
            ViewGroup rowSample = (ViewGroup) comments;
            ViewGroup parent = (ViewGroup) comments.getParent();
            if (parent.findViewWithTag(ROW) != null) return;

            View iconSample = rowSample.getChildCount() > 0 ? rowSample.getChildAt(0) : null;
            TextView textSample = firstText(rowSample);

            LinearLayout row = new LinearLayout(activity);
            row.setTag(ROW);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(copyParams(comments.getLayoutParams()));
            row.setPadding(comments.getPaddingLeft(), comments.getPaddingTop(),
                    comments.getPaddingRight(), comments.getPaddingBottom());
            row.setMinimumHeight(comments.getMinimumHeight());
            row.setBackground(comments.getBackground());
            row.setClickable(true);
            row.setFocusable(true);

            ImageView icon = new ImageView(activity);
            icon.setLayoutParams(copyParams(iconSample == null ? null : iconSample.getLayoutParams()));
            int drawable = activity.getResources().getIdentifier(
                    "alien", "drawable", activity.getPackageName());
            if (drawable != 0) icon.setImageResource(drawable);
            icon.setColorFilter(ACCENT, PorterDuff.Mode.SRC_IN);
            row.addView(icon);

            TextView label = new TextView(activity);
            label.setText("Morphe Settings");
            label.setLayoutParams(copyParams(textSample == null ? null : textSample.getLayoutParams()));
            if (textSample != null) {
                label.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSample.getTextSize());
                label.setTextColor(textSample.getCurrentTextColor());
                label.setTypeface(textSample.getTypeface());
                label.setGravity(textSample.getGravity());
            }
            row.addView(label);
            row.setOnClickListener(v -> open(activity));
            parent.addView(row, 1);
        } catch (Throwable ignored) {
        }
    }

    public static boolean resizeEnabled(Context context) {
        Boolean cached = sResizeEnabled;
        if (cached != null) return cached;
        if (context == null) return false;
        boolean value = watchedPrefs(context).getBoolean(KEY_RESIZE, false);
        sResizeEnabled = value;
        return value;
    }

    public static boolean invisibleHand(Context context) {
        Boolean cached = sInvisibleHand;
        if (cached != null) return cached;
        if (context == null) return false;
        boolean value = watchedPrefs(context).getBoolean(KEY_INVISIBLE, false);
        sInvisibleHand = value;
        return value;
    }

    public static int sizeDp(Context context) {
        switch (prefs(context).getInt(KEY_SIZE, 0)) {
            case 1:
                return SIZE_MEDIUM;
            case 2:
                return SIZE_LARGE;
            default:
                return SIZE_SMALL;
        }
    }

    public static int sizeIndex(Context context) {
        return prefs(context).getInt(KEY_SIZE, 0);
    }

    public static boolean inlineComments(Context context) {
        Boolean cached = sInlineComments;
        if (cached != null) return cached;
        if (context == null) return true;
        boolean value = watchedPrefs(context).getBoolean(KEY_INLINE, true);
        sInlineComments = value;
        return value;
    }

    /** Profile comments follow this only while inline previews are on. */
    public static boolean profileComments(Context context) {
        return inlineComments(context) && prefs(context).getBoolean(KEY_PROFILE, true);
    }

    public static boolean profileCommentsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_PROFILE, true);
    }

    /** Asked on every comment bind, so the application context comes from ModernUi's kept reference. */
    public static boolean inlineComments() {
        Context app = ModernUi.getContext();
        return app == null || inlineComments(app);
    }

    public static boolean autoplay(Context context) {
        Boolean cached = sAutoplay;
        if (cached != null) return cached;
        if (context == null) return true;
        boolean value = watchedPrefs(context).getBoolean(KEY_AUTOPLAY, true);
        sAutoplay = value;
        return value;
    }

    public static boolean downloadCommentGif(Context context) {
        return prefs(context).getBoolean(KEY_DOWNLOAD_GIF, true);
    }

    /** Our YouTube picture preview. Off leaves the link to Joey's link preview. */
    public static boolean youtubeInline(Context context) {
        return prefs(context).getBoolean(KEY_YOUTUBE_INLINE, false);
    }

    public static boolean youtubeInline() {
        Context app = ModernUi.getContext();
        if (app != null) return youtubeInline(app);
        return false;
    }

    /** Play YouTube links from posts and comments in Joey's native ExoPlayer viewer. Default is true. */
    public static boolean youtubeExoPlayer(Context context) {
        Boolean cached = sYoutubeExoPlayer;
        if (cached != null) return cached;
        if (context == null) return true;
        boolean value = watchedPrefs(context).getBoolean(KEY_YT_EXO, true);
        sYoutubeExoPlayer = value;
        return value;
    }

    public static boolean youtubeExoPlayer() {
        Context app = ModernUi.getContext();
        return app == null || youtubeExoPlayer(app);
    }

    public static void saveYoutubeExoPlayer(Context context, boolean value) {
        sYoutubeExoPlayer = value;
        prefs(context).edit().putBoolean(KEY_YT_EXO, value).apply();
    }

    public static boolean youtubeFeedAutoplay(Context context) {
        Boolean cached = sYoutubeFeedAutoplay;
        if (cached != null) return cached;
        if (context == null) return true;
        boolean value = watchedPrefs(context).getBoolean(KEY_YT_FEED_AUTOPLAY, true);
        sYoutubeFeedAutoplay = value;
        return value;
    }

    public static boolean youtubeFeedAutoplay() {
        Context app = ModernUi.getContext();
        return app == null || youtubeFeedAutoplay(app);
    }

    public static void saveYoutubeFeedAutoplay(Context context, boolean value) {
        sYoutubeFeedAutoplay = value;
        watchedPrefs(context).edit().putBoolean(KEY_YT_FEED_AUTOPLAY, value).apply();
    }

    /** Preferred maximum video height for YouTube ExoPlayer playback. Default is 720p. */
    public static int youtubeMaxHeight(Context context) {
        int val = prefs(context).getInt(KEY_YT_QUALITY, 720);
        return val > 0 ? val : 720;
    }

    public static void saveYoutubeMaxHeight(Context context, int height) {
        prefs(context).edit().putInt(KEY_YT_QUALITY, height > 0 ? height : 720).apply();
    }

    static String youtubeQualityLabel(int height) {
        if (height >= 2160) return "Max";
        if (height <= 360) return "360p";
        if (height <= 480) return "480p";
        if (height <= 720) return "720p";
        if (height <= 1080) return "1080p";
        return "1440p";
    }

    /** Megabytes, or -1 for no limit. Default is 50. */
    public static int mediaLimitMb(Context context) {
        return prefs(context).getInt(KEY_LIMIT, 50);
    }

    /** Byte cap, or -1 when the limit is unlimited. */
    public static long mediaLimitBytes(Context context) {
        int mb = mediaLimitMb(context);
        if (mb < 0) return -1L;
        if (mb == 0) mb = 50;
        return mb * 1024L * 1024L;
    }

    static String limitLabel(int mb) {
        if (mb < 0) return "Unlimited";
        for (int preset : new int[]{5, 10, 25, 50, 100}) {
            if (preset == mb) return mb + " MB";
        }
        return "Custom, " + mb + " MB";
    }

    /** Link preview count, or -1 for unlimited. Default is Unlimited (-1). */
    public static int linkPreviewLimitSetting(Context context) {
        return prefs(context).getInt(KEY_LINK_PREVIEW_LIMIT, -1);
    }

    /** Runtime cap used by HtmlDispaly.s for Joey's link preview cards. */
    public static int linkPreviewLimit() {
        Context app = ProblemReport.app();
        if (app == null) app = ModernUi.getContext();
        int limit = app == null ? -1 : linkPreviewLimitSetting(app);
        return limit <= 0 ? Integer.MAX_VALUE : limit;
    }

    static String linkPreviewLimitLabel(int limit) {
        if (limit <= 0) return "Unlimited";
        for (int preset : new int[]{4, 8, 12, 20}) {
            if (preset == limit) return String.valueOf(limit);
        }
        return "Custom, " + limit;
    }

    public static boolean tooltipsDisabled(Context context) {
        return prefs(context).getBoolean(KEY_TOOLTIPS, false);
    }

    public static boolean tooltipsDisabled() {
        Context app = ModernUi.getContext();
        if (app != null) return tooltipsDisabled(app);
        return false;
    }

    static void saveResize(Context context, boolean enabled) {
        sResizeEnabled = enabled;
        watchedPrefs(context).edit().putBoolean(KEY_RESIZE, enabled).commit();
    }

    static void saveInvisibleHand(Context context, boolean enabled) {
        sInvisibleHand = enabled;
        watchedPrefs(context).edit().putBoolean(KEY_INVISIBLE, enabled).commit();
    }

    static void saveSize(Context context, int index) {
        prefs(context).edit().putInt(KEY_SIZE, index).commit();
    }

    static void saveInline(Context context, boolean enabled) {
        sInlineComments = enabled;
        watchedPrefs(context).edit().putBoolean(KEY_INLINE, enabled).commit();
    }

    static void saveProfile(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_PROFILE, enabled).commit();
    }

    static void saveAutoplay(Context context, boolean enabled) {
        sAutoplay = enabled;
        watchedPrefs(context).edit().putBoolean(KEY_AUTOPLAY, enabled).commit();
    }

    static void saveDownloadCommentGif(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DOWNLOAD_GIF, enabled).commit();
    }

    static void saveYoutubeInline(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_YOUTUBE_INLINE, enabled).commit();
    }

    static void saveLimit(Context context, int megabytes) {
        prefs(context).edit().putInt(KEY_LIMIT, megabytes).commit();
    }

    static void saveLinkPreviewLimit(Context context, int limit) {
        prefs(context).edit().putInt(KEY_LINK_PREVIEW_LIMIT, limit).commit();
    }

    public static void saveTooltipsDisabled(Context context, boolean disabled) {
        prefs(context).edit().putBoolean(KEY_TOOLTIPS, disabled).commit();
    }

    static String sizeLabel(int index) {
        switch (index) {
            case 1:
                return "Medium";
            case 2:
                return "Large";
            default:
                return "Small";
        }
    }

    static void repaint(Activity activity) {
        if (openPage == null || openPage.done || openPage.activity != activity) return;
        int scroll = currentScroll(openPage.content);
        openPage.content.removeAllViews();
        View page = MorpheSettingsActivity.create(activity, openPage);
        openPage.content.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        restoreScroll(page, scroll);
    }

    private static PageCloser openPage;

    /** The home screen sitting behind settings, so a preview can reuse its banner. */
    static View hiddenHome() {
        return openPage == null || openPage.done ? null : openPage.existing;
    }

    private static void open(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        View existing = content.getChildAt(0);
        content.removeView(existing);
        PageCloser restore = new PageCloser(activity, content, existing);
        openPage = restore;
        View page = MorpheSettingsActivity.create(activity, restore);
        content.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        restore.install();
        if (Build.VERSION.SDK_INT >= 33) {
            OnBackInvokedCallback callback = restore::run;
            restore.callback = callback;
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
        }
    }

    private static final class PageCloser implements Runnable {
        private final Activity activity;
        private final ViewGroup content;
        private final View existing;
        private boolean done;
        private Window.Callback previous;
        OnBackInvokedCallback callback;

        PageCloser(Activity activity, ViewGroup content, View existing) {
            this.activity = activity;
            this.content = content;
            this.existing = existing;
        }

        void install() {
            previous = activity.getWindow().getCallback();
            Window.Callback wrapped = (Window.Callback) Proxy.newProxyInstance(
                    Window.Callback.class.getClassLoader(),
                    new Class<?>[] {Window.Callback.class},
                    (proxy, method, args) -> {
                        if ("dispatchKeyEvent".equals(method.getName())
                                && args != null && args.length == 1 && args[0] instanceof KeyEvent) {
                            KeyEvent event = (KeyEvent) args[0];
                            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                                if (event.getAction() == KeyEvent.ACTION_UP) run();
                                return true;
                            }
                        }
                        return method.invoke(previous, args);
                    });
            activity.getWindow().setCallback(wrapped);
        }

        @Override
        public void run() {
            if (done) return;
            done = true;
            if (openPage == this) openPage = null;
            if (previous != null) activity.getWindow().setCallback(previous);
            if (callback != null && Build.VERSION.SDK_INT >= 33) {
                activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
            }
            content.removeAllViews();
            content.addView(existing);
            ModernUi.paintSystemBars(activity);
            if (ModernUi.consumeThemeReload()) {
                content.post(() -> {
                    if (!activity.isFinishing()) activity.recreate();
                });
            }
        }
    }

    private static ViewGroup.LayoutParams copyParams(ViewGroup.LayoutParams source) {
        if (source instanceof ViewGroup.MarginLayoutParams) {
            return new LinearLayout.LayoutParams((ViewGroup.MarginLayoutParams) source);
        }
        if (source != null) {
            return new LinearLayout.LayoutParams(source);
        }
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static TextView firstText(View view) {
        if (view instanceof TextView) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = firstText(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void clearCache(String key) {
        if (key == null) {
            sResizeEnabled = null;
            sInvisibleHand = null;
            sInlineComments = null;
            sAutoplay = null;
            sYoutubeExoPlayer = null;
            sYoutubeFeedAutoplay = null;
            return;
        }
        if (KEY_RESIZE.equals(key)) sResizeEnabled = null;
        else if (KEY_INVISIBLE.equals(key)) sInvisibleHand = null;
        else if (KEY_INLINE.equals(key)) sInlineComments = null;
        else if (KEY_AUTOPLAY.equals(key)) sAutoplay = null;
        else if (KEY_YT_EXO.equals(key)) sYoutubeExoPlayer = null;
        else if (KEY_YT_FEED_AUTOPLAY.equals(key)) sYoutubeFeedAutoplay = null;
    }

    private static SharedPreferences watchedPrefs(Context context) {
        SharedPreferences sp = prefs(context);
        if (!sPrefsWatched) {
            synchronized (MorpheSettings.class) {
                if (!sPrefsWatched) {
                    sPrefsWatched = true;
                    sp.registerOnSharedPreferenceChangeListener(PREFS_WATCH);
                }
            }
        }
        return sp;
    }

    private static SharedPreferences prefs(Context context) {
        Context app = context.getApplicationContext();
        return (app != null ? app : context).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int currentScroll(View root) {
        ScrollView scroll = findScroll(root);
        return scroll == null ? 0 : scroll.getScrollY();
    }

    private static void restoreScroll(View page, int y) {
        if (y <= 0) return;
        ScrollView scroll = findScroll(page);
        if (scroll == null) return;
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            private int tries;

            @Override
            public void onGlobalLayout() {
                scroll.scrollTo(0, y);
                tries++;
                if (scroll.getScrollY() > 0 || tries > 3) {
                    ViewTreeObserver observer = scroll.getViewTreeObserver();
                    if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                }
            }
        });
    }

    private static ScrollView findScroll(View view) {
        if (view instanceof ScrollView) return (ScrollView) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            ScrollView found = findScroll(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }
}
