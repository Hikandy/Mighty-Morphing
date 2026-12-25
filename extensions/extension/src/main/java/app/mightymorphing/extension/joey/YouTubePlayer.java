package app.mightymorphing.extension.joey;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plays YouTube links from posts and comments inside Joey's native PhotoViewer
 * (ExoPlayer 2) using InnerTube direct streams, optional offline Morphe PotHelper
 * PoToken attestation, configurable preferred max quality, and timestamp auto-seek.
 *
 * Falls back cleanly to Joey's normal link handler when extraction fails.
 */
@SuppressWarnings("unused")
public final class YouTubePlayer {
    private static final String TAG = "MightyYT";
    private static final String PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String VISITOR_ENDPOINT = "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false";
    private static final String SYNTHETIC_PREFIX = "https://morphe-yt.invalid/";
    private static final long STREAM_TTL_MS = 2L * 60 * 60 * 1000L;
    private static final long FAIL_TTL_MS = 5L * 60_000L;
    private static final long VISITOR_TTL_MS = 30L * 60_000L;
    private static final long VR_BOT_COOLDOWN_MS = 10L * 60_000L;
    private static final long BYPASS_TTL_MS = 5_000L;
    private static final long FEED_DEBOUNCE_MS = 400L;
    private static final long FEED_CACHED_DEBOUNCE_MS = 80L;
    private static final int PEEK_SUBMISSION_TAG_ID = 0x7f0a04f8;

    private static final String CLIENT_ID_ANDROID_VR = "28";
    private static final String CLIENT_VER_ANDROID_VR = "1.60.19";
    private static final String CLIENT_ID_ANDROID = "3";
    private static final String CLIENT_VER_ANDROID = "20.10.38";
    private static final String CLIENT_ID_IOS = "5";
    private static final String CLIENT_VER_IOS = "20.10.4";

    private static final String UA_ANDROID_VR =
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
    private static final String UA_ANDROID =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip";
    private static final String UA_IOS =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String UA_TV_EMBED =
            "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) Version/6.0 TV Safari/537.36";

    private static final Pattern VIDEO_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern TIMESTAMP_HMS = Pattern.compile(
            "^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_HOST_PREFIX = Pattern.compile(
            "(?:https?://)?(?:[a-z0-9-]+\\.)?(?:youtu\\.be|youtube(?:-nocookie)?\\.com)/",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_SHORT = Pattern.compile(
            "youtu\\.be/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_QUERY = Pattern.compile(
            "[?&](?:v|vi)=([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_PATH = Pattern.compile(
            "/(?:shorts|embed|live|vi?)/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_USER = Pattern.compile(
            "/u/\\w+/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_TS = Pattern.compile(
            "[?&#](?:t|start)=([0-9hms]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_FALLBACK_ATTR_U = Pattern.compile(
            "[?&]u=([^&#]+)", Pattern.CASE_INSENSITIVE);

    private static final ExecutorService LOADER = CommentMedia.idlePool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final LruCache<String, ResolvedStream> STREAM_CACHE = new LruCache<>(32);
    private static final LruCache<String, PlaybackEntry> PLAYBACK_ENTRIES = new LruCache<>(32);
    private static final LruCache<String, Long> FAILED_CACHE = new LruCache<>(64);
    private static final LruCache<String, Long> AGE_RESTRICTED_CACHE = new LruCache<>(64);
    private static final LruCache<String, String> PEEK_FALLBACK_THUMB = new LruCache<>(32);
    private static final ConcurrentHashMap<String, InFlight> IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Map<String, Long> BYPASS_ONCE = new ConcurrentHashMap<>();
    private static final WeakHashMap<Object, FeedPending> FEED_PENDING = new WeakHashMap<>();

    private static volatile Field sResolverCallbackField;
    private static volatile Field sResolverCancelledField;
    private static volatile Field sResolverIsVideoField;
    private static volatile Field sViewerUrlField;
    private static volatile Method sResolverDeliverMethod;
    private static volatile Method sResolverLoadImageMethod;
    private static volatile Field sViewerIsPeekField;
    private static volatile Method sSubmissionUrlMethod;
    private static volatile Field sControllerWindowField;
    private static volatile Field sControllerPositionField;
    private static volatile Field sFeedUrlField;
    private static volatile Field sFeedPausedField;
    private static volatile Field sFeedPlayerField;
    private static volatile Field sFeedViewField;
    private static volatile Method sFeedInitMethod;
    private static volatile Method sFeedDeliverMethod;
    private static volatile String sCachedVisitorData;
    private static volatile long sCachedVisitorExpiresAtMs;
    private static volatile long sVrBotBlockedUntilMs;

    static final class ParsedLink {
        final String videoId;
        final long startMs;

        ParsedLink(String videoId, long startMs) {
            this.videoId = videoId;
            this.startMs = Math.max(0L, startMs);
        }
    }

    static final class ResolvedStream {
        final String videoUrl;
        final String audioUrl;
        final boolean isHls;
        final int height;
        final String userAgent;
        final long expiresAtMs;
        final long audioContentLength;
        final long videoContentLength;
        final String videoTitle;
        final long durationMs;
        final String videoMime;
        final String videoCodecs;
        final int width;
        final int fps;
        final int videoBitrate;
        final String videoItag;
        final long videoInitStart;
        final long videoInitEnd;
        final long videoIndexStart;
        final long videoIndexEnd;
        final String audioMime;
        final String audioCodecs;
        final int audioBitrate;
        final int audioSampleRate;
        final String audioItag;
        final long audioInitStart;
        final long audioInitEnd;
        final long audioIndexStart;
        final long audioIndexEnd;

        ResolvedStream(String videoUrl, String audioUrl, boolean isHls, int height, String userAgent, long expiresAtMs) {
            this(videoUrl, audioUrl, isHls, height, userAgent, expiresAtMs, 0L, 0L, "",
                    0L, "", "", 0, 0, 0, "", 0L, 0L, 0L, 0L,
                    "", "", 0, 0, "", 0L, 0L, 0L, 0L);
        }

        ResolvedStream(String videoUrl, String audioUrl, boolean isHls, int height, String userAgent, long expiresAtMs, long audioContentLength) {
            this(videoUrl, audioUrl, isHls, height, userAgent, expiresAtMs, audioContentLength, 0L, "",
                    0L, "", "", 0, 0, 0, "", 0L, 0L, 0L, 0L,
                    "", "", 0, 0, "", 0L, 0L, 0L, 0L);
        }

        ResolvedStream(
                String videoUrl, String audioUrl, boolean isHls, int height, String userAgent,
                long expiresAtMs, long audioContentLength, long videoContentLength, String videoTitle, long durationMs,
                String videoMime, String videoCodecs, int width, int fps, int videoBitrate, String videoItag,
                long videoInitStart, long videoInitEnd, long videoIndexStart, long videoIndexEnd,
                String audioMime, String audioCodecs, int audioBitrate, int audioSampleRate, String audioItag,
                long audioInitStart, long audioInitEnd, long audioIndexStart, long audioIndexEnd
        ) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isHls = isHls;
            this.height = height;
            this.userAgent = userAgent;
            this.expiresAtMs = expiresAtMs;
            this.audioContentLength = audioContentLength;
            this.videoContentLength = videoContentLength;
            this.videoTitle = videoTitle != null ? videoTitle : "";
            this.durationMs = durationMs;
            this.videoMime = videoMime != null ? videoMime : "";
            this.videoCodecs = videoCodecs != null ? videoCodecs : "";
            this.width = width;
            this.fps = fps;
            this.videoBitrate = videoBitrate;
            this.videoItag = videoItag != null ? videoItag : "";
            this.videoInitStart = videoInitStart;
            this.videoInitEnd = videoInitEnd;
            this.videoIndexStart = videoIndexStart;
            this.videoIndexEnd = videoIndexEnd;
            this.audioMime = audioMime != null ? audioMime : "";
            this.audioCodecs = audioCodecs != null ? audioCodecs : "";
            this.audioBitrate = audioBitrate;
            this.audioSampleRate = audioSampleRate;
            this.audioItag = audioItag != null ? audioItag : "";
            this.audioInitStart = audioInitStart;
            this.audioInitEnd = audioInitEnd;
            this.audioIndexStart = audioIndexStart;
            this.audioIndexEnd = audioIndexEnd;
        }

        boolean hasDashRanges() {
            return !isHls
                    && videoUrl != null && !videoUrl.isEmpty()
                    && audioUrl != null && !audioUrl.isEmpty()
                    && durationMs > 0L
                    && videoInitEnd > 0L && videoIndexEnd > videoIndexStart
                    && audioInitEnd > 0L && audioIndexEnd > audioIndexStart
                    && !videoMime.isEmpty() && !audioMime.isEmpty();
        }
    }

    static final class PlaybackEntry {
        final String videoUrl;
        final String audioUrl;
        final boolean isHls;
        final int height;
        final String userAgent;
        final long startMs;
        final long durationMs;
        final String videoMime;
        final String videoCodecs;
        final int width;
        final int fps;
        final int videoBitrate;
        final String videoItag;
        final long videoInitStart;
        final long videoInitEnd;
        final long videoIndexStart;
        final long videoIndexEnd;
        final String audioMime;
        final String audioCodecs;
        final int audioBitrate;
        final int audioSampleRate;
        final String audioItag;
        final long audioInitStart;
        final long audioInitEnd;
        final long audioIndexStart;
        final long audioIndexEnd;
        volatile boolean seekApplied;

        PlaybackEntry(ResolvedStream stream, long startMs) {
            this.videoUrl = stream.videoUrl;
            this.audioUrl = stream.audioUrl;
            this.isHls = stream.isHls;
            this.height = stream.height;
            this.userAgent = stream.userAgent;
            this.startMs = startMs;
            this.durationMs = stream.durationMs;
            this.videoMime = stream.videoMime;
            this.videoCodecs = stream.videoCodecs;
            this.width = stream.width;
            this.fps = stream.fps;
            this.videoBitrate = stream.videoBitrate;
            this.videoItag = stream.videoItag;
            this.videoInitStart = stream.videoInitStart;
            this.videoInitEnd = stream.videoInitEnd;
            this.videoIndexStart = stream.videoIndexStart;
            this.videoIndexEnd = stream.videoIndexEnd;
            this.audioMime = stream.audioMime;
            this.audioCodecs = stream.audioCodecs;
            this.audioBitrate = stream.audioBitrate;
            this.audioSampleRate = stream.audioSampleRate;
            this.audioItag = stream.audioItag;
            this.audioInitStart = stream.audioInitStart;
            this.audioInitEnd = stream.audioInitEnd;
            this.audioIndexStart = stream.audioIndexStart;
            this.audioIndexEnd = stream.audioIndexEnd;
        }

        boolean hasDashRanges() {
            return !isHls
                    && videoUrl != null && !videoUrl.isEmpty()
                    && audioUrl != null && !audioUrl.isEmpty()
                    && durationMs > 0L
                    && videoInitEnd > 0L && videoIndexEnd > videoIndexStart
                    && audioInitEnd > 0L && audioIndexEnd > audioIndexStart
                    && !videoMime.isEmpty() && !audioMime.isEmpty();
        }
    }

    private static final class FeedPending {
        int gen;
        Runnable pending;
    }

    private static final class InFlight {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile ResolvedStream result;
    }

    private YouTubePlayer() {
    }

    // region public hooks

    /**
     * Hooked at the start of fb.a.F(Context, String, ...).
     * Intercepts YouTube video links from both posts and comments when enabled.
     */
    public static boolean intercept(Context context, String url) {
        if (context == null || url == null || url.isEmpty()) return false;
        try {
            if (!MorpheSettings.youtubeExoPlayer(context)) return false;
            if (consumeBypass(url)) return false;
            ParsedLink parsed = parseUrl(url);
            if (parsed == null) {
                if (url.toLowerCase(Locale.US).contains("youtu")) {
                    Log.i(TAG, "parseUrl missed yt-like url=" + url);
                }
                return false;
            }
            launchPhotoViewer(context, parsed);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "intercept failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Backstop hooked at the start of fb.a.I(Context, String), the only launcher of YtActivity.
     * Guarantees no YouTube URL recognized by Joey slips through to WebView.
     */
    public static boolean interceptYtActivity(Context context, String url) {
        if (context == null || url == null || url.isEmpty()) return false;
        try {
            if (!MorpheSettings.youtubeExoPlayer(context)) return false;
            ParsedLink parsed = parseUrl(url);
            if (parsed == null) {
                Log.i(TAG, "interceptYtActivity unparsed url=" + url);
                return false;
            }
            if (consumeBypass("yt:" + parsed.videoId) || consumeBypass(url)) return false;
            Log.i(TAG, "interceptYtActivity id=" + parsed.videoId);
            launchPhotoViewer(context, parsed);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "interceptYtActivity failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    static String canonicalUrl(ParsedLink parsed) {
        String base = "https://www.youtube.com/watch?v=" + parsed.videoId;
        if (parsed.startMs > 0L) {
            return base + "&t=" + (parsed.startMs / 1000L) + "s";
        }
        return base;
    }

    private static void launchPhotoViewer(Context context, ParsedLink parsed) throws Exception {
        String target = canonicalUrl(parsed);
        Class<?> photoViewer = Class.forName("o.o.joey.Activities.PhotoViewer");
        Intent intent = new Intent(context, photoViewer);
        intent.putExtra("url", target);
        intent.putExtra("dp", target);
        intent.putExtra("SAPVE", false);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    static String syntheticKey(String videoId) {
        return SYNTHETIC_PREFIX + videoId + ".mp4";
    }

    static String extractVideoId(String url) {
        if (url == null || url.isEmpty()) return null;
        ParsedLink parsed = parseUrl(url);
        if (parsed != null) return parsed.videoId;
        if (url.startsWith(SYNTHETIC_PREFIX)) {
            String rest = url.substring(SYNTHETIC_PREFIX.length());
            if (rest.endsWith(".mp4")) {
                rest = rest.substring(0, rest.length() - 4);
            }
            if (VIDEO_ID.matcher(rest).matches()) {
                return rest;
            }
        }
        return null;
    }

    static boolean isYouTubeUrl(String url) {
        return extractVideoId(url) != null;
    }

    static boolean sameVideoId(String urlA, String urlB) {
        String idA = extractVideoId(urlA);
        if (idA == null) return false;
        String idB = extractVideoId(urlB);
        return idA.equals(idB);
    }

    /**
     * Hooked at the start of BaseActivity.x1().
     * Handles YouTube downloads directly when triggered from PhotoViewer or the post download icon.
     */
    public static boolean downloadIfYouTube(Activity activity, String url) {
        if (activity == null || url == null || url.isEmpty()) return false;
        try {
            if (!MorpheSettings.youtubeExoPlayer(activity)) return false;
            String videoId = extractVideoId(url);
            if (videoId == null) return false;
            YouTubeDownloader.start(activity, videoId, url);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "downloadIfYouTube failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Hooked in Lxd/a;.b(View, int) right after ye.i.a(String) unescapes peek_url_id.
     * Rewrites YouTube post peeks from Reddit's static preview JPEG to the canonical YouTube URL
     * while caching the static preview JPEG as a fallback thumbnail for unextractable/age-gated videos.
     */
    public static String resolvePeekUrl(String currentPeekUrl, View view) {
        try {
            Context ctx = view != null ? view.getContext() : ModernUi.getContext();
            if (ctx != null && !MorpheSettings.youtubeExoPlayer(ctx)) return currentPeekUrl;
            Object submission = view != null ? view.getTag(PEEK_SUBMISSION_TAG_ID) : null;
            String submissionUrl = extractSubmissionUrl(submission);
            return resolvePeekUrlForSubmission(currentPeekUrl, submissionUrl);
        } catch (Throwable t) {
            Log.w(TAG, "resolvePeekUrl failed: " + t.getClass().getSimpleName());
            return currentPeekUrl;
        }
    }

    static String resolvePeekUrlForSubmission(String currentPeekUrl, String submissionUrl) {
        ParsedLink parsed = parseUrl(submissionUrl);
        if (parsed == null) {
            parsed = parseUrl(currentPeekUrl);
        }
        if (parsed == null) {
            return currentPeekUrl;
        }
        if (currentPeekUrl != null && !currentPeekUrl.isEmpty() && parseUrl(currentPeekUrl) == null) {
            PEEK_FALLBACK_THUMB.put(parsed.videoId, currentPeekUrl);
        }
        return canonicalUrl(parsed);
    }

    private static String extractSubmissionUrl(Object submission) {
        if (submission == null) return null;
        try {
            Method m = sSubmissionUrlMethod;
            if (m == null) {
                Class<?> router = Class.forName("oa.f");
                Class<?> subCls = Class.forName("net.dean.jraw.models.Submission");
                m = router.getMethod("j", subCls);
                sSubmissionUrlMethod = m;
            }
            Object res = m.invoke(null, submission);
            if (res instanceof String && !((String) res).isEmpty()) {
                return (String) res;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method g0 = submission.getClass().getMethod("g0");
            Object res = g0.invoke(submission);
            if (res instanceof String) {
                return (String) res;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Hooked in id.a.l(String, String, String, String) before Joey's URL switch.
     * Resolves YouTube streams asynchronously and hands a synthetic key to PhotoViewer.
     */
    public static boolean resolveInViewer(Object resolver, String url) {
        if (resolver == null || url == null || url.isEmpty()) return false;
        try {
            if (!MorpheSettings.youtubeExoPlayer()) return false;
            ParsedLink parsed = parseUrl(url);
            if (parsed == null) return false;

            markViewerVideoUrl(resolver, url);
            Context ctx = resolveContext(resolver);
            Log.i(TAG, "resolveInViewer id=" + parsed.videoId + " startMs=" + parsed.startMs);
            LOADER.execute(() -> {
                if (isCancelled(resolver)) return;
                Context useCtx = ctx != null ? ctx : ModernUi.getContext();
                int maxH = useCtx != null ? MorpheSettings.youtubeMaxHeight(useCtx) : 720;
                ResolvedStream stream = getOrExtract(useCtx, parsed.videoId, maxH);
                MAIN.post(() -> {
                    if (isCancelled(resolver) || isViewerDetached(resolver)) return;
                    if (stream != null) {
                        Log.i(TAG, "delivering id=" + parsed.videoId + " h=" + stream.height + " hls=" + stream.isHls + " audio=" + (stream.audioUrl != null));
                        String key = syntheticKey(parsed.videoId);
                        PLAYBACK_ENTRIES.put(key, new PlaybackEntry(stream, parsed.startMs));
                        deliverToViewer(resolver, key);
                    } else if (isPeekViewer(resolver)) {
                        deliverPeekFallback(resolver, useCtx, parsed.videoId);
                    } else {
                        Activity activity = resolveActivity(resolver);
                        fallbackToJoey(activity != null ? activity : useCtx, url, activity);
                    }
                });
            });
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "resolveInViewer failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Hooked in x8.f0.m() right before x8.f0.F()Z.
     * Debounces YouTube feed autoplay, resolves streams asynchronously, and only initializes
     * Joey's Lab/c ExoPlayer controller after extraction succeeds (silent fallback otherwise).
     */
    public static boolean startFeedAutoplay(Object holder) {
        if (holder == null) return false;
        try {
            if (!MorpheSettings.youtubeExoPlayer() || !MorpheSettings.youtubeFeedAutoplay()) return false;
            String url = feedUrl(holder);
            ParsedLink parsed = parseUrl(url);
            if (parsed == null) return false;

            View view = feedView(holder);
            Context ctx = view != null ? view.getContext() : ModernUi.getContext();
            int maxH = ctx != null ? MorpheSettings.youtubeMaxHeight(ctx) : 720;
            String cacheKey = parsed.videoId + "@" + maxH;
            long now = System.currentTimeMillis();
            ResolvedStream cached = STREAM_CACHE.get(cacheKey);
            long delayMs = (cached != null && cached.expiresAtMs > now) ? FEED_CACHED_DEBOUNCE_MS : FEED_DEBOUNCE_MS;

            final int expectedGen;
            final Runnable task;
            synchronized (FEED_PENDING) {
                FeedPending fp = FEED_PENDING.get(holder);
                if (fp == null) {
                    fp = new FeedPending();
                    FEED_PENDING.put(holder, fp);
                }
                if (fp.pending != null) {
                    MAIN.removeCallbacks(fp.pending);
                    fp.pending = null;
                }
                expectedGen = ++fp.gen;
                task = () -> {
                    synchronized (FEED_PENDING) {
                        FeedPending cur = FEED_PENDING.get(holder);
                        if (cur == null || cur.gen != expectedGen) return;
                        cur.pending = null;
                    }
                    if (!isFeedHolderActive(holder, url, expectedGen)) return;
                    Context useCtx = ctx != null ? ctx : ModernUi.getContext();
                    Log.i(TAG, "feedAutoplay extract id=" + parsed.videoId + " startMs=" + parsed.startMs);
                    LOADER.execute(() -> {
                        if (!isFeedHolderActive(holder, url, expectedGen)) return;
                        ResolvedStream stream = getOrExtract(useCtx, parsed.videoId, maxH);
                        MAIN.post(() -> {
                            if (!isFeedHolderActive(holder, url, expectedGen)) return;
                            if (stream == null) {
                                Log.i(TAG, "feedAutoplay silent fallback id=" + parsed.videoId);
                                return;
                            }
                            try {
                                initFeedPlayer(holder);
                                String key = syntheticKey(parsed.videoId);
                                PLAYBACK_ENTRIES.put(key, new PlaybackEntry(stream, parsed.startMs));
                                deliverToFeedHolder(holder, key);
                                Log.i(TAG, "feedAutoplay started id=" + parsed.videoId + " h=" + stream.height);
                            } catch (Throwable t) {
                                Log.w(TAG, "feedAutoplay start failed: " + t.getClass().getSimpleName());
                            }
                        });
                    });
                };
                fp.pending = task;
            }
            MAIN.postDelayed(task, delayMs);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "startFeedAutoplay failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Hooked at the start of x8.f0.o() (pause) and x8.f0.t() (recycle/reset).
     * Cancels any debounced or in-flight YouTube feed autoplay work for this ViewHolder.
     */
    public static void cancelFeedAutoplay(Object holder) {
        if (holder == null) return;
        Runnable toRemove = null;
        synchronized (FEED_PENDING) {
            FeedPending fp = FEED_PENDING.get(holder);
            if (fp != null) {
                fp.gen++;
                toRemove = fp.pending;
                fp.pending = null;
            }
        }
        if (toRemove != null) {
            MAIN.removeCallbacks(toRemove);
        }
    }

    /**
     * Hooked at the start of ab.c.A0(Uri, String).
     * Builds a native ExoPlayer MediaSource (MergingMediaSource for HD adaptive,
     * HlsMediaSource for HLS, or ProgressiveMediaSource for muxed MP4) and applies
     * any initial timestamp seek before ab.c.Y0() prepares playback.
     */
    public static Object buildMediaSource(Object controller, Uri uri) {
        if (controller == null || uri == null) return null;
        String key = uri.toString();
        if (!key.startsWith(SYNTHETIC_PREFIX)) return null;
        PlaybackEntry entry = PLAYBACK_ENTRIES.get(key);
        if (entry == null) return null;
        try {
            if (entry.startMs > 0L && !entry.seekApplied) {
                entry.seekApplied = true;
                applyInitialSeek(controller, entry.startMs);
            }
            Object dsFactory = createDataSourceFactory(entry.userAgent);
            Class<?> mediaItemCls = Class.forName("com.google.android.exoplayer2.MediaItem");
            Method fromUri = mediaItemCls.getMethod("e", Uri.class);
            Class<?> dsFactoryIface = Class.forName("com.google.android.exoplayer2.upstream.DataSource$Factory");

            if (entry.isHls) {
                Object mediaItem = fromUri.invoke(null, Uri.parse(entry.videoUrl));
                Class<?> hlsFactoryCls = Class.forName("com.google.android.exoplayer2.source.hls.HlsMediaSource$Factory");
                Object hlsFactory = hlsFactoryCls.getConstructor(dsFactoryIface).newInstance(dsFactory);
                Log.i(TAG, "buildMediaSource HlsMediaSource startMs=" + entry.startMs);
                return hlsFactoryCls.getMethod("e", mediaItemCls).invoke(hlsFactory, mediaItem);
            }

            if (entry.hasDashRanges()) {
                try {
                    String mpd = buildDashMpd(entry);
                    String dataUri = "data:application/dash+xml;base64,"
                            + Base64.encodeToString(mpd.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                    Class<?> chunkFactoryCls = Class.forName("com.google.android.exoplayer2.source.dash.DefaultDashChunkSource$Factory");
                    Class<?> chunkFactoryIface = Class.forName("com.google.android.exoplayer2.source.dash.DashChunkSource$Factory");
                    Object chunkFactory = chunkFactoryCls.getConstructor(dsFactoryIface).newInstance(dsFactory);

                    Class<?> dataSchemeCls = Class.forName("com.google.android.exoplayer2.upstream.DataSchemeDataSource");
                    Constructor<?> dataSchemeCtor = dataSchemeCls.getConstructor();
                    Object manifestDsFactory = Proxy.newProxyInstance(
                            dsFactoryIface.getClassLoader(),
                            new Class<?>[]{dsFactoryIface},
                            (proxy, method, args) -> {
                                if ("a".equals(method.getName())) {
                                    return dataSchemeCtor.newInstance();
                                }
                                if ("toString".equals(method.getName())) return "MorpheDashManifestDSF";
                                if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                                if ("equals".equals(method.getName())) return proxy == (args != null && args.length > 0 ? args[0] : null);
                                return null;
                            }
                    );

                    Class<?> dashFactoryCls = Class.forName("com.google.android.exoplayer2.source.dash.DashMediaSource$Factory");
                    Object dashFactory = dashFactoryCls.getConstructor(chunkFactoryIface, dsFactoryIface)
                            .newInstance(chunkFactory, manifestDsFactory);
                    Object mediaItem = fromUri.invoke(null, Uri.parse(dataUri));
                    Log.i(TAG, "buildMediaSource DashMediaSource startMs=" + entry.startMs + " h=" + entry.height + " a=" + entry.audioItag);
                    return dashFactoryCls.getMethod("e", mediaItemCls).invoke(dashFactory, mediaItem);
                } catch (Throwable t) {
                    Log.w(TAG, "DashMediaSource failed, falling back to MergingMediaSource", t);
                }
            }

            Class<?> progFactoryCls = Class.forName("com.google.android.exoplayer2.source.ProgressiveMediaSource$Factory");
            Object progFactory = progFactoryCls.getConstructor(dsFactoryIface).newInstance(dsFactory);
            Method createProgressive = progFactoryCls.getMethod("f", mediaItemCls);

            Object videoSource = createProgressive.invoke(progFactory, fromUri.invoke(null, Uri.parse(entry.videoUrl)));
            if (entry.audioUrl != null && !entry.audioUrl.isEmpty()) {
                Object audioSource = createProgressive.invoke(progFactory, fromUri.invoke(null, Uri.parse(entry.audioUrl)));
                Class<?> mediaSourceCls = Class.forName("com.google.android.exoplayer2.source.MediaSource");
                Object sources = Array.newInstance(mediaSourceCls, 2);
                Array.set(sources, 0, videoSource);
                Array.set(sources, 1, audioSource);
                Class<?> mergingCls = Class.forName("com.google.android.exoplayer2.source.MergingMediaSource");
                Constructor<?> ctor = mergingCls.getConstructor(boolean.class, boolean.class, sources.getClass());
                Log.i(TAG, "buildMediaSource MergingMediaSource startMs=" + entry.startMs);
                return ctor.newInstance(Boolean.TRUE, Boolean.FALSE, sources);
            }
            Log.i(TAG, "buildMediaSource ProgressiveMediaSource startMs=" + entry.startMs);
            return videoSource;
        } catch (Throwable t) {
            Log.w(TAG, "buildMediaSource failed", t);
            return null;
        }
    }

    // endregion

    // region parsing

    static ParsedLink parseUrl(String raw) {
        return parseUrl(raw, 0);
    }

    private static ParsedLink parseUrl(String raw, int depth) {
        if (raw == null || raw.isEmpty() || depth > 2) return null;
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("<") && s.endsWith(">")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.isEmpty()) return null;
        s = s.replace("&amp;", "&").replace("&AMP;", "&");
        // Strip Reddit Markdown backslash escapes (matching Joey's zd.g0.b).
        s = s.replace("\\", "").replace("%5C", "").replace("%5c", "");
        String lower = s.toLowerCase(Locale.US);
        if (s.startsWith("//")) {
            s = "https:" + s;
        } else if (lower.startsWith("www.youtube") || lower.startsWith("youtube.com/")
                || lower.startsWith("m.youtube.com/") || lower.startsWith("music.youtube.com/")
                || lower.startsWith("gaming.youtube.com/") || lower.startsWith("youtu.be/")) {
            s = "https://" + s;
        }

        URI uri = null;
        try {
            uri = URI.create(s);
        } catch (Throwable ignored) {
        }

        if (uri != null) {
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
                return null;
            }
            String host = uri.getHost();
            if (host == null) return null;
            String lowerHost = stripYouTubeSubdomains(host.toLowerCase(Locale.US));

            boolean isShortHost = "youtu.be".equals(lowerHost);
            boolean isYouTubeHost = "youtube.com".equals(lowerHost)
                    || "music.youtube.com".equals(lowerHost)
                    || "gaming.youtube.com".equals(lowerHost)
                    || "youtube-nocookie.com".equals(lowerHost);
            if (!isShortHost && !isYouTubeHost) return null;

            String path = uri.getPath();
            if (path == null) path = "";
            String query = uri.getRawQuery();
            String fragment = uri.getRawFragment();

            if (!isShortHost && (path.equals("/attribution_link") || path.startsWith("/attribution_link/"))) {
                String u = queryParam(query, "u");
                if (u != null && !u.isEmpty()) {
                    try {
                        String decoded = URLDecoder.decode(u, "UTF-8");
                        if (decoded.startsWith("/")) decoded = "https://www.youtube.com" + decoded;
                        return parseUrl(decoded, depth + 1);
                    } catch (Throwable ignored) {
                        return null;
                    }
                }
                return null;
            }

            String videoId = null;
            if (isShortHost) {
                if ("/watch".equals(path) || path.startsWith("/watch/")) {
                    videoId = queryParam(query, "v");
                    if (videoId == null) videoId = queryParam(query, "vi");
                } else {
                    videoId = firstSegment(path);
                }
            } else if ("/watch".equals(path) || path.startsWith("/watch/")) {
                videoId = queryParam(query, "v");
                if (videoId == null) videoId = queryParam(query, "vi");
                if (videoId == null && path.startsWith("/watch/")) {
                    videoId = firstSegment(path.substring("/watch/".length()));
                }
            } else if (path.startsWith("/shorts/")) {
                videoId = firstSegment(path.substring("/shorts/".length()));
            } else if (path.startsWith("/embed/")) {
                videoId = firstSegment(path.substring("/embed/".length()));
            } else if (path.startsWith("/live/")) {
                videoId = firstSegment(path.substring("/live/".length()));
            } else if (path.startsWith("/v/")) {
                videoId = firstSegment(path.substring("/v/".length()));
            } else if (path.startsWith("/vi/")) {
                videoId = firstSegment(path.substring("/vi/".length()));
            } else if (path.startsWith("/u/")) {
                String afterU = path.substring("/u/".length());
                int slash = afterU.indexOf('/');
                if (slash >= 0 && slash + 1 < afterU.length()) {
                    videoId = firstSegment(afterU.substring(slash + 1));
                }
            }

            if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) return null;

            long startMs = parseTimestampMs(queryParam(query, "t"));
            if (startMs <= 0L) startMs = parseTimestampMs(queryParam(query, "start"));
            if (startMs <= 0L && fragment != null && !fragment.isEmpty()) {
                String f = fragment;
                if (f.startsWith("t=")) f = f.substring(2);
                else if (f.startsWith("start=")) f = f.substring(6);
                else {
                    String ft = queryParam(f, "t");
                    f = ft != null ? ft : "";
                }
                startMs = parseTimestampMs(f);
            }
            return new ParsedLink(videoId, startMs);
        }

        // Regex fallback when URI.create fails (e.g. spaces, brackets, or pipes in query/fragment).
        if (!YT_HOST_PREFIX.matcher(s).find()) return null;
        if (s.toLowerCase(Locale.US).contains("/attribution_link")) {
            Matcher am = YT_FALLBACK_ATTR_U.matcher(s);
            if (am.find()) {
                try {
                    String decoded = URLDecoder.decode(am.group(1), "UTF-8");
                    if (decoded.startsWith("/")) decoded = "https://www.youtube.com" + decoded;
                    return parseUrl(decoded, depth + 1);
                } catch (Throwable ignored) {
                    return null;
                }
            }
            return null;
        }
        String videoId = firstGroup(YT_FALLBACK_SHORT, s);
        if (videoId == null) videoId = firstGroup(YT_FALLBACK_QUERY, s);
        if (videoId == null) videoId = firstGroup(YT_FALLBACK_PATH, s);
        if (videoId == null) videoId = firstGroup(YT_FALLBACK_USER, s);
        if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) return null;

        long startMs = 0L;
        Matcher tm = YT_FALLBACK_TS.matcher(s);
        while (tm.find()) {
            long cand = parseTimestampMs(tm.group(1));
            if (cand > 0L) {
                startMs = cand;
                break;
            }
        }
        return new ParsedLink(videoId, startMs);
    }

    private static String stripYouTubeSubdomains(String lowerHost) {
        String h = lowerHost;
        while (true) {
            if (h.startsWith("www.")) h = h.substring(4);
            else if (h.startsWith("m.")) h = h.substring(2);
            else if (h.startsWith("mobile.")) h = h.substring(7);
            else break;
        }
        return h;
    }

    private static String firstGroup(Pattern p, String input) {
        Matcher m = p.matcher(input);
        return m.find() ? m.group(1) : null;
    }

    static long parseTimestampMs(String raw) {
        if (raw == null || raw.isEmpty()) return 0L;
        String s = raw.trim().toLowerCase(Locale.US);
        Matcher m = TIMESTAMP_HMS.matcher(s);
        if (!m.matches()) return 0L;
        String hs = m.group(1);
        String ms = m.group(2);
        String ss = m.group(3);
        if (hs == null && ms == null && ss == null) return 0L;
        try {
            long totalSec = 0L;
            if (hs != null) totalSec += Long.parseLong(hs) * 3600L;
            if (ms != null) totalSec += Long.parseLong(ms) * 60L;
            if (ss != null) totalSec += Long.parseLong(ss);
            return totalSec > 0L ? totalSec * 1000L : 0L;
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static String firstSegment(String path) {
        if (path == null || path.isEmpty()) return null;
        int start = 0;
        while (start < path.length() && path.charAt(start) == '/') start++;
        if (start >= path.length()) return null;
        int end = path.indexOf('/', start);
        return end < 0 ? path.substring(start) : path.substring(start, end);
    }

    private static String queryParam(String query, String name) {
        if (query == null || query.isEmpty() || name == null) return null;
        int start = 0;
        int len = query.length();
        while (start < len) {
            int amp = query.indexOf('&', start);
            if (amp < 0) amp = len;
            int eq = query.indexOf('=', start);
            if (eq > start && eq < amp) {
                String k = query.substring(start, eq);
                if (name.equals(k)) {
                    return query.substring(eq + 1, amp);
                }
            }
            start = amp + 1;
        }
        return null;
    }

    // endregion

    // region extraction

    static ResolvedStream getOrExtract(Context context, String videoId, int maxHeight) {
        String cacheKey = videoId + "@" + maxHeight;
        long now = System.currentTimeMillis();
        ResolvedStream cached = STREAM_CACHE.get(cacheKey);
        if (cached != null && cached.expiresAtMs > now) {
            return cached;
        }
        Long failedUntil = FAILED_CACHE.get(cacheKey);
        if (failedUntil != null && failedUntil > now) {
            Log.i(TAG, "skipping recently failed id=" + videoId);
            return null;
        }

        InFlight mine = new InFlight();
        InFlight existing = IN_FLIGHT.putIfAbsent(cacheKey, mine);
        if (existing != null) {
            Log.i(TAG, "coalescing in-flight extraction id=" + videoId);
            try {
                existing.latch.await();
                return existing.result;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }

        ResolvedStream fresh = null;
        try {
            long recheckNow = System.currentTimeMillis();
            ResolvedStream rechecked = STREAM_CACHE.get(cacheKey);
            if (rechecked != null && rechecked.expiresAtMs > recheckNow) {
                fresh = rechecked;
                return fresh;
            }
            Long recheckFailed = FAILED_CACHE.get(cacheKey);
            if (recheckFailed != null && recheckFailed > recheckNow) {
                Log.i(TAG, "skipping recently failed id=" + videoId);
                return null;
            }

            fresh = extractStream(context, videoId, maxHeight);
            if (fresh != null) {
                FAILED_CACHE.remove(cacheKey);
                STREAM_CACHE.put(cacheKey, fresh);
            } else {
                FAILED_CACHE.put(cacheKey, System.currentTimeMillis() + FAIL_TTL_MS);
            }
            return fresh;
        } finally {
            mine.result = fresh;
            IN_FLIGHT.remove(cacheKey, mine);
            mine.latch.countDown();
        }
    }

    static void evictCachedStream(String videoId, int maxHeight) {
        String cacheKey = videoId + "@" + maxHeight;
        STREAM_CACHE.remove(cacheKey);
        FAILED_CACHE.remove(cacheKey);
        AGE_RESTRICTED_CACHE.remove(videoId);
    }

    static boolean isAgeRestrictedPlayability(JSONObject playability) {
        if (playability == null) return false;
        String status = playability.optString("status", "");
        if (!"LOGIN_REQUIRED".equals(status) && !"CONTENT_CHECK_REQUIRED".equals(status)) {
            return false;
        }
        String reason = playability.optString("reason", "").toLowerCase(Locale.US);
        if (reason.contains("confirm your age")
                || reason.contains("age-restricted")
                || reason.contains("age restricted")
                || reason.contains("inappropriate for some users")
                || reason.contains("content warning")) {
            return true;
        }
        String raw = playability.toString().toLowerCase(Locale.US);
        return raw.contains("confirm your age")
                || raw.contains("age-restricted")
                || raw.contains("age restricted")
                || raw.contains("inappropriate for some users")
                || raw.contains("content warning");
    }

    static boolean isBotGatePlayability(JSONObject playability) {
        if (playability == null) return false;
        String status = playability.optString("status", "");
        if (!"LOGIN_REQUIRED".equals(status)) return false;
        String reason = playability.optString("reason", "").toLowerCase(Locale.US);
        return reason.contains("not a bot");
    }

    private static void markAgeRestricted(String videoId) {
        if (videoId == null || videoId.isEmpty()) return;
        AGE_RESTRICTED_CACHE.put(videoId, System.currentTimeMillis() + FAIL_TTL_MS);
    }

    static boolean isRecentlyAgeRestricted(String videoId) {
        if (videoId == null || videoId.isEmpty()) return false;
        Long until = AGE_RESTRICTED_CACHE.get(videoId);
        return until != null && until > System.currentTimeMillis();
    }

    static ResolvedStream extractNonHlsFallback(Context context, String videoId, int maxHeight) {
        String visitorData = null;
        long now = System.currentTimeMillis();
        if (now >= sVrBotBlockedUntilMs) {
            try {
                JSONObject vrResp = postPlayer(videoId, clientAndroidVr(), UA_ANDROID_VR,
                        CLIENT_ID_ANDROID_VR, CLIENT_VER_ANDROID_VR, null, null);
                if (vrResp != null) {
                    if (isAgeRestrictedPlayability(vrResp.optJSONObject("playabilityStatus"))) {
                        markAgeRestricted(videoId);
                        Log.i(TAG, "nonHls age-restricted video id=" + videoId + "; skipping unauthenticated clients");
                        return null;
                    }
                    JSONObject rc = vrResp.optJSONObject("responseContext");
                    if (rc != null) {
                        String vd = rc.optString("visitorData", "");
                        if (!vd.isEmpty()) {
                            visitorData = vd;
                            cacheVisitorData(vd);
                        }
                    }
                    ResolvedStream stream = selectBestStream(vrResp, maxHeight, UA_ANDROID_VR, false);
                    if (stream != null && !stream.isHls && streamStartOk(stream)) {
                        return stream;
                    }
                }
            } catch (Throwable t) {
                Log.i(TAG, "nonHls ANDROID_VR failed: " + t.getClass().getSimpleName());
            }
        }
        if (context != null) {
            visitorData = getOrFetchVisitorData(visitorData);
            String gvsPot = visitorData != null ? YouTubePotClient.mintToken(context, visitorData) : null;
            String videoPot = YouTubePotClient.mintToken(context, videoId);
            if (gvsPot != null || videoPot != null) {
                try {
                    JSONObject andResp = postPlayer(videoId, clientAndroid(), UA_ANDROID,
                            CLIENT_ID_ANDROID, CLIENT_VER_ANDROID,
                            videoPot != null ? videoPot : gvsPot, visitorData);
                    if (andResp != null && isAgeRestrictedPlayability(andResp.optJSONObject("playabilityStatus"))) {
                        markAgeRestricted(videoId);
                        Log.i(TAG, "nonHls age-restricted video id=" + videoId);
                        return null;
                    }
                    ResolvedStream base = selectBestStream(andResp, maxHeight, UA_ANDROID, false);
                    if (base != null && !base.isHls) {
                        ResolvedStream cand = withPot(base, gvsPot != null ? gvsPot : videoPot);
                        if (streamStartOk(cand)) return cand;
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "nonHls ANDROID+PoT failed: " + t.getClass().getSimpleName());
                }
            }
        }
        try {
            JSONObject andResp = postPlayer(videoId, clientAndroid(), UA_ANDROID,
                    CLIENT_ID_ANDROID, CLIENT_VER_ANDROID, null, visitorData);
            if (andResp != null && isAgeRestrictedPlayability(andResp.optJSONObject("playabilityStatus"))) {
                markAgeRestricted(videoId);
                Log.i(TAG, "nonHls age-restricted video id=" + videoId);
                return null;
            }
            ResolvedStream stream = selectBestStream(andResp, maxHeight, UA_ANDROID, false);
            if (stream != null && !stream.isHls && streamStartOk(stream)) {
                return stream;
            }
        } catch (Throwable t) {
            Log.i(TAG, "nonHls ANDROID failed: " + t.getClass().getSimpleName());
        }
        try {
            JSONObject iosResp = postPlayer(videoId, clientIos(), UA_IOS,
                    CLIENT_ID_IOS, CLIENT_VER_IOS, null, visitorData);
            if (iosResp != null && isAgeRestrictedPlayability(iosResp.optJSONObject("playabilityStatus"))) {
                markAgeRestricted(videoId);
                Log.i(TAG, "nonHls age-restricted video id=" + videoId);
                return null;
            }
            ResolvedStream stream = selectBestStream(iosResp, maxHeight, UA_IOS, false);
            if (stream != null && !stream.isHls && streamStartOk(stream)) {
                return stream;
            }
        } catch (Throwable t) {
            Log.i(TAG, "nonHls IOS failed: " + t.getClass().getSimpleName());
        }
        return null;
    }

    static ResolvedStream extractStream(Context context, String videoId, int maxHeight) {
        String visitorData = null;
        ResolvedStream bestPartial = null;
        long now = System.currentTimeMillis();

        // 1. Primary: ANDROID_VR without PoT (skip temporarily if bot-gated on this IP)
        if (now >= sVrBotBlockedUntilMs) {
            try {
                JSONObject vrResp = postPlayer(videoId, clientAndroidVr(), UA_ANDROID_VR,
                        CLIENT_ID_ANDROID_VR, CLIENT_VER_ANDROID_VR, null, null);
                if (vrResp != null) {
                    JSONObject rc = vrResp.optJSONObject("responseContext");
                    if (rc != null) {
                        String vd = rc.optString("visitorData", "");
                        if (!vd.isEmpty()) {
                            visitorData = vd;
                            cacheVisitorData(vd);
                        }
                    }
                    JSONObject ps = vrResp.optJSONObject("playabilityStatus");
                    String status = ps != null ? ps.optString("status", "") : "";
                    if (isAgeRestrictedPlayability(ps)) {
                        markAgeRestricted(videoId);
                        Log.i(TAG, "age-restricted video id=" + videoId + "; skipping unauthenticated clients");
                        return null;
                    } else if (isBotGatePlayability(ps)) {
                        sVrBotBlockedUntilMs = now + VR_BOT_COOLDOWN_MS;
                        Log.i(TAG, "ANDROID_VR bot-gated (LOGIN_REQUIRED) for " + videoId + "; cooling down");
                    } else {
                        ResolvedStream stream = selectBestStream(vrResp, maxHeight, UA_ANDROID_VR);
                        if (stream != null && streamStartOk(stream)) {
                            Log.i(TAG, "selected ANDROID_VR stream id=" + videoId + " h=" + stream.height);
                            return stream;
                        }
                        Log.i(TAG, "ANDROID_VR unusable id=" + videoId + " status=" + status + " stream=" + (stream != null));
                    }
                }
            } catch (Throwable t) {
                Log.i(TAG, "ANDROID_VR failed: " + t.getClass().getSimpleName());
            }
        } else {
            Log.i(TAG, "ANDROID_VR skipped (cooldown active) id=" + videoId);
        }

        // 2. ANDROID 20.10.38 + Morphe PotHelper / MicroG PoTokens (with visitorData GVS token & videoId token)
        String gvsPot = null;
        String videoPot = null;
        boolean androidTried = false;
        if (context != null) {
            visitorData = getOrFetchVisitorData(visitorData);
            gvsPot = visitorData != null ? YouTubePotClient.mintToken(context, visitorData) : null;
            videoPot = YouTubePotClient.mintToken(context, videoId);
            if (gvsPot != null || videoPot != null) {
                androidTried = true;
                try {
                    JSONObject andResp = postPlayer(videoId, clientAndroid(), UA_ANDROID,
                            CLIENT_ID_ANDROID, CLIENT_VER_ANDROID,
                            videoPot != null ? videoPot : gvsPot, visitorData);
                    if (andResp != null && isAgeRestrictedPlayability(andResp.optJSONObject("playabilityStatus"))) {
                        markAgeRestricted(videoId);
                        Log.i(TAG, "age-restricted video id=" + videoId);
                        return null;
                    }
                    ResolvedStream base = selectBestStream(andResp, maxHeight, UA_ANDROID);
                    if (base != null) {
                        if (gvsPot != null) {
                            ResolvedStream candGvs = withPot(base, gvsPot);
                            if (streamStartOk(candGvs)) {
                                if (streamMidAudioOk(candGvs)) {
                                    Log.i(TAG, "selected ANDROID+gvsPot stream id=" + videoId + " h=" + candGvs.height);
                                    return candGvs;
                                }
                                if (bestPartial == null) bestPartial = candGvs;
                            }
                        }
                        if (videoPot != null && !videoPot.equals(gvsPot)) {
                            ResolvedStream candVid = withPot(base, videoPot);
                            if (streamStartOk(candVid)) {
                                if (streamMidAudioOk(candVid)) {
                                    Log.i(TAG, "selected ANDROID+videoPot stream id=" + videoId + " h=" + candVid.height);
                                    return candVid;
                                }
                                if (bestPartial == null) bestPartial = candVid;
                            }
                        }
                    } else {
                        Log.i(TAG, "ANDROID+PoT returned no stream id=" + videoId);
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "ANDROID+PoT failed: " + t.getClass().getSimpleName());
                }

                // 3. ANDROID_VR + PotHelper retry
                try {
                    JSONObject vrPot = postPlayer(videoId, clientAndroidVr(), UA_ANDROID_VR,
                            CLIENT_ID_ANDROID_VR, CLIENT_VER_ANDROID_VR,
                            videoPot != null ? videoPot : gvsPot, visitorData);
                    if (vrPot != null && isAgeRestrictedPlayability(vrPot.optJSONObject("playabilityStatus"))) {
                        markAgeRestricted(videoId);
                        Log.i(TAG, "age-restricted video id=" + videoId);
                        return null;
                    }
                    ResolvedStream base = selectBestStream(vrPot, maxHeight, UA_ANDROID_VR);
                    if (base != null) {
                        ResolvedStream stream = withPot(base, gvsPot != null ? gvsPot : videoPot);
                        if (streamStartOk(stream)) {
                            if (streamMidAudioOk(stream)) {
                                Log.i(TAG, "selected ANDROID_VR+PoT stream id=" + videoId + " h=" + stream.height);
                                return stream;
                            }
                            if (bestPartial == null) bestPartial = stream;
                        }
                    } else {
                        Log.i(TAG, "ANDROID_VR+PoT returned no stream id=" + videoId);
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "ANDROID_VR+PoT failed: " + t.getClass().getSimpleName());
                }
            } else {
                Log.i(TAG, "no PoToken available id=" + videoId);
            }
        }

        // 4. IOS 20.10.4 fallback (with full client headers)
        try {
            JSONObject iosResp = postPlayer(videoId, clientIos(), UA_IOS,
                    CLIENT_ID_IOS, CLIENT_VER_IOS, null, visitorData);
            if (iosResp != null && isAgeRestrictedPlayability(iosResp.optJSONObject("playabilityStatus"))) {
                markAgeRestricted(videoId);
                Log.i(TAG, "age-restricted video id=" + videoId);
                return null;
            }
            ResolvedStream stream = selectBestStream(iosResp, maxHeight, UA_IOS);
            if (stream != null && streamStartOk(stream)) {
                if (streamMidAudioOk(stream)) {
                    Log.i(TAG, "selected IOS stream id=" + videoId + " h=" + stream.height);
                    return stream;
                }
                if (bestPartial == null) bestPartial = stream;
            } else {
                Log.i(TAG, "IOS unusable id=" + videoId + " stream=" + (stream != null));
            }
        } catch (Throwable t) {
            Log.i(TAG, "IOS failed: " + t.getClass().getSimpleName());
        }

        // 5. ANDROID 20.10.38 without PoT (only if Step 2 did not already run ANDROID)
        if (bestPartial == null && !androidTried) {
            try {
                JSONObject andResp = postPlayer(videoId, clientAndroid(), UA_ANDROID,
                        CLIENT_ID_ANDROID, CLIENT_VER_ANDROID, null, visitorData);
                if (andResp != null && isAgeRestrictedPlayability(andResp.optJSONObject("playabilityStatus"))) {
                    markAgeRestricted(videoId);
                    Log.i(TAG, "age-restricted video id=" + videoId);
                    return null;
                }
                ResolvedStream stream = selectBestStream(andResp, maxHeight, UA_ANDROID);
                if (stream != null && streamStartOk(stream)) {
                    Log.i(TAG, "selected ANDROID stream id=" + videoId + " h=" + stream.height);
                    return stream;
                }
                Log.i(TAG, "ANDROID unusable id=" + videoId + " stream=" + (stream != null));
            } catch (Throwable t) {
                Log.i(TAG, "ANDROID failed: " + t.getClass().getSimpleName());
            }
        }

        // 6. Start-verified fallback (avoids bouncing to Joey WebView Error 153)
        if (bestPartial != null) {
            Log.i(TAG, "returning start-verified fallback stream id=" + videoId + " h=" + bestPartial.height);
            return bestPartial;
        }

        // 7. Complete failure
        Log.w(TAG, "all InnerTube clients failed for " + videoId);
        return null;
    }

    static ResolvedStream selectBestStream(JSONObject response, int maxHeight, String userAgent) {
        return selectBestStream(response, maxHeight, userAgent, true);
    }

    static ResolvedStream selectBestStream(JSONObject response, int maxHeight, String userAgent, boolean allowHls) {
        if (response == null) return null;
        JSONObject playability = response.optJSONObject("playabilityStatus");
        if (playability != null && !"OK".equals(playability.optString("status", ""))) {
            return null;
        }
        JSONObject streamingData = response.optJSONObject("streamingData");
        if (streamingData == null) return null;

        int capHeight = maxHeight > 0 ? maxHeight : 720;
        long expiresAt = System.currentTimeMillis() + STREAM_TTL_MS;
        JSONObject details = response.optJSONObject("videoDetails");
        String videoTitle = details != null ? details.optString("title", "") : "";

        // Try adaptive video + audio first for HD hardware-decoded DashMediaSource playback.
        JSONArray adaptive = streamingData.optJSONArray("adaptiveFormats");
        if (adaptive != null) {
            JSONObject bestVideo = pickBestVideo(adaptive, capHeight);
            JSONObject bestAudio = pickBestAudio(adaptive);
            if (bestVideo != null && bestAudio != null) {
                long durationMs = bestVideo.optLong("approxDurationMs", 0L);
                if (durationMs <= 0L) durationMs = bestAudio.optLong("approxDurationMs", 0L);
                if (durationMs <= 0L && details != null) {
                    long secs = details.optLong("lengthSeconds", 0L);
                    if (secs > 0L) durationMs = secs * 1000L;
                }
                JSONObject vInit = bestVideo.optJSONObject("initRange");
                JSONObject vIdx = bestVideo.optJSONObject("indexRange");
                JSONObject aInit = bestAudio.optJSONObject("initRange");
                JSONObject aIdx = bestAudio.optJSONObject("indexRange");
                String vRawMime = bestVideo.optString("mimeType", "");
                String aRawMime = bestAudio.optString("mimeType", "");
                return new ResolvedStream(
                        bestVideo.optString("url"),
                        bestAudio.optString("url"),
                        false,
                        bestVideo.optInt("height"),
                        userAgent,
                        expiresAt,
                        bestAudio.optLong("contentLength", 0L),
                        bestVideo.optLong("contentLength", 0L),
                        videoTitle,
                        durationMs,
                        baseMime(vRawMime),
                        extractCodecs(vRawMime),
                        bestVideo.optInt("width", 0),
                        bestVideo.optInt("fps", 30),
                        bestVideo.optInt("bitrate", 0),
                        String.valueOf(bestVideo.optInt("itag", 0)),
                        vInit != null ? vInit.optLong("start", 0L) : 0L,
                        vInit != null ? vInit.optLong("end", 0L) : 0L,
                        vIdx != null ? vIdx.optLong("start", 0L) : 0L,
                        vIdx != null ? vIdx.optLong("end", 0L) : 0L,
                        baseMime(aRawMime),
                        extractCodecs(aRawMime),
                        bestAudio.optInt("bitrate", 0),
                        bestAudio.optInt("audioSampleRate", 44100),
                        String.valueOf(bestAudio.optInt("itag", 0)),
                        aInit != null ? aInit.optLong("start", 0L) : 0L,
                        aInit != null ? aInit.optLong("end", 0L) : 0L,
                        aIdx != null ? aIdx.optLong("start", 0L) : 0L,
                        aIdx != null ? aIdx.optLong("end", 0L) : 0L
                );
            }
        }

        // Next: HLS manifest (live streams or iOS responses)
        if (allowHls) {
            String hls = streamingData.optString("hlsManifestUrl", "");
            if (!hls.isEmpty()) {
                return new ResolvedStream(hls, null, true, capHeight, userAgent, expiresAt, 0L, 0L, videoTitle,
                        0L, "", "", 0, 0, 0, "", 0L, 0L, 0L, 0L,
                        "", "", 0, 0, "", 0L, 0L, 0L, 0L);
            }
        }

        // Fallback: progressive muxed MP4
        JSONArray formats = streamingData.optJSONArray("formats");
        if (formats != null) {
            JSONObject bestMuxed = pickBestVideo(formats, capHeight);
            if (bestMuxed != null) {
                String mRawMime = bestMuxed.optString("mimeType", "");
                return new ResolvedStream(
                        bestMuxed.optString("url"),
                        null,
                        false,
                        bestMuxed.optInt("height"),
                        userAgent,
                        expiresAt,
                        0L,
                        bestMuxed.optLong("contentLength", 0L),
                        videoTitle,
                        bestMuxed.optLong("approxDurationMs", 0L),
                        baseMime(mRawMime),
                        extractCodecs(mRawMime),
                        bestMuxed.optInt("width", 0),
                        bestMuxed.optInt("fps", 30),
                        bestMuxed.optInt("bitrate", 0),
                        String.valueOf(bestMuxed.optInt("itag", 0)),
                        0L, 0L, 0L, 0L,
                        "", "", 0, 0, "", 0L, 0L, 0L, 0L
                );
            }
        }
        return null;
    }

    private static JSONObject pickBestVideo(JSONArray formats, int maxHeight) {
        JSONObject bestUnderCap = null;
        JSONObject lowestOverCap = null;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String url = f.optString("url", "");
            if (url.isEmpty()) continue;
            String mime = f.optString("mimeType", "").toLowerCase(Locale.US);
            if (!mime.startsWith("video/")) continue;
            int h = f.optInt("height", 0);
            if (h <= 0) continue;

            if (h <= maxHeight) {
                if (bestUnderCap == null || compareVideo(f, bestUnderCap) > 0) {
                    bestUnderCap = f;
                }
            } else {
                if (lowestOverCap == null) {
                    lowestOverCap = f;
                } else {
                    int lh = lowestOverCap.optInt("height", Integer.MAX_VALUE);
                    if (h < lh || (h == lh && compareVideo(f, lowestOverCap) > 0)) {
                        lowestOverCap = f;
                    }
                }
            }
        }
        return bestUnderCap != null ? bestUnderCap : lowestOverCap;
    }

    private static int compareVideo(JSONObject a, JSONObject b) {
        int ah = a.optInt("height", 0);
        int bh = b.optInt("height", 0);
        if (ah != bh) return Integer.compare(ah, bh);

        int ac = videoCodecRank(a.optString("mimeType", ""));
        int bc = videoCodecRank(b.optString("mimeType", ""));
        if (ac != bc) return Integer.compare(ac, bc);

        int af = Math.min(60, a.optInt("fps", 30));
        int bf = Math.min(60, b.optInt("fps", 30));
        if (af != bf) return Integer.compare(af, bf);

        return Integer.compare(a.optInt("bitrate", 0), b.optInt("bitrate", 0));
    }

    private static int videoCodecRank(String mimeType) {
        String lower = mimeType == null ? "" : mimeType.toLowerCase(Locale.US);
        if (lower.contains("avc1")) return 3;
        if (lower.contains("vp9") || lower.contains("vp09")) return 2;
        if (lower.contains("av01")) return 1;
        return 0;
    }

    private static JSONObject pickBestAudio(JSONArray formats) {
        boolean anyDefault = false;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null || f.optString("url", "").isEmpty()) continue;
            if (!f.optString("mimeType", "").toLowerCase(Locale.US).startsWith("audio/")) continue;
            JSONObject track = f.optJSONObject("audioTrack");
            if (track != null && track.optBoolean("audioIsDefault", false)) {
                anyDefault = true;
                break;
            }
        }

        JSONObject best = null;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null || f.optString("url", "").isEmpty()) continue;
            String mime = f.optString("mimeType", "").toLowerCase(Locale.US);
            if (!mime.startsWith("audio/")) continue;
            if (anyDefault) {
                JSONObject track = f.optJSONObject("audioTrack");
                if (track == null || !track.optBoolean("audioIsDefault", false)) continue;
            }
            if (best == null || compareAudio(f, best) > 0) {
                best = f;
            }
        }
        return best;
    }

    private static int compareAudio(JSONObject a, JSONObject b) {
        int abr = a.optInt("bitrate", 0);
        int bbr = b.optInt("bitrate", 0);
        boolean aIdeal = abr > 0 && abr <= 192_000;
        boolean bIdeal = bbr > 0 && bbr <= 192_000;
        if (aIdeal != bIdeal) return aIdeal ? 1 : -1;
        if (aIdeal) {
            if (abr >= 96_000 && bbr >= 96_000) {
                int ac = audioCodecRank(a.optString("mimeType", ""));
                int bc = audioCodecRank(b.optString("mimeType", ""));
                if (ac != bc) return Integer.compare(ac, bc);
            }
            if (abr != bbr) return Integer.compare(abr, bbr);
        } else {
            if (abr != bbr) return Integer.compare(bbr, abr);
        }
        int ac = audioCodecRank(a.optString("mimeType", ""));
        int bc = audioCodecRank(b.optString("mimeType", ""));
        return Integer.compare(ac, bc);
    }

    private static int audioCodecRank(String mimeType) {
        String lower = mimeType == null ? "" : mimeType.toLowerCase(Locale.US);
        if (lower.contains("mp4a")) return 2;
        if (lower.contains("opus")) return 1;
        return 0;
    }

    private static String baseMime(String mimeType) {
        if (mimeType == null) return "";
        int semi = mimeType.indexOf(';');
        return (semi >= 0 ? mimeType.substring(0, semi) : mimeType).trim();
    }

    private static String extractCodecs(String mimeType) {
        if (mimeType == null) return "";
        int idx = mimeType.indexOf("codecs=\"");
        if (idx < 0) return "";
        int start = idx + 8;
        int end = mimeType.indexOf('"', start);
        return end > start ? mimeType.substring(start, end) : "";
    }

    private static String xmlEscape(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default: sb.append(c); break;
            }
        }
        return sb.toString();
    }

    static String buildDashMpd(PlaybackEntry e) {
        String dur = String.format(Locale.US, "PT%.3fS", e.durationMs / 1000.0);
        int vw = e.width > 0 ? e.width : Math.round(e.height * 16f / 9f);
        int vfps = e.fps > 0 ? e.fps : 30;
        int vbw = e.videoBitrate > 0 ? e.videoBitrate : 1_000_000;
        int abw = e.audioBitrate > 0 ? e.audioBitrate : 128_000;
        int asr = e.audioSampleRate > 0 ? e.audioSampleRate : 44100;
        StringBuilder sb = new StringBuilder(1024);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\"")
                .append(" mediaPresentationDuration=\"").append(dur).append('"')
                .append(" minBufferTime=\"PT1.5S\"")
                .append(" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\">")
                .append("<Period id=\"0\" start=\"PT0S\">")
                .append("<AdaptationSet id=\"0\" contentType=\"video\" mimeType=\"").append(xmlEscape(e.videoMime))
                .append("\" subsegmentAlignment=\"true\">")
                .append("<Representation id=\"").append(xmlEscape(e.videoItag))
                .append("\" codecs=\"").append(xmlEscape(e.videoCodecs))
                .append("\" bandwidth=\"").append(vbw)
                .append("\" width=\"").append(vw)
                .append("\" height=\"").append(e.height)
                .append("\" frameRate=\"").append(vfps).append("\">")
                .append("<BaseURL>").append(xmlEscape(e.videoUrl)).append("</BaseURL>")
                .append("<SegmentBase indexRange=\"").append(e.videoIndexStart).append('-').append(e.videoIndexEnd).append("\">")
                .append("<Initialization range=\"").append(e.videoInitStart).append('-').append(e.videoInitEnd).append("\"/>")
                .append("</SegmentBase>")
                .append("</Representation></AdaptationSet>")
                .append("<AdaptationSet id=\"1\" contentType=\"audio\" mimeType=\"").append(xmlEscape(e.audioMime))
                .append("\" subsegmentAlignment=\"true\">")
                .append("<Representation id=\"").append(xmlEscape(e.audioItag))
                .append("\" codecs=\"").append(xmlEscape(e.audioCodecs))
                .append("\" bandwidth=\"").append(abw)
                .append("\" audioSamplingRate=\"").append(asr).append("\">")
                .append("<BaseURL>").append(xmlEscape(e.audioUrl)).append("</BaseURL>")
                .append("<SegmentBase indexRange=\"").append(e.audioIndexStart).append('-').append(e.audioIndexEnd).append("\">")
                .append("<Initialization range=\"").append(e.audioInitStart).append('-').append(e.audioInitEnd).append("\"/>")
                .append("</SegmentBase>")
                .append("</Representation></AdaptationSet>")
                .append("</Period></MPD>");
        return sb.toString();
    }

    private static ResolvedStream withPot(ResolvedStream stream, String pot) {
        if (stream == null || pot == null || pot.isEmpty()) return stream;
        String video = appendPot(stream.videoUrl, pot);
        String audio = stream.audioUrl == null ? null : appendPot(stream.audioUrl, pot);
        return new ResolvedStream(
                video, audio, stream.isHls, stream.height, stream.userAgent,
                stream.expiresAtMs, stream.audioContentLength, stream.videoContentLength, stream.videoTitle, stream.durationMs,
                stream.videoMime, stream.videoCodecs, stream.width, stream.fps, stream.videoBitrate, stream.videoItag,
                stream.videoInitStart, stream.videoInitEnd, stream.videoIndexStart, stream.videoIndexEnd,
                stream.audioMime, stream.audioCodecs, stream.audioBitrate, stream.audioSampleRate, stream.audioItag,
                stream.audioInitStart, stream.audioInitEnd, stream.audioIndexStart, stream.audioIndexEnd
        );
    }

    private static String appendPot(String url, String pot) {
        if (url == null || url.isEmpty() || url.contains("pot=")) return url;
        try {
            String enc = URLEncoder.encode(pot, "UTF-8");
            return url + (url.indexOf('?') >= 0 ? "&" : "?") + "pot=" + enc;
        } catch (Throwable ignored) {
            return url;
        }
    }

    private static JSONObject clientAndroidVr() throws Exception {
        JSONObject c = new JSONObject();
        c.put("clientName", "ANDROID_VR");
        c.put("clientVersion", "1.60.19");
        c.put("deviceMake", "Oculus");
        c.put("deviceModel", "Quest 3");
        c.put("osName", "Android");
        c.put("osVersion", "12L");
        c.put("androidSdkVersion", 32);
        c.put("hl", "en");
        c.put("gl", "US");
        return c;
    }

    private static JSONObject clientAndroid() throws Exception {
        JSONObject c = new JSONObject();
        c.put("clientName", "ANDROID");
        c.put("clientVersion", "20.10.38");
        c.put("osName", "Android");
        c.put("osVersion", "14");
        c.put("androidSdkVersion", 34);
        c.put("hl", "en");
        c.put("gl", "US");
        return c;
    }

    private static JSONObject clientIos() throws Exception {
        JSONObject c = new JSONObject();
        c.put("clientName", "IOS");
        c.put("clientVersion", "20.10.4");
        c.put("deviceMake", "Apple");
        c.put("deviceModel", "iPhone16,2");
        c.put("osName", "iPhone");
        c.put("osVersion", "18.3.2.22D82");
        c.put("hl", "en");
        c.put("gl", "US");
        return c;
    }

    private static JSONObject clientTvEmbed() throws Exception {
        JSONObject c = new JSONObject();
        c.put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER");
        c.put("clientVersion", "2.0");
        c.put("hl", "en");
        c.put("gl", "US");
        return c;
    }

    private static void cacheVisitorData(String vd) {
        if (vd == null || vd.isEmpty()) return;
        sCachedVisitorData = vd;
        sCachedVisitorExpiresAtMs = System.currentTimeMillis() + VISITOR_TTL_MS;
    }

    private static String getOrFetchVisitorData(String existing) {
        if (existing != null && !existing.isEmpty()) {
            cacheVisitorData(existing);
            return existing;
        }
        long now = System.currentTimeMillis();
        String cached = sCachedVisitorData;
        if (cached != null && !cached.isEmpty() && now < sCachedVisitorExpiresAtMs) {
            return cached;
        }
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject()
                    .put("context", new JSONObject().put("client", clientAndroid()));
            conn = (HttpURLConnection) new URL(VISITOR_ENDPOINT).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(6_000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", UA_ANDROID);
            conn.setRequestProperty("Origin", "https://www.youtube.com");
            conn.setRequestProperty("X-YouTube-Client-Name", CLIENT_ID_ANDROID);
            conn.setRequestProperty("X-YouTube-Client-Version", CLIENT_VER_ANDROID);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code / 100 != 2) {
                Log.i(TAG, "visitor_id HTTP " + code);
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 256 * 1024) {
                    out.write(buf, 0, n);
                }
            }
            JSONObject resp = new JSONObject(out.toString("UTF-8"));
            JSONObject rc = resp.optJSONObject("responseContext");
            String vd = rc != null ? rc.optString("visitorData", "") : "";
            if (!vd.isEmpty()) {
                cacheVisitorData(vd);
                Log.i(TAG, "fetched fresh visitorData len=" + vd.length());
                return vd;
            }
        } catch (Throwable t) {
            Log.i(TAG, "visitor_id fetch failed: " + t.getClass().getSimpleName());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static JSONObject postPlayer(
            String videoId,
            JSONObject client,
            String userAgent,
            String clientId,
            String clientVersion,
            String poToken,
            String visitorData
    ) throws Exception {
        if (visitorData != null && !visitorData.isEmpty()) {
            client.put("visitorData", visitorData);
        }
        JSONObject context = new JSONObject().put("client", client);
        JSONObject body = new JSONObject()
                .put("videoId", videoId)
                .put("context", context)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);
        if (poToken != null && !poToken.isEmpty()) {
            body.put("serviceIntegrityDimensions", new JSONObject().put("poToken", poToken));
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(PLAYER_ENDPOINT).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(8_000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setRequestProperty("Origin", "https://www.youtube.com");
            if (clientId != null && !clientId.isEmpty()) {
                conn.setRequestProperty("X-YouTube-Client-Name", clientId);
            }
            if (clientVersion != null && !clientVersion.isEmpty()) {
                conn.setRequestProperty("X-YouTube-Client-Version", clientVersion);
            }
            if (visitorData != null && !visitorData.isEmpty()) {
                conn.setRequestProperty("X-Goog-Visitor-Id", visitorData);
            }
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code / 100 != 2) {
                Log.i(TAG, "postPlayer HTTP " + code + " client=" + client.optString("clientName", "?") + " id=" + videoId);
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 2 * 1024 * 1024) {
                    out.write(buf, 0, n);
                }
            }
            return new JSONObject(out.toString("UTF-8"));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean streamStartOk(ResolvedStream stream) {
        if (stream == null) return false;
        int code = stream.isHls
                ? probeRange(stream.videoUrl, stream.userAgent, -1L, -1L)
                : probeRange(stream.videoUrl, stream.userAgent, 0L, 1023L);
        if (code == 200 || code == 206) return true;
        Log.i(TAG, "streamStartOk failed code=" + code + " hls=" + stream.isHls);
        return false;
    }

    private static boolean streamMidAudioOk(ResolvedStream stream) {
        if (stream == null || stream.isHls || stream.audioUrl == null || stream.audioUrl.isEmpty()) {
            return true;
        }
        long len = stream.audioContentLength;
        long mid = len > 2_000_000L ? len / 2L : (len > 256_000L ? len - 2048L : 0L);
        if (mid <= 0L) return true;
        int code = probeRange(stream.audioUrl, stream.userAgent, mid, mid + 1023L);
        if (code == 200 || code == 206) return true;
        Log.i(TAG, "streamMidAudioOk failed code=" + code + " offset=" + mid + " len=" + len);
        return false;
    }

    private static int probeRange(String url, String userAgent, long startByte, long endByte) {
        if (url == null || url.isEmpty()) return -1;
        String current = url;
        for (int hops = 0; hops < 4; hops++) {
            HttpURLConnection conn = null;
            InputStream in = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(4_000);
                conn.setReadTimeout(4_000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", userAgent);
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (startByte >= 0L && endByte >= startByte) {
                    conn.setRequestProperty("Range", "bytes=" + startByte + "-" + endByte);
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isEmpty()) return code;
                    current = new URL(new URL(current), location).toString();
                    continue;
                }
                in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (in != null) {
                    byte[] drain = new byte[1024];
                    int read = 0;
                    while (read < 2048 && in.read(drain, 0, drain.length) > 0) {
                        read += drain.length;
                    }
                }
                return code;
            } catch (Throwable t) {
                Log.i(TAG, "probeRange failed: " + t.getClass().getSimpleName());
                return -1;
            } finally {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (conn != null) conn.disconnect();
            }
        }
        return -1;
    }

    // endregion

    // region reflection & fallback helpers

    private static boolean consumeBypass(String url) {
        long now = System.currentTimeMillis();
        Long until = BYPASS_ONCE.remove(url);
        if (BYPASS_ONCE.size() > 16) {
            BYPASS_ONCE.entrySet().removeIf(e -> e.getValue() < now);
        }
        return until != null && until >= now;
    }

    private static void fallbackToJoey(Context context, String url, Activity viewer) {
        Log.i(TAG, "fallbackToJoey url=" + url);
        try {
            if (context != null && url != null) {
                ParsedLink parsed = parseUrl(url);
                String target = parsed != null ? canonicalUrl(parsed) : url;
                String vid = parsed != null ? parsed.videoId : extractVideoId(url);
                boolean ageRestricted = isRecentlyAgeRestricted(vid);
                try {
                    Toast.makeText(
                            context,
                            ageRestricted
                                    ? "Age-restricted video \u2014 opening in YouTube"
                                    : "Opening in YouTube",
                            Toast.LENGTH_SHORT
                    ).show();
                } catch (Throwable ignored) {
                }

                boolean openedExternal = false;
                try {
                    Intent external = new Intent(Intent.ACTION_VIEW, Uri.parse(target));
                    if (!(context instanceof Activity)) {
                        external.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    context.startActivity(external);
                    openedExternal = true;
                } catch (Throwable t) {
                    Log.i(TAG, "external YouTube open failed: " + t.getClass().getSimpleName());
                }

                if (!openedExternal) {
                    long until = System.currentTimeMillis() + BYPASS_TTL_MS;
                    BYPASS_ONCE.put(url, until);
                    if (vid != null) {
                        BYPASS_ONCE.put("yt:" + vid, until);
                    }
                    Class<?> router = Class.forName("fb.a");
                    Method open = router.getMethod("F",
                            Context.class, String.class, String.class, String.class, boolean.class, Boolean.class);
                    open.invoke(null, context, url, null, null, Boolean.TRUE, null);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "fallbackToJoey failed: " + t.getClass().getSimpleName());
        } finally {
            if (viewer != null && !viewer.isFinishing()
                    && "o.o.joey.Activities.PhotoViewer".equals(viewer.getClass().getName())) {
                viewer.finish();
            }
        }
    }

    static boolean isPeekViewer(Object resolver) {
        Object cb = resolverCallback(resolver);
        if (cb == null || !"ja.v".equals(cb.getClass().getName())) return false;
        try {
            Field f = sViewerIsPeekField;
            if (f == null) {
                f = cb.getClass().getDeclaredField("X");
                f.setAccessible(true);
                sViewerIsPeekField = f;
            }
            return f.getBoolean(cb);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isViewerDetached(Object resolver) {
        Object cb = resolverCallback(resolver);
        if (cb == null || !"ja.v".equals(cb.getClass().getName())) return false;
        try {
            Class<?> cls = cb.getClass();
            Object added = cls.getMethod("isAdded").invoke(cb);
            if (!Boolean.TRUE.equals(added)) return true;
            Object removing = cls.getMethod("isRemoving").invoke(cb);
            if (Boolean.TRUE.equals(removing)) return true;
            Object detached = cls.getMethod("isDetached").invoke(cb);
            if (Boolean.TRUE.equals(detached)) return true;
            Object view = cls.getMethod("getView").invoke(cb);
            if (view == null) return true;
            Object act = cls.getMethod("getActivity").invoke(cb);
            return !(act instanceof Activity) || ((Activity) act).isFinishing();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void deliverPeekFallback(Object resolver, Context context, String videoId) {
        try {
            if (isRecentlyAgeRestricted(videoId) && context != null) {
                Toast.makeText(
                        context,
                        "Age-restricted video \u2014 tap to open in YouTube",
                        Toast.LENGTH_SHORT
                ).show();
            }
        } catch (Throwable ignored) {
        }
        String thumb = videoId != null ? PEEK_FALLBACK_THUMB.get(videoId) : null;
        if (thumb == null || thumb.isEmpty()) {
            thumb = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
        }
        try {
            Method m = sResolverLoadImageMethod;
            if (m == null) {
                m = resolver.getClass().getDeclaredMethod("n", String.class);
                m.setAccessible(true);
                sResolverLoadImageMethod = m;
            }
            Log.i(TAG, "peek fallback thumb id=" + videoId);
            m.invoke(resolver, thumb);
        } catch (Throwable t) {
            Log.w(TAG, "deliverPeekFallback failed: " + t.getClass().getSimpleName());
        }
    }

    private static Object createDataSourceFactory(String userAgent) throws Exception {
        try {
            Class<?> appCls = Class.forName("o.o.joey.MyApplication");
            Class<?> meterCls = Class.forName("com.google.android.exoplayer2.upstream.DefaultBandwidthMeter");
            Method factoryMethod = appCls.getMethod("o", meterCls, String.class);
            Object factory = factoryMethod.invoke(null, null, userAgent);
            if (factory != null) return factory;
        } catch (Throwable ignored) {
        }
        Class<?> httpFactoryCls = Class.forName("com.google.android.exoplayer2.upstream.DefaultHttpDataSource$Factory");
        Object httpFactory = httpFactoryCls.getConstructor().newInstance();
        httpFactoryCls.getMethod("c", String.class).invoke(httpFactory, userAgent);
        return httpFactory;
    }

    private static void applyInitialSeek(Object controller, long startMs) {
        try {
            Class<?> cls = controller.getClass();
            Field win = sControllerWindowField;
            Field pos = sControllerPositionField;
            if (win == null || pos == null) {
                win = cls.getDeclaredField("n");
                win.setAccessible(true);
                pos = cls.getDeclaredField("o");
                pos.setAccessible(true);
                sControllerWindowField = win;
                sControllerPositionField = pos;
            }
            win.setInt(controller, 0);
            pos.setLong(controller, startMs);
        } catch (Throwable t) {
            Log.d(TAG, "applyInitialSeek failed: " + t.getClass().getSimpleName());
        }
    }

    private static void markViewerVideoUrl(Object resolver, String url) {
        try {
            Field isVideo = sResolverIsVideoField;
            if (isVideo == null) {
                isVideo = resolver.getClass().getDeclaredField("h");
                isVideo.setAccessible(true);
                sResolverIsVideoField = isVideo;
            }
            isVideo.setBoolean(resolver, true);
        } catch (Throwable t) {
            Log.d(TAG, "markViewerVideoUrl(h) failed: " + t.getClass().getSimpleName());
        }
        try {
            Object cb = resolverCallback(resolver);
            if (cb != null && "ja.v".equals(cb.getClass().getName())) {
                Field yField = sViewerUrlField;
                if (yField == null) {
                    yField = cb.getClass().getDeclaredField("y");
                    yField.setAccessible(true);
                    sViewerUrlField = yField;
                }
                yField.set(cb, url);
            }
        } catch (Throwable t) {
            Log.d(TAG, "markViewerVideoUrl(y) failed: " + t.getClass().getSimpleName());
        }
    }

    private static Object resolverCallback(Object resolver) {
        try {
            Field f = sResolverCallbackField;
            if (f == null) {
                f = resolver.getClass().getDeclaredField("e");
                f.setAccessible(true);
                sResolverCallbackField = f;
            }
            return f.get(resolver);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isCancelled(Object resolver) {
        try {
            Field f = sResolverCancelledField;
            if (f == null) {
                f = resolver.getClass().getDeclaredField("m");
                f.setAccessible(true);
                sResolverCancelledField = f;
            }
            return f.getBoolean(resolver);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void deliverToViewer(Object resolver, String syntheticKey) {
        try {
            Method m = sResolverDeliverMethod;
            if (m == null) {
                m = resolver.getClass().getDeclaredMethod("e", String.class);
                m.setAccessible(true);
                sResolverDeliverMethod = m;
            }
            m.invoke(resolver, syntheticKey);
        } catch (Throwable t) {
            Log.w(TAG, "deliverToViewer failed: " + t.getClass().getSimpleName());
        }
    }

    private static Activity resolveActivity(Object resolver) {
        Object cb = resolverCallback(resolver);
        if (cb == null) return null;
        if (cb instanceof Activity) return (Activity) cb;
        try {
            Method getActivity = cb.getClass().getMethod("getActivity");
            Object act = getActivity.invoke(cb);
            if (act instanceof Activity) return (Activity) act;
        } catch (Throwable ignored) {
        }
        try {
            Method m = cb.getClass().getMethod("h");
            Object act = m.invoke(cb);
            if (act instanceof Activity) return (Activity) act;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Context resolveContext(Object resolver) {
        Activity act = resolveActivity(resolver);
        if (act != null) return act;
        Object cb = resolverCallback(resolver);
        if (cb != null) {
            try {
                Method getContext = cb.getClass().getMethod("getContext");
                Object ctx = getContext.invoke(cb);
                if (ctx instanceof Context) return (Context) ctx;
            } catch (Throwable ignored) {
            }
        }
        return ModernUi.getContext();
    }

    private static boolean isFeedHolderActive(Object holder, String expectedUrl, int expectedGen) {
        synchronized (FEED_PENDING) {
            FeedPending fp = FEED_PENDING.get(holder);
            if (fp == null || fp.gen != expectedGen) return false;
        }
        if (isFeedPaused(holder)) return false;
        if (!expectedUrl.equals(feedUrl(holder))) return false;
        if (feedPlayer(holder) != null) return false;
        View view = feedView(holder);
        return view == null || view.isAttachedToWindow();
    }

    private static String feedUrl(Object holder) {
        try {
            Field f = sFeedUrlField;
            if (f == null) {
                f = holder.getClass().getDeclaredField("L");
                f.setAccessible(true);
                sFeedUrlField = f;
            }
            Object val = f.get(holder);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isFeedPaused(Object holder) {
        try {
            Field f = sFeedPausedField;
            if (f == null) {
                f = holder.getClass().getDeclaredField("H");
                f.setAccessible(true);
                sFeedPausedField = f;
            }
            return f.getBoolean(holder);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object feedPlayer(Object holder) {
        try {
            Field f = sFeedPlayerField;
            if (f == null) {
                f = holder.getClass().getDeclaredField("G");
                f.setAccessible(true);
                sFeedPlayerField = f;
            }
            return f.get(holder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static View feedView(Object holder) {
        try {
            Field f = sFeedViewField;
            if (f == null) {
                f = holder.getClass().getDeclaredField("v");
                f.setAccessible(true);
                sFeedViewField = f;
            }
            Object val = f.get(holder);
            return val instanceof View ? (View) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void initFeedPlayer(Object holder) throws Exception {
        Method m = sFeedInitMethod;
        if (m == null) {
            m = holder.getClass().getDeclaredMethod("C");
            m.setAccessible(true);
            sFeedInitMethod = m;
        }
        m.invoke(holder);
    }

    private static void deliverToFeedHolder(Object holder, String syntheticKey) throws Exception {
        Method m = sFeedDeliverMethod;
        if (m == null) {
            m = holder.getClass().getDeclaredMethod("e", String.class);
            m.setAccessible(true);
            sFeedDeliverMethod = m;
        }
        m.invoke(holder, syntheticKey);
    }

    // endregion
}
