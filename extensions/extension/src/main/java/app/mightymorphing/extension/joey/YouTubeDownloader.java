package app.mightymorphing.extension.joey;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads YouTube videos (with audio) using bounded HTTP range chunks, muxes adaptive
 * tracks locally with zero re-encoding via MediaExtractor/MediaMuxer, and saves the result
 * to Joey's configured SAF folder (falling back to MediaStore / Movies/Joey).
 */
final class YouTubeDownloader {
    private static final String TAG = "MightyYT";
    private static final String CHANNEL_ID = "morphe_yt_downloads";
    private static final String CHANNEL_NAME = "Downloads";
    private static final String TEMP_DIR_NAME = "morphe_yt_dl";
    private static final long STALE_TEMP_MS = 60L * 60_000L;
    private static final int VIDEO_CHUNK_BYTES = 2 * 1024 * 1024;
    private static final int AUDIO_CHUNK_BYTES = 1 * 1024 * 1024;
    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final int MAX_RETRIES = 2;
    private static final long RETRY_BACKOFF_MS = 400L;
    private static final long PROGRESS_THROTTLE_MS = 500L;
    private static final int INITIAL_MUX_BUF_BYTES = 1024 * 1024;
    private static final int MAX_MUX_BUF_BYTES = 8 * 1024 * 1024;
    private static final Pattern CONTENT_RANGE_TOTAL = Pattern.compile("bytes\\s+\\d+-\\d+/(\\d+)", Pattern.CASE_INSENSITIVE);

    private static final ExecutorService WORKER = CommentMedia.idlePool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger NOTIF_SEQ = new AtomicInteger(48200);
    private static volatile boolean sChannelCreated;

    static final class ContainerPlan {
        final boolean needsMux;
        final int muxerFormat;
        final String ext;
        final String mime;

        ContainerPlan(boolean needsMux, int muxerFormat, String ext, String mime) {
            this.needsMux = needsMux;
            this.muxerFormat = muxerFormat;
            this.ext = ext;
            this.mime = mime;
        }
    }

    private static final class StreamExpiredException extends IOException {
        StreamExpiredException(String msg) {
            super(msg);
        }
    }

    private static final class DownloadAbortException extends IOException {
        final String userMessage;

        DownloadAbortException(String userMessage) {
            super(userMessage);
            this.userMessage = userMessage;
        }
    }

    private YouTubeDownloader() {
    }

    static void start(Activity activity, String videoId, String originalUrl) {
        if (activity == null || videoId == null || videoId.isEmpty()) return;
        Context appCtx = activity.getApplicationContext();
        if (!IN_FLIGHT.add(videoId)) {
            toast(appCtx, "Already downloading");
            return;
        }
        toast(appCtx, "Downloading video\u2026");
        final int notifId = NOTIF_SEQ.incrementAndGet();
        final String safeUrl = originalUrl != null ? originalUrl : "https://www.youtube.com/watch?v=" + videoId;
        showProgressNotification(appCtx, notifId, "Downloading YouTube video\u2026", 0, true);
        WORKER.execute(() -> {
            try {
                runDownload(appCtx, videoId, safeUrl, notifId);
            } catch (DownloadAbortException e) {
                cancelNotification(appCtx, notifId);
                toast(appCtx, e.userMessage);
                Log.i(TAG, "download aborted id=" + videoId + ": " + e.userMessage);
            } catch (Throwable t) {
                cancelNotification(appCtx, notifId);
                toast(appCtx, "Download failed");
                Log.w(TAG, "download failed id=" + videoId, t);
            } finally {
                IN_FLIGHT.remove(videoId);
            }
        });
    }

    private static void runDownload(Context appCtx, String videoId, String originalUrl, int notifId) throws Exception {
        File tempDir = new File(appCtx.getCacheDir(), TEMP_DIR_NAME);
        if (!tempDir.exists()) tempDir.mkdirs();
        sweepStaleTemps(tempDir);

        int maxHeight = MorpheSettings.youtubeMaxHeight(appCtx);
        YouTubePlayer.ResolvedStream stream = YouTubePlayer.getOrExtract(appCtx, videoId, maxHeight);
        if (stream == null) {
            throw new DownloadAbortException("Could not resolve YouTube video");
        }
        if (stream.isHls) {
            YouTubePlayer.ResolvedStream nonHls = YouTubePlayer.extractNonHlsFallback(appCtx, videoId, maxHeight);
            if (nonHls == null || nonHls.isHls) {
                throw new DownloadAbortException("Live / HLS videos cannot be downloaded");
            }
            stream = nonHls;
        }

        boolean retriedExpiry = false;
        while (true) {
            long stamp = System.currentTimeMillis();
            File videoTmp = new File(tempDir, videoId + "_" + stamp + "_v.tmp");
            File audioTmp = new File(tempDir, videoId + "_" + stamp + "_a.tmp");
            File muxTmp = new File(tempDir, videoId + "_" + stamp + "_out.tmp");
            try {
                ContainerPlan plan = planContainer(stream);
                long[] lastUpdateMs = new long[1];

                if (!plan.needsMux) {
                    downloadChunked(stream.videoUrl, stream.userAgent, stream.videoContentLength,
                            VIDEO_CHUNK_BYTES, videoTmp,
                            (done, total) -> updatePercent(appCtx, notifId, done, total, 0, 95, lastUpdateMs));
                    File outputFile = videoTmp;
                    saveAndNotify(appCtx, notifId, stream, videoId, originalUrl, plan, outputFile);
                    return;
                }

                long estVideo = Math.max(0L, stream.videoContentLength);
                long estAudio = Math.max(0L, stream.audioContentLength);
                final long finalEstVideo = estVideo;
                final long finalEstAudio = estAudio;
                downloadChunked(stream.videoUrl, stream.userAgent, estVideo, VIDEO_CHUNK_BYTES, videoTmp,
                        (done, total) -> updatePercent(appCtx, notifId, done, total, 0, 75, lastUpdateMs));
                downloadChunked(stream.audioUrl, stream.userAgent, estAudio, AUDIO_CHUNK_BYTES, audioTmp,
                        (done, total) -> updatePercent(appCtx, notifId, done,
                                total > 0L ? total : finalEstAudio, 75, 90, lastUpdateMs));
                if (finalEstVideo == 0L && videoTmp.length() == 0L) {
                    throw new IOException("Empty video download");
                }

                showProgressNotification(appCtx, notifId, "Merging audio & video\u2026", 0, true);
                try {
                    muxTracks(videoTmp, audioTmp, muxTmp, plan.muxerFormat);
                } catch (IllegalArgumentException e) {
                    // Mixed codec fallback: try alternate container once if applicable.
                    int altFormat = plan.muxerFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                            ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                            : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
                    String altExt = altFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 ? ".mp4" : ".webm";
                    String altMime = altFormat == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 ? "video/mp4" : "video/webm";
                    Log.w(TAG, "mux failed with fmt=" + plan.muxerFormat + ", trying alt=" + altFormat, e);
                    deleteQuietly(muxTmp);
                    muxTracks(videoTmp, audioTmp, muxTmp, altFormat);
                    plan = new ContainerPlan(true, altFormat, altExt, altMime);
                }

                saveAndNotify(appCtx, notifId, stream, videoId, originalUrl, plan, muxTmp);
                return;
            } catch (StreamExpiredException e) {
                if (retriedExpiry) throw e;
                retriedExpiry = true;
                Log.i(TAG, "stream expired during download id=" + videoId + ", re-extracting once");
                YouTubePlayer.evictCachedStream(videoId, maxHeight);
                stream = YouTubePlayer.getOrExtract(appCtx, videoId, maxHeight);
                if (stream == null) {
                    throw new DownloadAbortException("Could not resolve YouTube video");
                }
                if (stream.isHls) {
                    YouTubePlayer.ResolvedStream nonHls = YouTubePlayer.extractNonHlsFallback(appCtx, videoId, maxHeight);
                    if (nonHls == null || nonHls.isHls) {
                        throw new DownloadAbortException("Live / HLS videos cannot be downloaded");
                    }
                    stream = nonHls;
                }
            } finally {
                deleteQuietly(videoTmp);
                deleteQuietly(audioTmp);
                deleteQuietly(muxTmp);
            }
        }
    }

    private static void saveAndNotify(
            Context appCtx,
            int notifId,
            YouTubePlayer.ResolvedStream stream,
            String videoId,
            String originalUrl,
            ContainerPlan plan,
            File outFile
    ) throws IOException {
        showProgressNotification(appCtx, notifId, "Saving\u2026", 0, true);
        String defaultName = buildDefaultFileName(stream.videoTitle, videoId, plan.ext);
        String customName = MediaDownload.consumeCustomVideoName(originalUrl, defaultName);
        String finalName = ensureExtension(customName, plan.ext);

        Uri savedUri = saveOutput(appCtx, outFile, finalName, plan.mime);
        if (savedUri == null) {
            throw new IOException("Failed to save output file");
        }
        Log.i(TAG, "saved video id=" + videoId + " name=" + finalName + " bytes=" + outFile.length());
        showCompleteNotification(appCtx, notifId, finalName, savedUri, plan.mime);
        toast(appCtx, "Saved " + finalName);
    }

    private interface ProgressCallback {
        void onProgress(long downloaded, long total);
    }

    private static void downloadChunked(
            String initialUrl,
            String userAgent,
            long knownTotal,
            int chunkSize,
            File dest,
            ProgressCallback progress
    ) throws IOException {
        if (initialUrl == null || initialUrl.isEmpty()) {
            throw new IOException("Empty stream URL");
        }
        long total = knownTotal > 0L ? knownTotal : -1L;
        long offset = 0L;
        String activeUrl = initialUrl;

        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), IO_BUFFER_BYTES)) {
            byte[] buf = new byte[IO_BUFFER_BYTES];
            while (total < 0L || offset < total) {
                long end = total > 0L ? Math.min(offset + chunkSize - 1L, total - 1L) : offset + chunkSize - 1L;
                IOException lastError = null;
                boolean chunkOk = false;

                for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
                    String currentUrl = activeUrl;
                    HttpURLConnection conn = null;
                    InputStream in = null;
                    long chunkWritten = 0L;
                    try {
                        for (int hops = 0; hops < 4; hops++) {
                            conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                            conn.setRequestMethod("GET");
                            conn.setConnectTimeout(15_000);
                            conn.setReadTimeout(25_000);
                            conn.setInstanceFollowRedirects(false);
                            conn.setRequestProperty("User-Agent", userAgent);
                            conn.setRequestProperty("Accept-Encoding", "identity");
                            conn.setRequestProperty("Range", "bytes=" + offset + "-" + end);
                            int code = conn.getResponseCode();
                            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                                String location = conn.getHeaderField("Location");
                                conn.disconnect();
                                conn = null;
                                if (location == null || location.isEmpty()) {
                                    throw new IOException("Redirect without Location HTTP " + code);
                                }
                                currentUrl = new URL(new URL(currentUrl), location).toString();
                                activeUrl = currentUrl;
                                continue;
                            }
                            if (code == 403 || code == 410) {
                                activeUrl = initialUrl;
                                if (offset == 0L) {
                                    throw new StreamExpiredException("HTTP " + code);
                                }
                                throw new IOException("HTTP " + code + " at offset " + offset);
                            }
                            if (code == 416) {
                                // Requested range is past EOF; done if we already wrote data.
                                if (offset > 0L) {
                                    total = offset;
                                    chunkOk = true;
                                    break;
                                }
                                throw new IOException("HTTP 416 at offset 0");
                            }
                            if (code == 200) {
                                if (offset > 0L) {
                                    throw new IOException("Unexpected HTTP 200 at offset " + offset);
                                }
                                long cl = conn.getContentLengthLong();
                                if (cl > 0L) total = cl;
                                in = new BufferedInputStream(conn.getInputStream(), IO_BUFFER_BYTES);
                                int n;
                                while ((n = in.read(buf)) >= 0) {
                                    out.write(buf, 0, n);
                                    chunkWritten += n;
                                    if (progress != null) progress.onProgress(offset + chunkWritten, total);
                                }
                                offset += chunkWritten;
                                total = offset;
                                chunkOk = true;
                                break;
                            }
                            if (code == 206) {
                                long parsedTotal = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                                if (parsedTotal > 0L) total = parsedTotal;
                                in = new BufferedInputStream(conn.getInputStream(), IO_BUFFER_BYTES);
                                int n;
                                while ((n = in.read(buf)) >= 0) {
                                    out.write(buf, 0, n);
                                    chunkWritten += n;
                                    if (progress != null) progress.onProgress(offset + chunkWritten, total);
                                }
                                if (chunkWritten == 0L) {
                                    throw new IOException("Empty 206 chunk at offset " + offset);
                                }
                                offset += chunkWritten;
                                if (total < 0L && chunkWritten < (end - (offset - chunkWritten) + 1L)) {
                                    total = offset;
                                }
                                chunkOk = true;
                                break;
                            }
                            if (code >= 500) {
                                activeUrl = initialUrl;
                            }
                            throw new IOException("Unexpected HTTP " + code);
                        }
                        if (chunkOk) break;
                        throw new IOException("Too many redirects");
                    } catch (StreamExpiredException e) {
                        throw e;
                    } catch (IOException e) {
                        lastError = e;
                        if (chunkWritten > 0L) {
                            // Partial bytes already written to FileOutputStream; abort cleanly instead of duplicating.
                            throw e;
                        }
                        activeUrl = initialUrl;
                        if (attempt < MAX_RETRIES) {
                            try {
                                Thread.sleep(RETRY_BACKOFF_MS * (attempt + 1));
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new IOException("Download interrupted", ie);
                            }
                        }
                    } finally {
                        closeQuietly(in);
                        if (conn != null) conn.disconnect();
                    }
                }
                if (!chunkOk) {
                    throw lastError != null ? lastError : new IOException("Chunk download failed");
                }
            }
            out.flush();
        }
    }

    static ContainerPlan planContainer(YouTubePlayer.ResolvedStream stream) {
        if (stream == null || stream.audioUrl == null || stream.audioUrl.isEmpty()) {
            return new ContainerPlan(false, -1, ".mp4", "video/mp4");
        }
        String vMime = stream.videoMime == null ? "" : stream.videoMime.toLowerCase(Locale.US);
        String vCodec = stream.videoCodecs == null ? "" : stream.videoCodecs.toLowerCase(Locale.US);
        String aMime = stream.audioMime == null ? "" : stream.audioMime.toLowerCase(Locale.US);
        String aCodec = stream.audioCodecs == null ? "" : stream.audioCodecs.toLowerCase(Locale.US);

        boolean vMp4 = vMime.contains("mp4") || vCodec.contains("avc1") || vCodec.contains("av01");
        boolean aMp4 = aMime.contains("mp4") || aCodec.contains("mp4a");
        boolean vWebm = vMime.contains("webm") || vCodec.contains("vp9") || vCodec.contains("vp09");
        boolean aWebm = aMime.contains("webm") || aCodec.contains("opus");

        if (vWebm && aWebm) {
            return new ContainerPlan(true, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, ".webm", "video/webm");
        }
        if (vMp4 && aMp4) {
            return new ContainerPlan(true, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, ".mp4", "video/mp4");
        }
        if (vWebm) {
            return new ContainerPlan(true, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, ".webm", "video/webm");
        }
        return new ContainerPlan(true, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, ".mp4", "video/mp4");
    }

    static long parseContentRangeTotal(String header) {
        if (header == null || header.isEmpty()) return -1L;
        Matcher m = CONTENT_RANGE_TOTAL.matcher(header.trim());
        if (!m.find()) return -1L;
        try {
            long total = Long.parseLong(m.group(1));
            return total > 0L ? total : -1L;
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    static int mapSampleFlags(int extractorFlags) {
        int out = 0;
        if ((extractorFlags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            out |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
        }
        if ((extractorFlags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            out |= MediaCodec.BUFFER_FLAG_PARTIAL_FRAME;
        }
        return out;
    }

    static String buildDefaultFileName(String title, String videoId, String ext) {
        String safeExt = (ext == null || ext.isEmpty()) ? ".mp4" : (ext.startsWith(".") ? ext : "." + ext);
        String cleanTitle = sanitizeTitle(title, 60);
        String safeId = sanitizeTitle(videoId, 20);
        if (safeId.isEmpty()) safeId = "video";
        if (cleanTitle.isEmpty()) {
            return "yt_" + safeId + safeExt;
        }
        return cleanTitle + "_" + safeId + safeExt;
    }

    static String ensureExtension(String fileName, String ext) {
        String safeExt = (ext == null || ext.isEmpty()) ? ".mp4" : (ext.startsWith(".") ? ext : "." + ext);
        if (fileName == null || fileName.trim().isEmpty()) {
            return "video" + safeExt;
        }
        String trimmed = fileName.trim();
        if (trimmed.toLowerCase(Locale.US).endsWith(safeExt.toLowerCase(Locale.US))) {
            return trimmed;
        }
        int dot = trimmed.lastIndexOf('.');
        if (dot > 0) {
            String currentExt = trimmed.substring(dot).toLowerCase(Locale.US);
            if (currentExt.equals(".mp4") || currentExt.equals(".webm") || currentExt.equals(".mkv")) {
                return trimmed.substring(0, dot) + safeExt;
            }
        }
        return trimmed + safeExt;
    }

    private static String sanitizeTitle(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.replaceAll("[^A-Za-z0-9._-]+", "_").replaceAll("_+", "_");
        cleaned = cleaned.replaceAll("^[_.-]+|[_.-]+$", "");
        if (cleaned.length() > maxLen) {
            cleaned = cleaned.substring(0, maxLen).replaceAll("[_.-]+$", "");
        }
        return cleaned;
    }

    private static void muxTracks(File videoFile, File audioFile, File outFile, int muxerFormat) throws IOException {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            videoExtractor.setDataSource(videoFile.getAbsolutePath());
            audioExtractor.setDataSource(audioFile.getAbsolutePath());

            int vTrack = findTrack(videoExtractor, "video/");
            int aTrack = findTrack(audioExtractor, "audio/");
            if (vTrack < 0) throw new IOException("No video track found");
            if (aTrack < 0) throw new IOException("No audio track found");

            videoExtractor.selectTrack(vTrack);
            audioExtractor.selectTrack(aTrack);
            MediaFormat vFormat = videoExtractor.getTrackFormat(vTrack);
            MediaFormat aFormat = audioExtractor.getTrackFormat(aTrack);

            muxer = new MediaMuxer(outFile.getAbsolutePath(), muxerFormat);
            if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                try {
                    muxer.setOrientationHint(vFormat.getInteger(MediaFormat.KEY_ROTATION));
                } catch (Throwable ignored) {
                }
            }
            int outVideoTrack = muxer.addTrack(vFormat);
            int outAudioTrack = muxer.addTrack(aFormat);
            muxer.start();
            muxerStarted = true;

            int initSize = INITIAL_MUX_BUF_BYTES;
            if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                try {
                    initSize = Math.max(initSize, vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                } catch (Throwable ignored) {
                }
            }
            if (aFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                try {
                    initSize = Math.max(initSize, aFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                } catch (Throwable ignored) {
                }
            }
            initSize = Math.min(initSize, MAX_MUX_BUF_BYTES);
            ByteBuffer[] bufHolder = new ByteBuffer[]{ByteBuffer.allocate(initSize)};
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            copyTrack(videoExtractor, muxer, outVideoTrack, bufHolder, info);
            copyTrack(audioExtractor, muxer, outAudioTrack, bufHolder, info);
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    try {
                        muxer.stop();
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    muxer.release();
                } catch (Throwable ignored) {
                }
            }
            try {
                videoExtractor.release();
            } catch (Throwable ignored) {
            }
            try {
                audioExtractor.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static int findTrack(MediaExtractor extractor, String mimePrefix) {
        int count = extractor.getTrackCount();
        for (int i = 0; i < count; i++) {
            MediaFormat fmt = extractor.getTrackFormat(i);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.toLowerCase(Locale.US).startsWith(mimePrefix)) {
                return i;
            }
        }
        return -1;
    }

    private static void copyTrack(
            MediaExtractor extractor,
            MediaMuxer muxer,
            int outTrack,
            ByteBuffer[] bufHolder,
            MediaCodec.BufferInfo info
    ) throws IOException {
        while (true) {
            int size;
            try {
                bufHolder[0].clear();
                size = extractor.readSampleData(bufHolder[0], 0);
            } catch (IllegalArgumentException e) {
                int currentCap = bufHolder[0].capacity();
                if (currentCap >= MAX_MUX_BUF_BYTES) {
                    throw new IOException("Sample exceeds max mux buffer size", e);
                }
                int nextCap = Math.min(currentCap * 2, MAX_MUX_BUF_BYTES);
                bufHolder[0] = ByteBuffer.allocate(nextCap);
                continue;
            }
            if (size < 0) break;
            long pts = extractor.getSampleTime();
            info.offset = 0;
            info.size = size;
            info.presentationTimeUs = pts < 0L ? 0L : pts;
            info.flags = mapSampleFlags(extractor.getSampleFlags());
            muxer.writeSampleData(outTrack, bufHolder[0], info);
            extractor.advance();
        }
    }

    private static Uri saveOutput(Context appCtx, File src, String fileName, String mime) {
        Uri treeUri = getJoeyTreeUri();
        if (treeUri != null) {
            Uri saved = saveToSaf(appCtx, treeUri, src, fileName, mime);
            if (saved != null) return saved;
            Log.w(TAG, "SAF save failed, falling back to MediaStore");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveToMediaStore(appCtx, src, fileName, mime);
        }
        return saveToLegacyMovies(appCtx, src, fileName, mime);
    }

    private static Uri getJoeyTreeUri() {
        try {
            Object manager = Class.forName("mb.k").getMethod("e").invoke(null);
            if (manager == null) return null;
            Method getUri = manager.getClass().getMethod("d");
            Object uri = getUri.invoke(manager);
            return uri instanceof Uri ? (Uri) uri : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Uri saveToSaf(Context appCtx, Uri treeUri, File src, String fileName, String mime) {
        ContentResolver resolver = appCtx.getContentResolver();
        Uri created = null;
        try {
            String docId = DocumentsContract.isDocumentUri(appCtx, treeUri)
                    ? DocumentsContract.getDocumentId(treeUri)
                    : DocumentsContract.getTreeDocumentId(treeUri);
            Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            created = DocumentsContract.createDocument(resolver, parentUri, mime, fileName);
            if (created == null) return null;
            try (InputStream in = new BufferedInputStream(new FileInputStream(src), IO_BUFFER_BYTES);
                 OutputStream out = resolver.openOutputStream(created)) {
                if (out == null) throw new IOException("openOutputStream returned null");
                copyStream(in, out);
            }
            return created;
        } catch (Throwable t) {
            Log.w(TAG, "saveToSaf error: " + t.getClass().getSimpleName());
            if (created != null) {
                try {
                    DocumentsContract.deleteDocument(resolver, created);
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    private static Uri saveToMediaStore(Context appCtx, File src, String fileName, String mime) {
        ContentResolver resolver = appCtx.getContentResolver();
        Uri item = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Video.Media.MIME_TYPE, mime);
            values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Joey");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            item = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (item == null) return null;
            try (InputStream in = new BufferedInputStream(new FileInputStream(src), IO_BUFFER_BYTES);
                 OutputStream out = resolver.openOutputStream(item)) {
                if (out == null) throw new IOException("openOutputStream returned null");
                copyStream(in, out);
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            resolver.update(item, values, null, null);
            return item;
        } catch (Throwable t) {
            Log.w(TAG, "saveToMediaStore error: " + t.getClass().getSimpleName());
            if (item != null) {
                try {
                    resolver.delete(item, null, null);
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Uri saveToLegacyMovies(Context appCtx, File src, String fileName, String mime) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Joey");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File dst = new File(dir, fileName);
            try (InputStream in = new BufferedInputStream(new FileInputStream(src), IO_BUFFER_BYTES);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(dst), IO_BUFFER_BYTES)) {
                copyStream(in, out);
            }
            MediaScannerConnection.scanFile(appCtx, new String[]{dst.getAbsolutePath()}, new String[]{mime}, null);
            return Uri.fromFile(dst);
        } catch (Throwable t) {
            Log.w(TAG, "saveToLegacyMovies error: " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[IO_BUFFER_BYTES];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    private static void sweepStaleTemps(File tempDir) {
        try {
            File[] files = tempDir.listFiles();
            if (files == null) return;
            long cutoff = System.currentTimeMillis() - STALE_TEMP_MS;
            for (File f : files) {
                if (f.isFile() && f.lastModified() < cutoff) {
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void updatePercent(
            Context appCtx,
            int notifId,
            long done,
            long total,
            int rangeStart,
            int rangeEnd,
            long[] lastUpdateMs
    ) {
        long now = System.currentTimeMillis();
        if (now - lastUpdateMs[0] < PROGRESS_THROTTLE_MS) return;
        lastUpdateMs[0] = now;
        if (total <= 0L) {
            showProgressNotification(appCtx, notifId, "Downloading\u2026", 0, true);
            return;
        }
        int span = Math.max(1, rangeEnd - rangeStart);
        int pct = rangeStart + (int) Math.min(span, (done * span) / total);
        showProgressNotification(appCtx, notifId, "Downloading\u2026 " + pct + "%", pct, false);
    }

    private static void ensureChannel(NotificationManager nm) {
        if (sChannelCreated || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
            sChannelCreated = true;
        } catch (Throwable ignored) {
        }
    }

    private static int smallIcon(Context appCtx) {
        int appIcon = appCtx.getApplicationInfo().icon;
        return appIcon != 0 ? appIcon : android.R.drawable.stat_sys_download;
    }

    @SuppressWarnings("deprecation")
    private static void showProgressNotification(Context appCtx, int notifId, String text, int pct, boolean indeterminate) {
        try {
            NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            ensureChannel(nm);
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(appCtx, CHANNEL_ID)
                    : new Notification.Builder(appCtx);
            b.setSmallIcon(smallIcon(appCtx))
                    .setContentTitle("Joey")
                    .setContentText(text)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setProgress(100, pct, indeterminate);
            nm.notify(notifId, b.build());
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static void showCompleteNotification(Context appCtx, int notifId, String fileName, Uri savedUri, String mime) {
        try {
            NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            ensureChannel(nm);
            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
            viewIntent.setDataAndType(savedUri, mime);
            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(appCtx, notifId, viewIntent, flags);
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(appCtx, CHANNEL_ID)
                    : new Notification.Builder(appCtx);
            b.setSmallIcon(smallIcon(appCtx))
                    .setContentTitle("Download complete")
                    .setContentText(fileName)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(notifId, b.build());
        } catch (Throwable ignored) {
        }
    }

    private static void cancelNotification(Context appCtx, int notifId) {
        try {
            NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(notifId);
        } catch (Throwable ignored) {
        }
    }

    private static void toast(Context appCtx, String msg) {
        MAIN.post(() -> {
            try {
                Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
            }
        });
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void deleteQuietly(File f) {
        if (f != null && f.exists()) {
            try {
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }
}
