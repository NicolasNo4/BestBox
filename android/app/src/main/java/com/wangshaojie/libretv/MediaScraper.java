package com.wangshaojie.libretv;

import org.json.*;
import java.net.URLEncoder;
import java.util.*;
import java.util.regex.*;

/**
 * Infuse 风格智能文件名解析与影视元数据刮削器：
 *   1. 从网盘/WebDAV 文件名精准提取片名、年份、季/集（S01E02 / EP03 / 第05集）、
 *      画质与 HDR/杜比标签（4K / 8K / Dolby Vision / HDR10+ / HDR10 / HEVC / Atmos）。
 *   2. 自动刮削海报、评分、简介与分类：
 *      - 若配置了 TMDB API Key，优先调用 TMDB API (zh-CN) 获取高清海报与完整资料；
 *      - 否则零配置自动走豆瓣影视联想接口，开箱即用。
 */
public final class MediaScraper {
    private MediaScraper() {}

    public static final String PREF_TMDB_KEY = "tmdb_api_key";

    private static final Set<String> VIDEO_EXTS = new HashSet<>(Arrays.asList(
            "mkv", "mp4", "m4v", "ts", "m2ts", "mov", "avi", "webm", "flv", "wmv", "strm", "iso"
    ));

    private static final Pattern SEASON_EP = Pattern.compile(
            "(?i)(?:\\bS(\\d{1,2})[\\s._-]*E(\\d{1,3})\\b|\\bEP?(\\d{1,3})\\b|第\\s*(\\d{1,3})\\s*[集话話])");
    private static final Pattern YEAR_PAT = Pattern.compile("(?:^|[\\s.\\-_(\\[【])((19|20)\\d{2})(?:$|[\\s.\\-_)\\]】])");
    private static final Pattern NOISE_CUT = Pattern.compile(
            "(?i)(?:\\b(?:2160p|1080p|720p|4k|8k|uhd|remux|bluray|blu-ray|bdrip|web-dl|webdl|webrip|hdtv|"
                    + "x265|x264|h\\.?265|h\\.?264|hevc|avc|av1|10bit|hdr10\\+?|hdr|dovi|dolby[.\\s_-]*vision|dv|"
                    + "atmos|truehd|dts-hd|dts|ddp5\\.1|ddp|ac3|aac|flac|60fps|hq|sdr|proper|repack)\\b"
                    + "|[\\[(【（](?:4k|uhd|hdr|dv|杜比|高码|国语|中字|双语|简繁|内封|特效|无删减)[^\\])】）]*[\\])】）]).*$");

    public static final class ParsedMedia {
        public String cleanTitle = "";
        public String year = "";
        public int season = 0;
        public int episode = 0;
        public boolean isSeries = false;
        public String resolution = ""; // 4K / 8K / 1080P
        public String hdr = "";        // Dolby Vision / HDR10+ / HDR10
        public String audio = "";      // Atmos / TrueHD / DTS
        public String codec = "";      // HEVC / AV1

        public String techBadgeLine() {
            List<String> parts = new ArrayList<>();
            if (!resolution.isEmpty()) parts.add(resolution);
            if (!hdr.isEmpty()) parts.add(hdr);
            if (!audio.isEmpty()) parts.add(audio);
            if (!codec.isEmpty() && parts.size() < 3) parts.add(codec);
            return join(parts, " · ");
        }

        public String episodeLabel() {
            if (!isSeries || episode <= 0) return "正片";
            if (season > 0) return String.format(Locale.US, "S%02dE%02d", season, episode);
            return String.format(Locale.US, "第%02d集", episode);
        }
    }

    public static boolean isVideoFile(String filename) {
        if (filename == null) return false;
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return false;
        String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return VIDEO_EXTS.contains(ext);
    }

    /** 解析网盘 / WebDAV 文件名，提取干净片名、集数与 4K/杜比视界技术标签。 */
    public static ParsedMedia parseFilename(String filename, String parentFolder) {
        ParsedMedia out = new ParsedMedia();
        if (filename == null) return out;
        String base = filename.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);

        String combined = (parentFolder == null ? "" : parentFolder + " ") + base;
        String low = combined.toLowerCase(Locale.ROOT);

        // 分辨率识别
        if (low.contains("8k") || low.contains("4320p")) out.resolution = "8K";
        else if (low.contains("4k") || low.contains("2160p") || low.contains("uhd")) out.resolution = "4K";
        else if (low.contains("1080p") || low.contains("1080i")) out.resolution = "1080P";

        // 杜比视界 / HDR 识别
        if (low.contains("dolby") && low.contains("vision")
                || Pattern.compile("(?i)(?:^|[\\s.\\-_\\[(])(?:dv|dovi|dvhe|dvh1)(?:$|[\\s.\\-_\\])])").matcher(combined).find()
                || combined.contains("杜比视界")) {
            out.hdr = "Dolby Vision";
        } else if (low.contains("hdr10+")) {
            out.hdr = "HDR10+";
        } else if (low.contains("hdr10") || Pattern.compile("(?i)(?:^|[\\s.\\-_\\[(])hdr(?:$|[\\s.\\-_\\])])").matcher(combined).find()) {
            out.hdr = "HDR10";
        }

        // 音轨 / 编码识别
        if (low.contains("atmos") || combined.contains("全景声")) out.audio = "Atmos";
        else if (low.contains("truehd")) out.audio = "TrueHD";
        else if (low.contains("dts")) out.audio = "DTS";

        if (low.contains("hevc") || low.contains("x265") || low.contains("h265") || low.contains("h.265")) out.codec = "HEVC";
        else if (low.contains("av1")) out.codec = "AV1";

        // 季 / 集识别
        Matcher sm = SEASON_EP.matcher(base);
        if (sm.find()) {
            out.isSeries = true;
            if (sm.group(1) != null && sm.group(2) != null) {
                out.season = safeInt(sm.group(1), 1);
                out.episode = safeInt(sm.group(2), 1);
            } else if (sm.group(3) != null) {
                out.season = 1;
                out.episode = safeInt(sm.group(3), 1);
            } else if (sm.group(4) != null) {
                out.season = 1;
                out.episode = safeInt(sm.group(4), 1);
            }
        }

        // 年份识别
        Matcher ym = YEAR_PAT.matcher(base);
        if (ym.find()) out.year = ym.group(1);

        // 清理片名：截断季集与画质后缀
        String cleaned = base;
        Matcher smCut = SEASON_EP.matcher(cleaned);
        if (smCut.find() && smCut.start() > 1) {
            cleaned = cleaned.substring(0, smCut.start());
        }
        cleaned = NOISE_CUT.matcher(cleaned).replaceAll("");
        if (!out.year.isEmpty()) {
            int yPos = cleaned.indexOf(out.year);
            if (yPos > 1) cleaned = cleaned.substring(0, yPos);
        }
        cleaned = cleaned.replaceAll("[\\[(【（][^\\])】）]*[\\])】）]", " ");
        cleaned = cleaned.replace('.', ' ').replace('_', ' ').replaceAll("\\s+", " ").trim();
        cleaned = cleaned.replaceAll("[-–—]+$", "").trim();

        // 如果文件名本身只是 "S01E01.mkv" 或 "01.mkv"，改用上级文件夹名作为剧集标题
        if ((cleaned.isEmpty() || cleaned.matches("(?i)(?:s\\d+[\\s._-]*e\\d+|s\\d+|e\\d+|ep?\\d+|\\d{1,3}|season\\s*\\d+)"))
                && parentFolder != null && !parentFolder.trim().isEmpty()) {
            ParsedMedia folderParsed = parseFilename(parentFolder.trim() + ".mkv", null);
            cleaned = folderParsed.cleanTitle.isEmpty() ? parentFolder.trim() : folderParsed.cleanTitle;
            if (out.year.isEmpty()) out.year = folderParsed.year;
            if (!out.isSeries) {
                Matcher digits = Pattern.compile("(\\d{1,3})").matcher(base);
                if (digits.find()) {
                    out.isSeries = true;
                    out.season = 1;
                    out.episode = safeInt(digits.group(1), 1);
                }
            }
        }
        out.cleanTitle = cleaned.isEmpty() ? base : cleaned;
        return out;
    }

    /** 刮削单部影片/剧集的中文海报、评分、年份与简介（优先 TMDB，零配置自动降级豆瓣）。 */
    public static void enrichMetadata(Store store, Catalog.Item item, ParsedMedia parsed) {
        if (item == null || item.title.isEmpty()) return;
        String cacheKey = "scrape:" + Catalog.titleKey(item.title) + ":" + (parsed != null ? parsed.year : "");
        JSONObject cached = store != null ? store.object(cacheKey) : null;
        if (cached != null && cached.optBoolean("ok", false)) {
            applyMeta(item, cached);
            return;
        }
        JSONObject meta = null;
        String tmdbKey = store != null ? store.object("preferences").optString(PREF_TMDB_KEY, "").trim() : "";
        if (!tmdbKey.isEmpty()) {
            meta = scrapeTmdb(item.title, parsed != null ? parsed.year : "", parsed != null && parsed.isSeries, tmdbKey);
        }
        if (meta == null) {
            meta = scrapeDouban(item.title);
        }
        if (meta != null) {
            try { meta.put("ok", true); } catch (Exception ignored) {}
            if (store != null) store.putObject(cacheKey, meta);
            applyMeta(item, meta);
        }
    }

    private static void applyMeta(Catalog.Item item, JSONObject meta) {
        String p = meta.optString("poster", "");
        String b = meta.optString("backdrop", "");
        String r = meta.optString("rating", "");
        String y = meta.optString("year", "");
        String s = meta.optString("summary", "");
        String c = meta.optString("category", "");
        String t = meta.optString("title", "");
        if (!p.isEmpty() && item.poster.isEmpty()) item.poster = p;
        if (!b.isEmpty() && item.backdrop.isEmpty()) item.backdrop = b;
        if (!r.isEmpty() && item.rating.isEmpty()) item.rating = r;
        if (!y.isEmpty() && item.year.isEmpty()) item.year = y;
        if (!s.isEmpty() && item.summary.isEmpty()) item.summary = s;
        if (!c.isEmpty() && item.category.isEmpty()) item.category = c;
        if (!t.isEmpty() && isMostlyAscii(item.title) && !isMostlyAscii(t)) item.title = t;
    }

    private static boolean isMostlyAscii(String s) {
        int ascii = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < 128) ascii++;
        return s.length() > 0 && ascii * 2 > s.length();
    }

    private static JSONObject scrapeTmdb(String title, String year, boolean isSeries, String apiKey) {
        try {
            String kind = isSeries ? "tv" : "multi";
            String url = "https://api.themoviedb.org/3/search/" + kind
                    + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                    + "&language=zh-CN&query=" + URLEncoder.encode(title, "UTF-8");
            if (!year.isEmpty() && !isSeries) url += "&year=" + year;
            String json = Net.get(url);
            JSONArray results = new JSONObject(json).optJSONArray("results");
            if (results == null || results.length() == 0) return null;
            JSONObject best = results.optJSONObject(0);
            if (best == null) return null;
            JSONObject out = new JSONObject();
            String posterPath = best.optString("poster_path", "");
            if (!posterPath.isEmpty()) out.put("poster", "https://image.tmdb.org/t/p/w500" + posterPath);
            String backdropPath = best.optString("backdrop_path", "");
            if (!backdropPath.isEmpty()) out.put("backdrop", "https://image.tmdb.org/t/p/original" + backdropPath);
            double vote = best.optDouble("vote_average", 0);
            if (vote > 0.1) out.put("rating", String.format(Locale.US, "%.1f", vote));
            String date = best.optString("release_date", best.optString("first_air_date", ""));
            if (date.length() >= 4) out.put("year", date.substring(0, 4));
            out.put("summary", best.optString("overview", ""));
            out.put("title", best.optString("title", best.optString("name", "")));
            out.put("category", "tv".equals(best.optString("media_type")) || isSeries ? "剧集" : "电影");
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONObject scrapeDouban(String title) {
        try {
            String url = "https://movie.douban.com/j/subject_suggest?q=" + URLEncoder.encode(title, "UTF-8");
            String json = Net.get(url);
            JSONArray arr = new JSONArray(json);
            if (arr.length() == 0) return null;
            JSONObject best = arr.optJSONObject(0);
            if (best == null) return null;
            JSONObject out = new JSONObject();
            String img = best.optString("img", "");
            if (!img.isEmpty()) out.put("poster", img);
            out.put("year", best.optString("year", ""));
            out.put("title", best.optString("title", ""));
            String type = best.optString("type", "");
            out.put("category", "tv".equalsIgnoreCase(type) ? "剧集" : "电影");
            String subTitle = best.optString("sub_title", "");
            if (!subTitle.isEmpty()) out.put("summary", "原名：" + subTitle);
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 为详情页自动获取真正的 16:9 高清横屏大海报/剧照（对标 Infuse / 网易爆米花）：
     *   1. 若已配置 TMDB API Key，直接取 TMDB original 16:9 原画级横屏背景图（1920×1080 / 4K）；
     *   2. 免 Key 默认走豆瓣高清横屏剧照接口（从剧照库筛选最宽横屏图并提取 /view/photo/l/ 原画大图，约 1200–1920px）。
     */
    public static String fetchHdBackdrop(Store store, String title, String year, boolean isSeries) {
        if (title == null || title.trim().isEmpty()) return "";
        String key = "hd-bg:" + Catalog.titleKey(title);
        if (store != null) {
            JSONObject cached = store.object(key);
            if (cached != null && cached.optBoolean("done", false)) {
                return cached.optString("url", "");
            }
        }
        String found = "";
        String tmdbKey = store != null ? store.object("preferences").optString(PREF_TMDB_KEY, "").trim() : "";
        if (!tmdbKey.isEmpty()) {
            JSONObject tmdb = scrapeTmdb(title, year == null ? "" : year, isSeries, tmdbKey);
            if (tmdb != null) found = tmdb.optString("backdrop", "");
        }
        if (found.isEmpty()) {
            found = fetchDoubanHorizontalStill(title);
        }
        if (store != null && !found.isEmpty()) {
            try {
                store.putObject(key, new JSONObject().put("done", true).put("url", found));
            } catch (Exception ignored) {}
        }
        return found;
    }

    private static String fetchDoubanHorizontalStill(String title) {
        try {
            String sUrl = "https://movie.douban.com/j/subject_suggest?q=" + URLEncoder.encode(title.trim(), "UTF-8");
            JSONArray arr = new JSONArray(Net.get(sUrl));
            if (arr.length() == 0) return "";
            String subjectId = "";
            String kind = "movie";
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                subjectId = id;
                if ("tv".equalsIgnoreCase(o.optString("type"))) kind = "tv";
                if (Catalog.titleKey(o.optString("title", "")).equals(Catalog.titleKey(title))) break;
            }
            if (subjectId.isEmpty()) return "";

            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", "https://m.douban.com/");
            headers.put("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15");
            String pUrl = "https://m.douban.com/rexxar/api/v2/" + kind + "/" + subjectId + "/photos?type=S&count=12";
            String resp;
            try { resp = Net.get(pUrl, headers); }
            catch (Exception e) {
                // 电影/剧集类型不匹配时回退 movie 路径重试一次
                resp = Net.get("https://m.douban.com/rexxar/api/v2/movie/" + subjectId + "/photos?type=S&count=12", headers);
            }
            JSONArray photos = new JSONObject(resp).optJSONArray("photos");
            if (photos == null || photos.length() == 0) return "";
            String bestUrl = "";
            double bestScore = -1;
            Pattern pidPat = Pattern.compile("/p(\\d+)\\.");
            for (int i = 0; i < photos.length(); i++) {
                JSONObject p = photos.optJSONObject(i);
                if (p == null) continue;
                JSONObject img = p.optJSONObject("image");
                if (img == null) continue;
                JSONObject large = img.optJSONObject("large");
                if (large == null) large = img.optJSONObject("normal");
                if (large == null) continue;
                int w = large.optInt("width", 0);
                int h = large.optInt("height", 0);
                String u = large.optString("url", "");
                if (u.isEmpty() || w <= 0 || h <= 0) continue;
                double ratio = (double) w / h;
                // 强烈偏好 16:9 横屏剧照（宽明显大于高，如 1.45 ~ 2.4）
                if (ratio < 1.25) continue;
                double score = 100.0 - Math.abs(ratio - 1.777) * 40.0 + Math.min(w, 1920) / 100.0;
                if (score > bestScore) {
                    bestScore = score;
                    Matcher m = pidPat.matcher(u);
                    bestUrl = m.find()
                            ? ("https://img3.doubanio.com/view/photo/l/public/p" + m.group(1) + ".jpg")
                            : u;
                }
            }
            return bestUrl;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static int safeInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
