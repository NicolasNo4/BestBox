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
    public static volatile boolean metadataDirty = false;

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

    /** 返回当前生效的 TMDB API Key：优先用户设置，缺省回落本地构建预置 Key。 */
    public static String effectiveTmdbKey(Store store) {
        String saved = store != null ? store.object("preferences").optString(PREF_TMDB_KEY, "").trim() : "";
        if (!saved.isEmpty()) return saved;
        return BuildConfig.DEFAULT_TMDB_API_KEY == null ? "" : BuildConfig.DEFAULT_TMDB_API_KEY.trim();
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
        String tmdbKey = effectiveTmdbKey(store);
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

    /** 详情页 Infuse 级完整视觉包：TMDB 4K 无字 16:9 横幅 + 透明艺术字片名 Logo + TMDB 评分与分集信息入口。 */
    public static final class TmdbArtwork {
        public int tmdbId = 0;
        public String mediaType = ""; // movie | tv
        public String title = "";
        public String backdrop = "";
        public String logo = "";
        public String poster = "";
        public String rating = "";
        public String year = "";
        public String overview = "";

        public JSONObject json() {
            JSONObject j = new JSONObject();
            try {
                j.put("tmdbId", tmdbId).put("mediaType", mediaType).put("title", title)
                 .put("backdrop", backdrop).put("logo", logo).put("poster", poster)
                 .put("rating", rating).put("year", year).put("overview", overview);
            } catch (Exception ignored) {}
            return j;
        }

        public static TmdbArtwork from(JSONObject j) {
            TmdbArtwork a = new TmdbArtwork();
            if (j == null) return a;
            a.tmdbId = j.optInt("tmdbId", 0);
            a.mediaType = j.optString("mediaType", "");
            a.title = j.optString("title", "");
            a.backdrop = j.optString("backdrop", "");
            a.logo = j.optString("logo", "");
            a.poster = j.optString("poster", "");
            a.rating = j.optString("rating", "");
            a.year = j.optString("year", "");
            a.overview = j.optString("overview", "");
            return a;
        }
    }

    /** 「更改元数据」TMDB 候选作品条目。 */
    public static final class TmdbCandidate {
        public int tmdbId = 0;
        public String mediaType = "movie"; // movie | tv
        public String title = "";
        public String originalTitle = "";
        public String year = "";
        public String rating = "";
        public String poster = "";
        public String backdrop = "";
        public String overview = "";
    }

    /** 计算作品的稳定元数据覆写键（优先按媒体库源 + 剧集/影片唯一 ID，绝不让同名美剧与旧电影互相覆盖）。 */
    public static String overrideKey(Catalog.Item item) {
        if (item == null) return "";
        if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
            String sid = !item.seriesId.isEmpty() ? item.seriesId : item.vodId;
            if (!sid.isEmpty()) return "meta-ovr:" + item.source + ":" + sid;
        }
        String base = Catalog.titleKey(Catalog.seriesTitle(item));
        if (base.isEmpty()) return "";
        String kind = ("series".equals(item.group) || item.category.contains("剧") || item.category.contains("漫")) ? "tv" : "movie";
        return "meta-ovr:title:" + base + ":" + kind + ":" + (item.year == null ? "" : item.year);
    }

    /** 读取作品是否已手动指定元数据覆写。 */
    public static TmdbArtwork loadOverride(Store store, Catalog.Item item) {
        if (store == null || item == null) return null;
        String key = overrideKey(item);
        if (key.isEmpty()) return null;
        JSONObject j = store.object(key);
        if (j == null || (!j.optBoolean("override", false) && j.optInt("tmdbId", 0) <= 0)) return null;
        return TmdbArtwork.from(j);
    }

    /** 将已保存的手动元数据覆写应用到作品条目（保留单集的 " · S01E01" 后缀）。 */
    public static boolean applyOverride(Store store, Catalog.Item item) {
        TmdbArtwork ovr = loadOverride(store, item);
        if (ovr == null) return false;
        applyArtworkToItem(item, ovr, true);
        return true;
    }

    public static void applyArtworkToItem(Catalog.Item item, TmdbArtwork art, boolean forceOverwrite) {
        if (item == null || art == null) return;
        if (art.tmdbId > 0) item.tmdbId = art.mediaType + ":" + art.tmdbId;
        if ("tv".equals(art.mediaType)) {
            item.group = "series";
            if (item.category.isEmpty() || "电影".equals(item.category)) item.category = "剧集";
        } else if ("movie".equals(art.mediaType)) {
            item.group = "movie";
            if (item.category.isEmpty() || "剧集".equals(item.category) || "电视剧".equals(item.category)) item.category = "电影";
        }
        if (forceOverwrite && !art.title.isEmpty()) {
            String epSuffix = Catalog.episodeTitle(item);
            item.title = epSuffix.isEmpty() ? art.title : (art.title + " · " + epSuffix);
        }
        if (!art.poster.isEmpty() && (forceOverwrite || item.poster.isEmpty())) item.poster = art.poster;
        if (!art.backdrop.isEmpty() && (forceOverwrite || item.backdrop.isEmpty())) item.backdrop = art.backdrop;
        if (!art.logo.isEmpty() && (forceOverwrite || item.logo.isEmpty())) item.logo = art.logo;
        if (!art.year.isEmpty() && (forceOverwrite || item.year.isEmpty())) item.year = art.year;
        if (!art.rating.isEmpty() && (forceOverwrite || item.rating.isEmpty())) item.rating = art.rating;
        if (!art.overview.isEmpty() && (forceOverwrite || item.summary.isEmpty())) item.summary = art.overview;
    }

    /** 保存手动更改的元数据，并立即同步更新媒体库缓存、继续观看、历史记录与收藏夹中的所有关联记录！ */
    public static void saveOverride(Store store, Catalog.Item target, TmdbArtwork art) {
        if (store == null || target == null || art == null) return;
        String key = overrideKey(target);
        if (!key.isEmpty()) {
            try {
                JSONObject j = art.json();
                j.put("override", true);
                store.putObject(key, j);
            } catch (Exception ignored) {}
        }
        String targetSeriesId = !target.seriesId.isEmpty() ? target.seriesId : target.vodId;
        String targetTitleKey = Catalog.titleKey(Catalog.seriesTitle(target));
        applyArtworkToItem(target, art, true);

        // 同步刷新 history / favorites 数组
        for (String listKey : new String[]{"history", "favorites"}) {
            JSONArray arr = store.array(listKey);
            boolean changed = false;
            JSONArray updated = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject jo = arr.optJSONObject(i);
                if (jo == null) continue;
                Catalog.Item it = Catalog.Item.from(jo);
                if (matchesTargetWork(it, target, targetSeriesId, targetTitleKey)) {
                    applyArtworkToItem(it, art, true);
                    updated.put(it.json());
                    changed = true;
                } else {
                    updated.put(jo);
                }
            }
            if (changed) store.put(listKey, updated);
        }

        // 同步刷新媒体库缓存与 Emby 继续观看缓存
        for (String cacheKey : new String[]{MediaLibraryManager.CACHE_KEY, MediaLibraryManager.RESUME_KEY}) {
            List<Catalog.Item> cached = store.cached(cacheKey);
            if (cached.isEmpty()) continue;
            boolean changed = false;
            for (Catalog.Item it : cached) {
                if (matchesTargetWork(it, target, targetSeriesId, targetTitleKey)) {
                    applyArtworkToItem(it, art, true);
                    changed = true;
                }
            }
            if (changed) store.cache(cacheKey, cached);
        }
        metadataDirty = true;
    }

    public static void clearOverride(Store store, Catalog.Item target) {
        if (store == null || target == null) return;
        String key = overrideKey(target);
        if (!key.isEmpty()) store.remove(key);
        metadataDirty = true;
    }

    private static boolean matchesTargetWork(Catalog.Item cand, Catalog.Item target, String targetSeriesId, String targetTitleKey) {
        if (cand == null || target == null) return false;
        if (!target.source.isEmpty() && target.source.equals(cand.source)) {
            String candSid = !cand.seriesId.isEmpty() ? cand.seriesId : cand.vodId;
            if (!targetSeriesId.isEmpty() && targetSeriesId.equals(candSid)) return true;
        }
        return !targetTitleKey.isEmpty()
                && targetTitleKey.equals(Catalog.titleKey(Catalog.seriesTitle(cand)))
                && target.source.equals(cand.source);
    }

    /** 搜索 TMDB 候选作品列表（支持关键词、年份、类型过滤，以及直接输入 TMDB ID 如 222289 / tv/222289 / movie/671）。 */
    public static List<TmdbCandidate> searchTmdbCandidates(Store store, String rawQuery, String year, String mediaTypeFilter) {
        List<TmdbCandidate> out = new ArrayList<>();
        String apiKey = effectiveTmdbKey(store);
        if (apiKey.isEmpty() || rawQuery == null || rawQuery.trim().isEmpty()) return out;
        String q = rawQuery.trim();
        String y = year == null ? "" : year.trim().replaceAll("[^0-9]", "");
        if (y.length() != 4) y = "";

        // 1. 支持直接输入 TMDB ID（如 "222289"、"tv/222289"、"movie/671"）
        Matcher idMat = Pattern.compile("^(?i)(?:(tv|movie)[/:\\s]+)?(\\d{2,9})$").matcher(q);
        if (idMat.matches()) {
            String forcedType = idMat.group(1) == null ? "" : idMat.group(1).toLowerCase(Locale.ROOT);
            int tid = safeInt(idMat.group(2), 0);
            String[] kinds = !forcedType.isEmpty() ? new String[]{forcedType}
                    : ("tv".equals(mediaTypeFilter) ? new String[]{"tv"}
                    : ("movie".equals(mediaTypeFilter) ? new String[]{"movie"} : new String[]{"tv", "movie"}));
            for (String k : kinds) {
                try {
                    String u = "https://api.themoviedb.org/3/" + k + "/" + tid
                            + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8") + "&language=zh-CN";
                    JSONObject o = new JSONObject(Net.get(u));
                    if (o.optInt("id", 0) > 0) out.add(parseCandidate(o, k));
                } catch (Exception ignored) {}
            }
            if (!out.isEmpty()) return out;
        }

        // 2. 关键词搜索（按类型筛选 tv / movie / all）
        String[] kinds = "tv".equals(mediaTypeFilter) ? new String[]{"tv"}
                : ("movie".equals(mediaTypeFilter) ? new String[]{"movie"} : new String[]{"tv", "movie"});
        Set<String> seen = new HashSet<>();
        for (String k : kinds) {
            try {
                String u = "https://api.themoviedb.org/3/search/" + k
                        + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                        + "&language=zh-CN&query=" + URLEncoder.encode(q, "UTF-8");
                if (!y.isEmpty()) u += ("tv".equals(k) ? "&first_air_date_year=" : "&year=") + y;
                JSONArray arr = new JSONObject(Net.get(u)).optJSONArray("results");
                if ((arr == null || arr.length() == 0) && !y.isEmpty()) {
                    // 年份过滤无结果时放宽年份再查一次
                    String u2 = "https://api.themoviedb.org/3/search/" + k
                            + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                            + "&language=zh-CN&query=" + URLEncoder.encode(q, "UTF-8");
                    arr = new JSONObject(Net.get(u2)).optJSONArray("results");
                }
                if (arr == null) continue;
                for (int i = 0; i < arr.length() && out.size() < 24; i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    TmdbCandidate c = parseCandidate(o, k);
                    if (c.tmdbId > 0 && seen.add(c.mediaType + ":" + c.tmdbId)) out.add(c);
                }
            } catch (Exception ignored) {}
        }
        // 按相关性排序：年份精确匹配优先，其次热门与评分
        final String wantYear = y;
        final String wantKey = Catalog.titleKey(q);
        Collections.sort(out, (a, b) -> {
            int sa = (Catalog.titleKey(a.title).equals(wantKey) ? 100 : 0) + (!wantYear.isEmpty() && wantYear.equals(a.year) ? 120 : 0);
            int sb = (Catalog.titleKey(b.title).equals(wantKey) ? 100 : 0) + (!wantYear.isEmpty() && wantYear.equals(b.year) ? 120 : 0);
            if (sa != sb) return sb - sa;
            return b.year.compareTo(a.year);
        });
        return out;
    }

    private static TmdbCandidate parseCandidate(JSONObject o, String kind) {
        TmdbCandidate c = new TmdbCandidate();
        c.tmdbId = o.optInt("id", 0);
        c.mediaType = "tv".equals(kind) ? "tv" : "movie";
        c.title = o.optString("title", o.optString("name", "")).trim();
        c.originalTitle = o.optString("original_title", o.optString("original_name", "")).trim();
        String date = o.optString("release_date", o.optString("first_air_date", ""));
        if (date.length() >= 4) c.year = date.substring(0, 4);
        double vote = o.optDouble("vote_average", 0);
        if (vote > 0.1) c.rating = String.format(Locale.US, "%.1f", vote);
        String pp = o.optString("poster_path", "");
        if (!pp.isEmpty()) c.poster = "https://image.tmdb.org/t/p/w500" + pp;
        String bp = o.optString("backdrop_path", "");
        if (!bp.isEmpty()) c.backdrop = "https://image.tmdb.org/t/p/original" + bp;
        c.overview = o.optString("overview", "").trim();
        return c;
    }

    /** 按精确 TMDB ID 与类型（tv / movie）拉取完整 4K 无字横幅、透明艺术字 Logo 与作品详情。 */
    public static TmdbArtwork fetchTmdbDetailsById(Store store, int tmdbId, String mediaType) {
        TmdbArtwork art = new TmdbArtwork();
        String apiKey = effectiveTmdbKey(store);
        if (tmdbId <= 0 || apiKey.isEmpty()) return art;
        String kind = "tv".equals(mediaType) ? "tv" : "movie";
        art.tmdbId = tmdbId;
        art.mediaType = kind;
        try {
            String dUrl = "https://api.themoviedb.org/3/" + kind + "/" + tmdbId
                    + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8") + "&language=zh-CN";
            JSONObject d = new JSONObject(Net.get(dUrl));
            art.title = d.optString("title", d.optString("name", "")).trim();
            String bp = d.optString("backdrop_path", "");
            if (!bp.isEmpty()) art.backdrop = "https://image.tmdb.org/t/p/original" + bp;
            String pp = d.optString("poster_path", "");
            if (!pp.isEmpty()) art.poster = "https://image.tmdb.org/t/p/w500" + pp;
            double vote = d.optDouble("vote_average", 0);
            if (vote > 0.1) art.rating = String.format(Locale.US, "%.1f", vote);
            String date = d.optString("release_date", d.optString("first_air_date", ""));
            if (date.length() >= 4) art.year = date.substring(0, 4);
            art.overview = d.optString("overview", "").trim();
        } catch (Exception ignored) {}
        try {
            String imgUrl = "https://api.themoviedb.org/3/" + kind + "/" + tmdbId
                    + "/images?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                    + "&include_image_language=zh,zh-CN,en,null";
            JSONObject imgs = new JSONObject(Net.get(imgUrl));
            String bestBg = pickBestBackdrop(imgs.optJSONArray("backdrops"));
            if (!bestBg.isEmpty()) art.backdrop = "https://image.tmdb.org/t/p/original" + bestBg;
            String bestLogo = pickBestLogo(imgs.optJSONArray("logos"));
            if (!bestLogo.isEmpty()) art.logo = "https://image.tmdb.org/t/p/w500" + bestLogo;
        } catch (Exception ignored) {}
        return art;
    }

    public static final class EpisodeMeta {
        public int number;
        public String name = "";
        public String overview = "";
        public String stillUrl = "";
        public String airDate = "";
        public int runtime = 0;
    }

    /**
     * 拉取 Infuse / 网易爆米花同源视觉资源：
     *   1. 优先查 TMDB：选取最高清无字 16:9 横幅（original）+ 中文/英文透明 PNG 艺术字片名 Logo + 评分与简介；
     *   2. 若 TMDB 未收录（如极少数国产短剧），自动回退豆瓣高清 16:9 横屏剧照原图。
     */
    public static TmdbArtwork fetchRichArtwork(Store store, String title, String year, boolean isSeries) {
        TmdbArtwork empty = new TmdbArtwork();
        if (title == null || title.trim().isEmpty()) return empty;
        String cleanQuery = title.trim().replaceAll("[\\[(（【].*?[\\])）】]", "").trim();
        if (cleanQuery.isEmpty()) cleanQuery = title.trim();

        String cleanYear = year == null ? "" : year.trim().replaceAll("[^0-9]", "");
        if (cleanYear.length() != 4) cleanYear = "";
        String cacheKey = "tmdb-art-v3:" + Catalog.titleKey(cleanQuery) + ":" + (isSeries ? "tv" : "m") + ":" + cleanYear;
        if (store != null) {
            JSONObject cached = store.object(cacheKey);
            if (cached != null && cached.optBoolean("done", false)) {
                return TmdbArtwork.from(cached);
            }
        }

        TmdbArtwork art = new TmdbArtwork();
        String apiKey = effectiveTmdbKey(store);
        if (!apiKey.isEmpty()) {
            art = fetchTmdbRich(cleanQuery, cleanYear, isSeries, apiKey);
        }
        if (art.backdrop.isEmpty()) {
            art.backdrop = fetchDoubanHorizontalStill(cleanQuery);
        }
        if (store != null && (!art.backdrop.isEmpty() || !art.logo.isEmpty())) {
            try {
                JSONObject j = art.json();
                j.put("done", true);
                store.putObject(cacheKey, j);
            } catch (Exception ignored) {}
        }
        return art;
    }

    private static TmdbArtwork fetchTmdbRich(String title, String year, boolean isSeries, String apiKey) {
        TmdbArtwork art = new TmdbArtwork();
        try {
            String searchKind = isSeries ? "tv" : "movie";
            String sUrl = "https://api.themoviedb.org/3/search/" + searchKind
                    + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                    + "&language=zh-CN&query=" + URLEncoder.encode(title, "UTF-8");
            if (year != null && year.length() == 4) {
                sUrl += (isSeries ? "&first_air_date_year=" : "&year=") + year;
            }
            JSONArray results = new JSONObject(Net.get(sUrl)).optJSONArray("results");
            if ((results == null || results.length() == 0) && year != null && year.length() == 4) {
                String noYearUrl = "https://api.themoviedb.org/3/search/" + searchKind
                        + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                        + "&language=zh-CN&query=" + URLEncoder.encode(title, "UTF-8");
                results = new JSONObject(Net.get(noYearUrl)).optJSONArray("results");
            }
            if (results == null || results.length() == 0) {
                String fallbackUrl = "https://api.themoviedb.org/3/search/multi?api_key="
                        + URLEncoder.encode(apiKey, "UTF-8") + "&language=zh-CN&query=" + URLEncoder.encode(title, "UTF-8");
                results = new JSONObject(Net.get(fallbackUrl)).optJSONArray("results");
            }
            if (results == null || results.length() == 0) return art;

            // 综合片名、类型（剧集 vs 电影）与年份精准打分，彻底杜绝新美剧误匹配成多年前旧电影！
            JSONObject best = null;
            double bestScore = -1e9;
            String wantKey = Catalog.titleKey(title);
            int wantYear = (year != null && year.length() == 4) ? safeInt(year, 0) : 0;
            for (int i = 0; i < results.length(); i++) {
                JSONObject cand = results.optJSONObject(i);
                if (cand == null) continue;
                String mt = cand.optString("media_type", searchKind);
                if ("person".equals(mt)) continue;
                double score = 0.0;
                String candName = cand.optString("title", cand.optString("name", ""));
                String candKey = Catalog.titleKey(candName);
                if (candKey.equals(wantKey)) score += 120.0;
                else if (candKey.contains(wantKey) || wantKey.contains(candKey)) score += 50.0;

                boolean candIsTv = "tv".equals(mt);
                if (candIsTv == isSeries) score += 90.0;
                else score -= 80.0;

                String date = cand.optString("release_date", cand.optString("first_air_date", ""));
                int candYear = date.length() >= 4 ? safeInt(date.substring(0, 4), 0) : 0;
                if (wantYear > 0 && candYear > 0) {
                    int diff = Math.abs(candYear - wantYear);
                    if (diff == 0) score += 140.0;
                    else if (diff == 1) score += 70.0;
                    else if (diff >= 5) score -= 110.0;
                }
                score += Math.min(20.0, cand.optDouble("popularity", 0) / 20.0);
                if (score > bestScore) { bestScore = score; best = cand; }
            }
            if (best == null) return art;

            art.tmdbId = best.optInt("id", 0);
            art.mediaType = best.optString("media_type", searchKind);
            if (!"tv".equals(art.mediaType) && !"movie".equals(art.mediaType)) art.mediaType = searchKind;
            art.title = best.optString("title", best.optString("name", "")).trim();
            String bp = best.optString("backdrop_path", "");
            if (!bp.isEmpty()) art.backdrop = "https://image.tmdb.org/t/p/original" + bp;
            String pp = best.optString("poster_path", "");
            if (!pp.isEmpty()) art.poster = "https://image.tmdb.org/t/p/w500" + pp;
            double vote = best.optDouble("vote_average", 0);
            if (vote > 0.1) art.rating = String.format(Locale.US, "%.1f", vote);
            String date = best.optString("release_date", best.optString("first_air_date", ""));
            if (date.length() >= 4) art.year = date.substring(0, 4);
            art.overview = best.optString("overview", "");

            // 拉取 /images：挑选最锐利的无字 16:9 横幅 + 中文/英文透明 PNG 艺术字片名 Logo
            if (art.tmdbId > 0) {
                try {
                    String imgUrl = "https://api.themoviedb.org/3/" + art.mediaType + "/" + art.tmdbId
                            + "/images?api_key=" + URLEncoder.encode(apiKey, "UTF-8")
                            + "&include_image_language=zh,zh-CN,en,null";
                    JSONObject imgs = new JSONObject(Net.get(imgUrl));
                    String bestBg = pickBestBackdrop(imgs.optJSONArray("backdrops"));
                    if (!bestBg.isEmpty()) art.backdrop = "https://image.tmdb.org/t/p/original" + bestBg;
                    String bestLogo = pickBestLogo(imgs.optJSONArray("logos"));
                    if (!bestLogo.isEmpty()) art.logo = "https://image.tmdb.org/t/p/w500" + bestLogo;
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return art;
    }

    /** 优先挑选无文字（iso_639_1 == null）的高分辨率 16:9 宽屏横幅。 */
    private static String pickBestBackdrop(JSONArray backdrops) {
        if (backdrops == null || backdrops.length() == 0) return "";
        String best = "";
        double bestScore = -1;
        for (int i = 0; i < backdrops.length(); i++) {
            JSONObject b = backdrops.optJSONObject(i);
            if (b == null) continue;
            String path = b.optString("file_path", "");
            if (path.isEmpty()) continue;
            boolean noText = b.isNull("iso_639_1") || b.optString("iso_639_1", "").isEmpty();
            int w = b.optInt("width", 0);
            double vote = b.optDouble("vote_average", 0);
            double score = (noText ? 200.0 : 0.0) + Math.min(w, 3840) / 30.0 + vote * 8.0;
            if (score > bestScore) { bestScore = score; best = path; }
        }
        return best;
    }

    /** 优先挑选中文透明 PNG 艺术字 Logo，其次英文透明 PNG Logo。 */
    private static String pickBestLogo(JSONArray logos) {
        if (logos == null || logos.length() == 0) return "";
        String best = "";
        double bestScore = -1;
        for (int i = 0; i < logos.length(); i++) {
            JSONObject l = logos.optJSONObject(i);
            if (l == null) continue;
            String path = l.optString("file_path", "");
            if (path.isEmpty() || path.toLowerCase(Locale.ROOT).endsWith(".svg")) continue;
            String lang = l.optString("iso_639_1", "").toLowerCase(Locale.ROOT);
            int w = l.optInt("width", 0);
            double vote = l.optDouble("vote_average", 0);
            double langBonus = lang.startsWith("zh") ? 300.0 : ("en".equals(lang) ? 100.0 : 0.0);
            double score = langBonus + Math.min(w, 1600) / 40.0 + vote * 5.0;
            if (score > bestScore) { bestScore = score; best = path; }
        }
        return best;
    }

    /** 拉取剧集每一集的 TMDB 独立 16:9 高清剧照、真实分集标题、时长与分集简介。 */
    public static Map<Integer, EpisodeMeta> fetchSeasonEpisodes(Store store, int tmdbId, int season) {
        Map<Integer, EpisodeMeta> map = new HashMap<>();
        String apiKey = effectiveTmdbKey(store);
        if (tmdbId <= 0 || apiKey.isEmpty()) return map;
        try {
            String url = "https://api.themoviedb.org/3/tv/" + tmdbId + "/season/" + Math.max(1, season)
                    + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8") + "&language=zh-CN";
            JSONArray eps = new JSONObject(Net.get(url)).optJSONArray("episodes");
            if (eps == null) return map;
            for (int i = 0; i < eps.length(); i++) {
                JSONObject e = eps.optJSONObject(i);
                if (e == null) continue;
                int num = e.optInt("episode_number", i + 1);
                EpisodeMeta m = new EpisodeMeta();
                m.number = num;
                m.name = e.optString("name", "");
                m.overview = e.optString("overview", "");
                m.airDate = e.optString("air_date", "");
                m.runtime = e.optInt("runtime", 0);
                String sp = e.optString("still_path", "");
                if (!sp.isEmpty()) m.stillUrl = "https://image.tmdb.org/t/p/w500" + sp;
                map.put(num, m);
            }
        } catch (Exception ignored) {}
        return map;
    }

    /** 拉取 TMDB 10 部同类推荐影片/剧集（优先 recommendations，不足时补充 similar）。 */
    public static List<Catalog.Item> fetchTmdbSimilar(Store store, int tmdbId, String mediaType) {
        List<Catalog.Item> out = new ArrayList<>();
        String apiKey = effectiveTmdbKey(store);
        if (tmdbId <= 0 || apiKey.isEmpty()) return out;
        String kind = "tv".equals(mediaType) ? "tv" : "movie";
        Set<String> seen = new HashSet<>();
        for (String endpoint : new String[]{"recommendations", "similar"}) {
            if (out.size() >= 10) break;
            try {
                String url = "https://api.themoviedb.org/3/" + kind + "/" + tmdbId + "/" + endpoint
                        + "?api_key=" + URLEncoder.encode(apiKey, "UTF-8") + "&language=zh-CN&page=1";
                JSONArray arr = new JSONObject(Net.get(url)).optJSONArray("results");
                if (arr == null) continue;
                for (int i = 0; i < arr.length() && out.size() < 10; i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String title = o.optString("title", o.optString("name", "")).trim();
                    if (title.isEmpty() || !seen.add(Catalog.titleKey(title))) continue;
                    Catalog.Item it = new Catalog.Item();
                    it.title = title;
                    String pp = o.optString("poster_path", "");
                    if (!pp.isEmpty()) it.poster = "https://image.tmdb.org/t/p/w500" + pp;
                    String bp = o.optString("backdrop_path", "");
                    if (!bp.isEmpty()) it.backdrop = "https://image.tmdb.org/t/p/original" + bp;
                    double vote = o.optDouble("vote_average", 0);
                    if (vote > 0.1) it.rating = String.format(Locale.US, "%.1f", vote);
                    String date = o.optString("release_date", o.optString("first_air_date", ""));
                    if (date.length() >= 4) it.year = date.substring(0, 4);
                    it.summary = o.optString("overview", "");
                    it.category = "tv".equals(kind) ? "剧集" : "电影";
                    out.add(it);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static String fetchHdBackdrop(Store store, String title, String year, boolean isSeries) {
        return fetchRichArtwork(store, title, year, isSeries).backdrop;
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
