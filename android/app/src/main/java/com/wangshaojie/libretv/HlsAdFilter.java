package com.wangshaojie.libretv;

import android.net.Uri;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.TransferListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/**
 * 精准 M3U8 插播广告实时净化引擎（零误删正片设计）：
 *   - 针对魔都 4K / 360 等资源站常见插播方式：在 #EXT-X-DISCONTINUITY 之间插入不同目录/域名的 10~45 秒广告切片；
 *   - 同时完美兼容最大 1080P 等使用「同目录伪 Discontinuity」防过滤的源：
 *     只有当切片的目录前缀与正片主目录不同、且满足广告时长/重复特征时才剔除，绝不误删正片！
 */
@androidx.media3.common.util.UnstableApi
public final class HlsAdFilter {
    private HlsAdFilter() {}

    public static final class CleanResult {
        public final String playlist;
        public final int strippedBlocks;
        public final int strippedSegments;
        public CleanResult(String playlist, int strippedBlocks, int strippedSegments) {
            this.playlist = playlist;
            this.strippedBlocks = strippedBlocks;
            this.strippedSegments = strippedSegments;
        }
    }

    private static final Pattern EXTINF_DUR = Pattern.compile("^#EXTINF:([0-9]+(?:\\.[0-9]+)?)");

    private static final class Block {
        final List<String> lines = new ArrayList<>();
        final Map<String, Integer> dirCounts = new HashMap<>();
        int segCount = 0;
        double durationSec = 0.0;
        String dominantDir = "";
        String firstSegUrl = "";
        String lastKeyTag = "";
    }

    /** 净化 HLS 媒体分片列表中的异源插播广告块；若为 Master Playlist 或无广告则原样返回。 */
    public static CleanResult clean(String rawText, String baseUrl) {
        if (rawText == null || rawText.isEmpty()
                || !rawText.contains("#EXTINF:")
                || !rawText.contains("#EXT-X-DISCONTINUITY")) {
            return new CleanResult(rawText == null ? "" : rawText, 0, 0);
        }

        String[] rawLines = rawText.split("\\r?\\n");
        List<String> headerLines = new ArrayList<>();
        List<String> footerLines = new ArrayList<>();
        List<Block> blocks = new ArrayList<>();
        Block cur = null;
        boolean inBody = false;

        for (String line : rawLines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("#EXT-X-ENDLIST")) {
                footerLines.add(trimmed);
                continue;
            }
            if (!inBody) {
                if (trimmed.startsWith("#EXTINF:") || trimmed.equals("#EXT-X-DISCONTINUITY") || trimmed.startsWith("#EXT-X-KEY:")) {
                    inBody = true;
                    cur = new Block();
                    blocks.add(cur);
                    if (trimmed.equals("#EXT-X-DISCONTINUITY")) continue;
                } else {
                    headerLines.add(trimmed);
                    continue;
                }
            }
            if (trimmed.equals("#EXT-X-DISCONTINUITY")) {
                if (cur != null && (!cur.lines.isEmpty() || cur.segCount > 0)) {
                    cur = new Block();
                    blocks.add(cur);
                }
                continue;
            }
            if (cur == null) {
                cur = new Block();
                blocks.add(cur);
            }
            if (trimmed.startsWith("#EXT-X-KEY:")) {
                cur.lastKeyTag = trimmed;
                cur.lines.add(trimmed);
            } else if (trimmed.startsWith("#EXTINF:")) {
                cur.segCount++;
                Matcher m = EXTINF_DUR.matcher(trimmed);
                if (m.find()) {
                    try { cur.durationSec += Double.parseDouble(m.group(1)); } catch (Exception ignored) {}
                }
                cur.lines.add(trimmed);
            } else if (!trimmed.startsWith("#")) {
                String resolved = resolveUrl(baseUrl, trimmed);
                String dir = dirPrefix(resolved);
                if (cur.firstSegUrl.isEmpty()) cur.firstSegUrl = resolved;
                cur.dirCounts.put(dir, (cur.dirCounts.containsKey(dir) ? cur.dirCounts.get(dir) : 0) + 1);
                cur.lines.add(resolved);
            } else {
                cur.lines.add(trimmed);
            }
        }

        // 统计整个播放列表中占主导地位的正片目录前缀
        Map<String, Double> globalDirDur = new HashMap<>();
        Map<String, Integer> globalDirSegs = new HashMap<>();
        Map<String, Integer> foreignFirstSegRepeats = new HashMap<>();
        int totalSegs = 0;
        for (Block b : blocks) {
            if (b.segCount == 0) continue;
            totalSegs += b.segCount;
            String bestDir = "";
            int bestCnt = -1;
            for (Map.Entry<String, Integer> e : b.dirCounts.entrySet()) {
                if (e.getValue() > bestCnt) { bestCnt = e.getValue(); bestDir = e.getKey(); }
                globalDirSegs.put(e.getKey(), (globalDirSegs.containsKey(e.getKey()) ? globalDirSegs.get(e.getKey()) : 0) + e.getValue());
            }
            b.dominantDir = bestDir;
            globalDirDur.put(bestDir, (globalDirDur.containsKey(bestDir) ? globalDirDur.get(bestDir) : 0.0) + b.durationSec);
            if (!b.firstSegUrl.isEmpty()) {
                foreignFirstSegRepeats.put(b.firstSegUrl,
                        (foreignFirstSegRepeats.containsKey(b.firstSegUrl) ? foreignFirstSegRepeats.get(b.firstSegUrl) : 0) + 1);
            }
        }

        if (totalSegs < 10 || globalDirSegs.size() <= 1) {
            // 全部切片属于同一目录前缀（如最大 1080P 的伪 Discontinuity），绝不误删！
            return new CleanResult(rawText, 0, 0);
        }

        String mainDir = "";
        double maxDur = -1;
        for (Map.Entry<String, Double> e : globalDirDur.entrySet()) {
            if (e.getValue() > maxDur) { maxDur = e.getValue(); mainDir = e.getKey(); }
        }
        int mainSegs = globalDirSegs.containsKey(mainDir) ? globalDirSegs.get(mainDir) : 0;
        if (mainSegs * 2 < totalSegs) {
            // 没有明确占比超过 50% 的单一主目录（可能是多 CDN 切片混合），保守放行防误伤
            return new CleanResult(rawText, 0, 0);
        }

        // 重建纯净播放列表
        StringBuilder sb = new StringBuilder(rawText.length());
        for (String h : headerLines) sb.append(h).append('\n');

        int strippedBlocks = 0;
        int strippedSegs = 0;
        String activeMovieKey = "";
        boolean needKeyRestore = false;
        boolean emittedAnyBlock = false;

        for (Block b : blocks) {
            if (b.segCount == 0) continue;
            boolean foreignDir = !b.dominantDir.equals(mainDir);
            boolean repeatedAd = foreignDir && foreignFirstSegRepeats.containsKey(b.firstSegUrl) && foreignFirstSegRepeats.get(b.firstSegUrl) >= 2;
            boolean shortForeign = foreignDir && b.durationSec <= 95.0 && b.segCount <= 45;
            boolean keywordAd = foreignDir && isLikelyAdUrl(b.firstSegUrl);

            if (foreignDir && (shortForeign || repeatedAd || keywordAd)) {
                strippedBlocks++;
                strippedSegs += b.segCount;
                if (!b.lastKeyTag.isEmpty() && !activeMovieKey.isEmpty()) {
                    needKeyRestore = true;
                }
                continue;
            }

            if (emittedAnyBlock) {
                sb.append("#EXT-X-DISCONTINUITY\n");
            }
            if (needKeyRestore && !activeMovieKey.isEmpty() && !blockStartsWithKey(b)) {
                sb.append(activeMovieKey).append('\n');
            }
            needKeyRestore = false;
            for (String l : b.lines) {
                sb.append(l).append('\n');
                if (l.startsWith("#EXT-X-KEY:")) activeMovieKey = l;
            }
            emittedAnyBlock = true;
        }
        for (String f : footerLines) sb.append(f).append('\n');

        if (strippedBlocks == 0) return new CleanResult(rawText, 0, 0);
        return new CleanResult(sb.toString(), strippedBlocks, strippedSegs);
    }

    private static boolean blockStartsWithKey(Block b) {
        for (String l : b.lines) {
            if (l.startsWith("#EXT-X-KEY:")) return true;
            if (l.startsWith("#EXTINF:")) return false;
        }
        return false;
    }

    private static boolean isLikelyAdUrl(String u) {
        if (u == null) return false;
        String low = u.toLowerCase(Locale.ROOT);
        return low.contains("/ad/") || low.contains("/ads/") || low.contains("guanggao") || low.contains("advert");
    }

    static String dirPrefix(String url) {
        if (url == null) return "";
        String clean = url;
        int q = clean.indexOf('?');
        if (q >= 0) clean = clean.substring(0, q);
        int slash = clean.lastIndexOf('/');
        return slash > 0 ? clean.substring(0, slash + 1) : clean;
    }

    private static String resolveUrl(String baseUrl, String ref) {
        if (ref == null || ref.isEmpty()) return "";
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref;
        if (baseUrl == null || baseUrl.isEmpty()) return ref;
        try {
            return new URI(baseUrl).resolve(ref).toASCIIString();
        } catch (Exception e) {
            return ref;
        }
    }

    /** 透明拦截点播 .m3u8 播放列表并实时剔除插播广告的 ExoPlayer DataSource。 */
    public static final class AdFreeDataSource implements DataSource {
        public interface Listener {
            void onAdsStripped(int blocks, int segments);
        }

        public static final class Factory implements DataSource.Factory {
            private final DataSource.Factory upstreamFactory;
            private final Listener listener;
            public Factory(DataSource.Factory upstreamFactory, Listener listener) {
                this.upstreamFactory = upstreamFactory;
                this.listener = listener;
            }
            @Override public DataSource createDataSource() {
                return new AdFreeDataSource(upstreamFactory.createDataSource(), listener);
            }
        }

        private final DataSource upstream;
        private final Listener listener;
        private DataSource active;
        private Uri lastUri;

        AdFreeDataSource(DataSource upstream, Listener listener) {
            this.upstream = upstream;
            this.listener = listener;
        }

        @Override public void addTransferListener(TransferListener transferListener) {
            upstream.addTransferListener(transferListener);
        }

        @Override public long open(DataSpec dataSpec) throws IOException {
            lastUri = dataSpec.uri;
            String urlStr = dataSpec.uri != null ? dataSpec.uri.toString() : "";
            String pathOnly = urlStr.toLowerCase(Locale.ROOT).split("\\?")[0];
            if (!pathOnly.endsWith(".m3u8")) {
                active = upstream;
                return upstream.open(dataSpec);
            }
            // 读取完整 m3u8 文本（通常 < 300KB）并在线净化异源插播广告
            long len = upstream.open(dataSpec);
            Uri finalUri = upstream.getUri() != null ? upstream.getUri() : dataSpec.uri;
            lastUri = finalUri;
            ByteArrayOutputStream out = new ByteArrayOutputStream(len > 0 && len < 2_000_000 ? (int) len : 32768);
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = upstream.read(buf, 0, buf.length)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > 4 * 1024 * 1024) break;
                }
            } finally {
                upstream.close();
            }
            String raw = new String(out.toByteArray(), StandardCharsets.UTF_8);
            CleanResult cleaned = clean(raw, finalUri != null ? finalUri.toString() : urlStr);
            if (cleaned.strippedBlocks > 0 && listener != null) {
                listener.onAdsStripped(cleaned.strippedBlocks, cleaned.strippedSegments);
            }
            byte[] data = cleaned.playlist.getBytes(StandardCharsets.UTF_8);
            ByteArrayDataSource mem = new ByteArrayDataSource(data);
            active = mem;
            return mem.open(new DataSpec(finalUri));
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            return active == null ? -1 : active.read(buffer, offset, length);
        }

        @Override public Uri getUri() {
            return lastUri != null ? lastUri : (active != null ? active.getUri() : null);
        }

        @Override public Map<String, List<String>> getResponseHeaders() {
            return active == upstream ? upstream.getResponseHeaders() : Collections.emptyMap();
        }

        @Override public void close() throws IOException {
            if (active != null) {
                try { active.close(); } finally { active = null; }
            }
        }
    }
}
