package app.mightymorphing.extension.joey;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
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
    private static final String SYNTHETIC_PREFIX = "https://morphe-yt.invalid/";
    private static final long STREAM_TTL_MS = 2L * 60 * 60 * 1000L;
    private static final long BYPASS_TTL_MS = 5_000L;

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

    private static final ExecutorService LOADER = CommentMedia.idlePool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger SEQ = new AtomicInteger(1);

    private static final LruCache<String, ResolvedStream> STREAM_CACHE = new LruCache<>(32);
    private static final LruCache<String, PlaybackEntry> PLAYBACK_ENTRIES = new LruCache<>(32);
    private static final Map<String, Long> BYPASS_ONCE = new ConcurrentHashMap<>();

    private static volatile Field sResolverCallbackField;
    private static volatile Field sResolverCancelledField;
    private static volatile Method sResolverDeliverMethod;
    private static volatile Field sControllerWindowField;
    private static volatile Field sControllerPositionField;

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

        ResolvedStream(String videoUrl, String audioUrl, boolean isHls, int height, String userAgent, long expiresAtMs) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isHls = isHls;
            this.height = height;
            this.userAgent = userAgent;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class PlaybackEntry {
        final String videoUrl;
        final String audioUrl;
        final boolean isHls;
        final String userAgent;
        final long startMs;
        volatile boolean seekApplied;

        PlaybackEntry(ResolvedStream stream, long startMs) {
            this.videoUrl = stream.videoUrl;
            this.audioUrl = stream.audioUrl;
            this.isHls = stream.isHls;
            this.userAgent = stream.userAgent;
            this.startMs = startMs;
        }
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
            if (parsed == null) return false;

            Class<?> photoViewer = Class.forName("o.o.joey.Activities.PhotoViewer");
            Intent intent = new Intent(context, photoViewer);
            intent.putExtra("url", url);
            intent.putExtra("dp", url);
            intent.putExtra("SAPVE", false);
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "intercept failed: " + t.getClass().getSimpleName());
            return false;
        }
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

            Context ctx = resolveContext(resolver);
            LOADER.execute(() -> {
                if (isCancelled(resolver)) return;
                Context useCtx = ctx != null ? ctx : ModernUi.getContext();
                int maxH = useCtx != null ? MorpheSettings.youtubeMaxHeight(useCtx) : 720;
                ResolvedStream stream = getOrExtract(useCtx, parsed.videoId, maxH);
                MAIN.post(() -> {
                    if (isCancelled(resolver)) return;
                    if (stream != null) {
                        String key = SYNTHETIC_PREFIX + parsed.videoId + "/" + SEQ.getAndIncrement() + ".mp4";
                        PLAYBACK_ENTRIES.put(key, new PlaybackEntry(stream, parsed.startMs));
                        deliverToViewer(resolver, key);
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

            if (entry.isHls) {
                Object mediaItem = fromUri.invoke(null, Uri.parse(entry.videoUrl));
                Class<?> hlsFactoryCls = Class.forName("com.google.android.exoplayer2.source.hls.HlsMediaSource$Factory");
                Class<?> dsFactoryIface = Class.forName("com.google.android.exoplayer2.upstream.DataSource$Factory");
                Object hlsFactory = hlsFactoryCls.getConstructor(dsFactoryIface).newInstance(dsFactory);
                return hlsFactoryCls.getMethod("e", mediaItemCls).invoke(hlsFactory, mediaItem);
            }

            Class<?> progFactoryCls = Class.forName("com.google.android.exoplayer2.source.ProgressiveMediaSource$Factory");
            Class<?> dsFactoryIface = Class.forName("com.google.android.exoplayer2.upstream.DataSource$Factory");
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
                return ctor.newInstance(Boolean.TRUE, Boolean.FALSE, sources);
            }
            return videoSource;
        } catch (Throwable t) {
            Log.w(TAG, "buildMediaSource failed", t);
            return null;
        }
    }

    // endregion

    // region parsing

    static ParsedLink parseUrl(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String trimmed = raw.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (Throwable ignored) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
            return null;
        }
        String host = uri.getHost();
        if (host == null) return null;
        String lowerHost = host.toLowerCase(Locale.US);
        if (lowerHost.startsWith("www.")) lowerHost = lowerHost.substring(4);

        boolean isShortHost = "youtu.be".equals(lowerHost);
        boolean isYouTubeHost = "youtube.com".equals(lowerHost)
                || "m.youtube.com".equals(lowerHost)
                || "music.youtube.com".equals(lowerHost)
                || "youtube-nocookie.com".equals(lowerHost);
        if (!isShortHost && !isYouTubeHost) return null;

        String path = uri.getPath();
        if (path == null) path = "";
        String query = uri.getRawQuery();
        String fragment = uri.getRawFragment();

        String videoId = null;
        if (isShortHost) {
            videoId = firstSegment(path);
        } else if ("/watch".equals(path) || path.startsWith("/watch/")) {
            videoId = queryParam(query, "v");
        } else if (path.startsWith("/shorts/")) {
            videoId = firstSegment(path.substring("/shorts/".length()));
        } else if (path.startsWith("/embed/")) {
            videoId = firstSegment(path.substring("/embed/".length()));
        } else if (path.startsWith("/live/")) {
            videoId = firstSegment(path.substring("/live/".length()));
        } else if (path.startsWith("/v/")) {
            videoId = firstSegment(path.substring("/v/".length()));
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

    private static ResolvedStream getOrExtract(Context context, String videoId, int maxHeight) {
        String cacheKey = videoId + "@" + maxHeight;
        long now = System.currentTimeMillis();
        ResolvedStream cached = STREAM_CACHE.get(cacheKey);
        if (cached != null && cached.expiresAtMs > now) {
            return cached;
        }
        ResolvedStream fresh = extractStream(context, videoId, maxHeight);
        if (fresh != null) {
            STREAM_CACHE.put(cacheKey, fresh);
        }
        return fresh;
    }

    static ResolvedStream extractStream(Context context, String videoId, int maxHeight) {
        String visitorData = null;

        // 1. Primary: ANDROID_VR (direct unencrypted adaptive streams, no JS cipher needed)
        try {
            JSONObject vrResp = postPlayer(videoId, clientAndroidVr(), UA_ANDROID_VR, null, null);
            if (vrResp != null) {
                JSONObject rc = vrResp.optJSONObject("responseContext");
                if (rc != null) {
                    String vd = rc.optString("visitorData", "");
                    if (!vd.isEmpty()) visitorData = vd;
                }
                ResolvedStream stream = selectBestStream(vrResp, maxHeight, UA_ANDROID_VR);
                if (stream != null && headOk(stream.videoUrl, stream.userAgent)) {
                    return stream;
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "ANDROID_VR failed: " + t.getClass().getSimpleName());
        }

        // 2. PoToken retry via Morphe PotHelper / MicroG if installed
        if (context != null) {
            String pot = YouTubePotClient.mintToken(context, videoId);
            if ((pot == null || pot.isEmpty()) && visitorData != null) {
                pot = YouTubePotClient.mintToken(context, visitorData);
            }
            if (pot != null && !pot.isEmpty()) {
                try {
                    JSONObject vrPot = postPlayer(videoId, clientAndroidVr(), UA_ANDROID_VR, pot, visitorData);
                    ResolvedStream stream = vrPot == null ? null : withPot(selectBestStream(vrPot, maxHeight, UA_ANDROID_VR), pot);
                    if (stream != null && headOk(stream.videoUrl, stream.userAgent)) {
                        return stream;
                    }
                } catch (Throwable t) {
                    Log.d(TAG, "ANDROID_VR+PoT failed: " + t.getClass().getSimpleName());
                }
                try {
                    JSONObject andPot = postPlayer(videoId, clientAndroid(), UA_ANDROID, pot, visitorData);
                    ResolvedStream stream = andPot == null ? null : withPot(selectBestStream(andPot, maxHeight, UA_ANDROID), pot);
                    if (stream != null && headOk(stream.videoUrl, stream.userAgent)) {
                        return stream;
                    }
                } catch (Throwable t) {
                    Log.d(TAG, "ANDROID+PoT failed: " + t.getClass().getSimpleName());
                }
            }
        }

        // 3. Fallback clients (IOS, TV_EMBED)
        try {
            JSONObject iosResp = postPlayer(videoId, clientIos(), UA_IOS, null, visitorData);
            ResolvedStream stream = iosResp == null ? null : selectBestStream(iosResp, maxHeight, UA_IOS);
            if (stream != null && headOk(stream.videoUrl, stream.userAgent)) {
                return stream;
            }
        } catch (Throwable t) {
            Log.d(TAG, "IOS failed: " + t.getClass().getSimpleName());
        }

        try {
            JSONObject tvResp = postPlayer(videoId, clientTvEmbed(), UA_TV_EMBED, null, visitorData);
            ResolvedStream stream = tvResp == null ? null : selectBestStream(tvResp, maxHeight, UA_TV_EMBED);
            if (stream != null && headOk(stream.videoUrl, stream.userAgent)) {
                return stream;
            }
        } catch (Throwable t) {
            Log.d(TAG, "TV_EMBED failed: " + t.getClass().getSimpleName());
        }

        return null;
    }

    static ResolvedStream selectBestStream(JSONObject response, int maxHeight, String userAgent) {
        if (response == null) return null;
        JSONObject playability = response.optJSONObject("playabilityStatus");
        if (playability != null && !"OK".equals(playability.optString("status", ""))) {
            return null;
        }
        JSONObject streamingData = response.optJSONObject("streamingData");
        if (streamingData == null) return null;

        int capHeight = maxHeight > 0 ? maxHeight : 720;
        long expiresAt = System.currentTimeMillis() + STREAM_TTL_MS;

        // Try adaptive video + audio first for HD hardware-decoded MergingMediaSource playback.
        JSONArray adaptive = streamingData.optJSONArray("adaptiveFormats");
        if (adaptive != null) {
            JSONObject bestVideo = pickBestVideo(adaptive, capHeight);
            JSONObject bestAudio = pickBestAudio(adaptive);
            if (bestVideo != null && bestAudio != null) {
                return new ResolvedStream(
                        bestVideo.optString("url"),
                        bestAudio.optString("url"),
                        false,
                        bestVideo.optInt("height"),
                        userAgent,
                        expiresAt
                );
            }
        }

        // Next: HLS manifest (live streams or iOS responses)
        String hls = streamingData.optString("hlsManifestUrl", "");
        if (!hls.isEmpty()) {
            return new ResolvedStream(hls, null, true, capHeight, userAgent, expiresAt);
        }

        // Fallback: progressive muxed MP4
        JSONArray formats = streamingData.optJSONArray("formats");
        if (formats != null) {
            JSONObject bestMuxed = pickBestVideo(formats, capHeight);
            if (bestMuxed != null) {
                return new ResolvedStream(
                        bestMuxed.optString("url"),
                        null,
                        false,
                        bestMuxed.optInt("height"),
                        userAgent,
                        expiresAt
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

    private static ResolvedStream withPot(ResolvedStream stream, String pot) {
        if (stream == null || pot == null || pot.isEmpty()) return stream;
        String video = appendPot(stream.videoUrl, pot);
        String audio = stream.audioUrl == null ? null : appendPot(stream.audioUrl, pot);
        return new ResolvedStream(video, audio, stream.isHls, stream.height, stream.userAgent, stream.expiresAtMs);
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

    private static JSONObject postPlayer(
            String videoId,
            JSONObject client,
            String userAgent,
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
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code / 100 != 2) return null;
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

    private static boolean headOk(String url, String userAgent) {
        if (url == null || url.isEmpty()) return false;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("HEAD");
            conn.setConnectTimeout(3_000);
            conn.setReadTimeout(3_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", userAgent);
            int code = conn.getResponseCode();
            return code == 200 || code == 206;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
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
        try {
            if (context != null && url != null) {
                BYPASS_ONCE.put(url, System.currentTimeMillis() + BYPASS_TTL_MS);
                Class<?> router = Class.forName("fb.a");
                Method open = router.getMethod("F",
                        Context.class, String.class, String.class, String.class, boolean.class, Boolean.class);
                open.invoke(null, context, url, null, null, Boolean.TRUE, null);
            }
        } catch (Throwable t) {
            Log.w(TAG, "fallbackToJoey failed: " + t.getClass().getSimpleName());
        } finally {
            if (viewer != null && !viewer.isFinishing()) {
                viewer.finish();
            }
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

    // endregion
}
