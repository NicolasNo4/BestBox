package com.wangshaojie.libretv;

import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/**
 * Infuse 风格个人媒体库管理器：
 *   支持三种主流挂载协议，并自动刮削海报与 4K / 杜比视界元信息：
 *     1. emby   — Emby / Jellyfin 媒体服务器（原生 API 认证、读取海报/简介/4K/杜比视界流、直连原画播放）
 *     2. alist  — AList / OpenList 网盘挂载（115 / 阿里云盘 / 夸克网盘 / 百度网盘 / 天翼 / OneDrive / PikPak）
 *     3. webdav — 标准 WebDAV 网盘 / NAS 挂载（飞牛 fnOS / 极空间 / 群晖 / 威联通 / 夸克WebDAV / 115WebDAV）
 */
public final class MediaLibraryManager {
    private MediaLibraryManager() {}

    public static final String MOUNTS_KEY = "media-mounts";
    public static final String CACHE_KEY = "media-library-cache";
    public static final String RESUME_KEY = "media-emby-resume";
    public static final String VIEWS_KEY = "media-emby-views";
    public static final String SERIES_EP_PREFIX = "media-series-eps:";

    public static final String TYPE_EMBY = "emby";
    public static final String TYPE_ALIST = "alist";
    public static final String TYPE_WEBDAV = "webdav";

    public static final class Mount {
        public String id = "";
        public String name = "";
        public String type = TYPE_EMBY; // emby | alist | webdav
        public String url = "";
        public String username = "";
        public String password = "";
        public String token = "";       // Emby API Key 或 AccessToken / AList Token
        public String userId = "";      // Emby UserId
        public String path = "/";       // 网盘/WebDAV 起始目录

        public JSONObject json() {
            JSONObject j = new JSONObject();
            try {
                j.put("id", id).put("name", name).put("type", type).put("url", url)
                 .put("username", username).put("password", password)
                 .put("token", token).put("userId", userId).put("path", path);
            } catch (JSONException ignored) {}
            return j;
        }

        public static Mount from(JSONObject j) {
            Mount m = new Mount();
            m.id = j.optString("id", UUID.randomUUID().toString());
            m.name = j.optString("name", "未命名媒体库");
            m.type = j.optString("type", TYPE_EMBY);
            m.url = trimTrailingSlash(j.optString("url", ""));
            m.username = j.optString("username", "");
            m.password = j.optString("password", "");
            m.token = j.optString("token", "");
            m.userId = j.optString("userId", "");
            m.path = j.optString("path", "/");
            if (m.path.isEmpty()) m.path = "/";
            return m;
        }

        public String typeBadge() {
            if (TYPE_EMBY.equals(type)) return "Emby / Jellyfin";
            if (TYPE_ALIST.equals(type)) return "网盘 (AList)";
            return "WebDAV";
        }
    }

    public static List<Mount> loadMounts(Store store) {
        List<Mount> out = new ArrayList<>();
        JSONArray arr = store.array(MOUNTS_KEY);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(Mount.from(o));
        }
        return out;
    }

    public static void saveMounts(Store store, List<Mount> mounts) {
        JSONArray arr = new JSONArray();
        for (Mount m : mounts) arr.put(m.json());
        store.put(MOUNTS_KEY, arr);
    }

    public static void addOrUpdateMount(Store store, Mount mount) {
        List<Mount> list = loadMounts(store);
        if (mount.id == null || mount.id.isEmpty()) mount.id = UUID.randomUUID().toString();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(mount.id)) {
                list.set(i, mount);
                replaced = true;
                break;
            }
        }
        if (!replaced) list.add(mount);
        saveMounts(store, list);
    }

    public static void removeMount(Store store, String mountId) {
        List<Mount> list = loadMounts(store);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(mountId)) list.remove(i);
        }
        saveMounts(store, list);
    }

    public interface SyncCallback {
        void onProgress(String msg);
    }

    /** 刷新并刮削全部已挂载的 Emby 库与网盘 / WebDAV 目录。 */
    public static List<Catalog.Item> syncAll(Store store, String onlyMountId, SyncCallback cb) throws Exception {
        List<Mount> mounts = loadMounts(store);
        List<Catalog.Item> all = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Mount m : mounts) {
            if (onlyMountId != null && !onlyMountId.isEmpty() && !onlyMountId.equals(m.id)) continue;
            if (cb != null) cb.onProgress("正在扫描「" + m.name + "」(" + m.typeBadge() + ")…");
            try {
                List<Catalog.Item> items;
                if (TYPE_EMBY.equals(m.type)) {
                    items = scanEmby(store, m, cb);
                } else if (TYPE_ALIST.equals(m.type)) {
                    items = scanAlist(store, m, cb);
                } else {
                    items = scanWebDav(store, m, cb);
                }
                for (Catalog.Item it : items) MediaScraper.applyOverride(store, it);
                all.addAll(items);
            } catch (Exception e) {
                errors.add(m.name + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        if (onlyMountId == null || onlyMountId.isEmpty()) {
            store.cache(CACHE_KEY, all);
        }
        if (all.isEmpty() && !errors.isEmpty()) {
            throw new IOException(errors.get(0));
        }
        return all;
    }

    // ================= 1. Emby / Jellyfin 客户端 =================

    private static final String EMBY_AUTH_HEADER =
            "MediaBrowser Client=\"BestBox\", Device=\"AndroidTV\", DeviceId=\"bestbox-tv-01\", Version=\"3.2.0\"";

    public static void authenticateEmby(Mount m) throws Exception {
        String base = trimTrailingSlash(m.url);
        if (m.token != null && !m.token.isEmpty()) {
            if (m.userId == null || m.userId.isEmpty()) {
                Map<String, String> h = embyHeaders(m.token);
                String usersJson = httpRequest("GET", base + "/Users", h, null);
                JSONArray users = new JSONArray(usersJson);
                if (users.length() > 0) m.userId = users.getJSONObject(0).optString("Id", "");
            }
            if (!m.userId.isEmpty()) return;
        }
        JSONObject body = new JSONObject();
        body.put("Username", m.username);
        body.put("Pw", m.password);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json; charset=utf-8");
        h.put("X-Emby-Authorization", EMBY_AUTH_HEADER);
        String resp = httpRequest("POST", base + "/Users/AuthenticateByName", h, body.toString());
        JSONObject obj = new JSONObject(resp);
        m.token = obj.optString("AccessToken", "");
        JSONObject user = obj.optJSONObject("User");
        if (user != null) m.userId = user.optString("Id", "");
        if (m.token.isEmpty() || m.userId.isEmpty()) {
            throw new IOException("Emby 认证失败，请检查服务器地址、账号密码或 API Key");
        }
    }

    private static List<Catalog.Item> scanEmby(Store store, Mount m, SyncCallback cb) throws Exception {
        authenticateEmby(m);
        addOrUpdateMount(store, m);
        String base = trimTrailingSlash(m.url);
        String uid = URLEncoder.encode(m.userId, "UTF-8");
        List<Catalog.Item> all = new ArrayList<>();

        // 优先拉取 Emby 服务端「继续观看」（/Users/{id}/Items/Resume）
        try {
            String resumeUrl = base + "/Users/" + uid + "/Items/Resume?Recursive=true&Limit=16"
                    + "&Fields=Overview,MediaSources,ProductionYear,CommunityRating,BackdropImageTags,UserData";
            String rJson = httpRequest("GET", resumeUrl, embyHeaders(m.token), null);
            List<Catalog.Item> resumed = parseEmbyItems(rJson, m, "继续观看");
            for (Catalog.Item it : resumed) MediaScraper.applyOverride(store, it);
            if (!resumed.isEmpty()) store.cache(RESUME_KEY, resumed);
        } catch (Exception ignored) {}

        // 优先拉取 Emby 服务端建好的原生媒体库分类（/Users/{id}/Views，如电视剧追更|新剧、电影、动漫等）
        try {
            String viewsJson = httpRequest("GET", base + "/Users/" + uid + "/Views", embyHeaders(m.token), null);
            JSONArray views = new JSONObject(viewsJson).optJSONArray("Items");
            if (views != null && views.length() > 0) {
                JSONArray savedViews = new JSONArray();
                Set<String> seenIds = new HashSet<>();
                for (int i = 0; i < views.length(); i++) {
                    JSONObject v = views.optJSONObject(i);
                    if (v == null) continue;
                    String vid = v.optString("Id", "");
                    String vName = v.optString("Name", "").trim();
                    String colType = v.optString("CollectionType", "").toLowerCase(Locale.ROOT);
                    if (vid.isEmpty() || vName.isEmpty()) continue;
                    if ("music".equals(colType) || "books".equals(colType) || "livetv".equals(colType)
                            || "playlists".equals(colType) || "photos".equals(colType)) continue;
                    try {
                        savedViews.put(new JSONObject()
                                .put("id", vid)
                                .put("name", vName)
                                .put("mountId", m.id)
                                .put("cover", base + "/Items/" + vid + "/Images/Primary?maxWidth=960&quality=95&api_key=" + m.token));
                    } catch (Exception ignored) {}
                    if (cb != null) cb.onProgress("正在扫描 Emby「" + vName + "」…");
                    String url = base + "/Users/" + uid + "/Items?ParentId=" + URLEncoder.encode(vid, "UTF-8")
                            + "&Recursive=true&IncludeItemTypes=Movie,Series"
                            + "&Fields=Overview,MediaSources,ProductionYear,CommunityRating,Genres,Path,BackdropImageTags,UserData"
                            + "&SortBy=DateCreated&SortOrder=Descending&Limit=200";
                    try {
                        String json = httpRequest("GET", url, embyHeaders(m.token), null);
                        List<Catalog.Item> viewItems = parseEmbyItems(json, m, vName);
                        for (Catalog.Item it : viewItems) {
                            if (seenIds.add(it.vodId)) all.add(it);
                        }
                    } catch (Exception ignored) {}
                }
                if (savedViews.length() > 0) store.put(VIEWS_KEY, savedViews);
                if (!all.isEmpty()) return all;
            }
        } catch (Exception ignored) {}

        // 兜底：若 /Views 不可用则全局扫描
        String url = base + "/Users/" + uid
                + "/Items?Recursive=true&IncludeItemTypes=Movie,Series"
                + "&Fields=Overview,MediaSources,ProductionYear,CommunityRating,Genres,Path,BackdropImageTags"
                + "&SortBy=DateCreated&SortOrder=Descending&Limit=300";
        String json = httpRequest("GET", url, embyHeaders(m.token), null);
        return parseEmbyItems(json, m, "");
    }

    static List<Catalog.Item> parseEmbyItems(String json, Mount m) throws JSONException {
        return parseEmbyItems(json, m, "");
    }

    static List<Catalog.Item> parseEmbyItems(String json, Mount m, String viewCategory) throws JSONException {
        List<Catalog.Item> out = new ArrayList<>();
        String base = trimTrailingSlash(m.url);
        JSONArray arr = new JSONObject(json).optJSONArray("Items");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            String id = obj.optString("Id", "");
            String name = obj.optString("Name", "");
            String itemType = obj.optString("Type", "Movie");
            if (id.isEmpty() || name.isEmpty()) continue;

            Catalog.Item item = new Catalog.Item();
            boolean isEpisode = "Episode".equalsIgnoreCase(itemType);
            String seriesName = obj.optString("SeriesName", "");
            int sNum = obj.optInt("ParentIndexNumber", 0);
            int eNum = obj.optInt("IndexNumber", 0);
            item.title = (isEpisode && !seriesName.isEmpty()) ? seriesName : name;
            item.vodId = isEpisode && !obj.optString("SeriesId", "").isEmpty() ? obj.optString("SeriesId") : id;
            item.seriesId = item.vodId;
            item.source = "emby:" + m.id;
            item.sourceName = m.name;
            item.year = obj.optInt("ProductionYear", 0) > 0 ? String.valueOf(obj.optInt("ProductionYear")) : "";
            double rating = obj.optDouble("CommunityRating", 0);
            if (rating > 0.1) item.rating = String.format(Locale.US, "%.1f", rating);
            item.summary = obj.optString("Overview", "");
            item.category = (viewCategory != null && !viewCategory.isEmpty())
                    ? viewCategory
                    : (("Series".equalsIgnoreCase(itemType) || isEpisode) ? "电视剧" : "电影");
            item.group = ("Series".equalsIgnoreCase(itemType) || isEpisode) ? "series" : "movie";

            JSONObject userData = obj.optJSONObject("UserData");
            if (userData != null) {
                long ticks = userData.optLong("PlaybackPositionTicks", 0L);
                if (ticks > 0) item.resumeMs = ticks / 10000L;
            }

            if (isEpisode && !obj.optString("SeriesId", "").isEmpty()) {
                String sid = obj.optString("SeriesId");
                item.poster = base + "/Items/" + sid + "/Images/Primary?maxHeight=900&quality=95&api_key=" + m.token;
                // 优先取剧集横屏剧照/单集 16:9 高清缩略图，绝不用竖版海报强行横拉
                JSONArray pbt = obj.optJSONArray("ParentBackdropImageTags");
                if (pbt != null && pbt.length() > 0) {
                    item.backdrop = base + "/Items/" + sid + "/Images/Backdrop/0?maxWidth=1920&quality=96&api_key=" + m.token;
                } else {
                    item.backdrop = base + "/Items/" + id + "/Images/Primary?maxWidth=1080&quality=95&api_key=" + m.token;
                }
            } else {
                item.poster = base + "/Items/" + id + "/Images/Primary?maxHeight=900&quality=95&api_key=" + m.token;
                JSONArray backdrops = obj.optJSONArray("BackdropImageTags");
                if (backdrops != null && backdrops.length() > 0) {
                    item.backdrop = base + "/Items/" + id + "/Images/Backdrop/0?maxWidth=1920&quality=96&api_key=" + m.token;
                }
                JSONObject imgTags = obj.optJSONObject("ImageTags");
                if (imgTags != null && !imgTags.optString("Logo", "").isEmpty()) {
                    item.logo = base + "/Items/" + id + "/Images/Logo?maxWidth=960&quality=96&api_key=" + m.token;
                }
            }

            String tech = extractEmbyTechTags(obj);
            if ("Movie".equalsIgnoreCase(itemType) || isEpisode) {
                item.url = buildEmbyDirectStreamUrl(base, id, obj, m.token);
                item.headers.put("X-Emby-Token", m.token);
                extractEmbySubtitles(base, id, obj, m.token, item.subtitles);
            }
            if (isEpisode && sNum > 0 && eNum > 0) {
                item.remarks = "S" + sNum + ", E" + eNum + (tech.isEmpty() ? "" : (" · " + tech));
            } else {
                item.remarks = tech.isEmpty() ? m.name : tech;
            }
            out.add(item);
        }
        return out;
    }

    /** 构造带容器后缀与 MediaSourceId 的 Emby 原画直连地址，确保服务端返回完整 Content-Length 与 HTTP Range 支持精准快进不回跳。 */
    private static String buildEmbyDirectStreamUrl(String base, String itemId, JSONObject obj, String token) {
        String container = "";
        String msId = "";
        JSONArray sources = obj.optJSONArray("MediaSources");
        if (sources != null && sources.length() > 0) {
            JSONObject ms = sources.optJSONObject(0);
            if (ms != null) {
                container = ms.optString("Container", "").trim();
                int comma = container.indexOf(',');
                if (comma > 0) container = container.substring(0, comma).trim();
                msId = ms.optString("Id", "").trim();
            }
        }
        String suffix = (!container.isEmpty() && container.matches("[a-zA-Z0-9]{2,6}")) ? ("." + container) : "";
        StringBuilder sb = new StringBuilder(base).append("/Videos/").append(itemId).append("/stream").append(suffix)
                .append("?Static=true");
        if (!msId.isEmpty()) sb.append("&MediaSourceId=").append(msId);
        sb.append("&api_key=").append(token);
        return sb.toString();
    }

    /** 拉取 Emby 剧集的全部季/集原画直连地址。 */
    public static List<Catalog.Item> loadEmbyEpisodes(Store store, String mountId, Catalog.Item series) throws Exception {
        Mount m = findMount(store, mountId);
        if (m == null) throw new IOException("未找到对应的 Emby 媒体库配置");
        authenticateEmby(m);
        String base = trimTrailingSlash(m.url);
        String url = base + "/Shows/" + URLEncoder.encode(series.vodId, "UTF-8")
                + "/Episodes?UserId=" + URLEncoder.encode(m.userId, "UTF-8")
                + "&Fields=Overview,MediaSources&Limit=500";
        String json = httpRequest("GET", url, embyHeaders(m.token), null);
        JSONArray arr = new JSONObject(json).optJSONArray("Items");
        List<Catalog.Item> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject ep = arr.optJSONObject(i);
            if (ep == null) continue;
            String eid = ep.optString("Id", "");
            if (eid.isEmpty()) continue;
            int sNum = ep.optInt("ParentIndexNumber", 1);
            int eNum = ep.optInt("IndexNumber", i + 1);
            String epName = ep.optString("Name", "");
            String label = String.format(Locale.US, "S%02dE%02d", sNum, eNum) + (epName.isEmpty() ? "" : " " + epName);

            Catalog.Item item = new Catalog.Item();
            item.title = series.title + " · " + label;
            item.url = buildEmbyDirectStreamUrl(base, eid, ep, m.token);
            item.headers.put("X-Emby-Token", m.token);
            extractEmbySubtitles(base, eid, ep, m.token, item.subtitles);
            item.poster = base + "/Items/" + eid + "/Images/Primary?maxWidth=960&quality=95&api_key=" + m.token;
            item.backdrop = series.backdrop;
            item.summary = ep.optString("Overview", "");
            long ticks = ep.optLong("RunTimeTicks", 0L);
            String mins = ticks > 0 ? ((ticks / 600_000_000L) + " 分钟") : "";
            String tech = extractEmbyTechTags(ep);
            item.remarks = !mins.isEmpty() && !tech.isEmpty() ? (mins + " · " + tech) : (!mins.isEmpty() ? mins : tech);
            item.source = series.source;
            item.sourceName = series.sourceName;
            item.vodId = eid;
            item.seriesId = !series.seriesId.isEmpty() ? series.seriesId : series.vodId;
            item.group = "series";
            item.year = series.year;
            item.category = series.category;
            item.rating = series.rating;
            item.logo = series.logo;
            item.tmdbId = series.tmdbId;
            out.add(item);
        }
        return out;
    }

    /**
     * 仅提取 Emby 真正的外挂侧车文本字幕（IsExternal == true，最多 4 条），避免阻塞视频流。
     * 内封在 MKV/MP4 中的几十条多国语言字幕由 ExoPlayer 原生零开销直接解复用，绝不触发 Emby 服务端并发 FFmpeg 抽取！
     */
    private static void extractEmbySubtitles(String base, String itemId, JSONObject obj, String token, List<Catalog.SubtitleTrack> out) {
        JSONArray sources = obj.optJSONArray("MediaSources");
        if (sources == null || sources.length() == 0) return;
        JSONObject ms = sources.optJSONObject(0);
        if (ms == null) return;
        String msId = ms.optString("Id", itemId);
        JSONArray streams = ms.optJSONArray("MediaStreams");
        if (streams == null) return;
        for (int i = 0; i < streams.length() && out.size() < 4; i++) {
            JSONObject st = streams.optJSONObject(i);
            if (st == null || !"Subtitle".equalsIgnoreCase(st.optString("Type"))) continue;
            if (!st.optBoolean("IsExternal", false) || !st.optBoolean("IsTextSubtitleStream", false)) continue;
            int idx = st.optInt("Index", -1);
            if (idx < 0) continue;
            Catalog.SubtitleTrack tr = new Catalog.SubtitleTrack();
            tr.lang = st.optString("Language", "und");
            String dt = st.optString("DisplayTitle", st.optString("Title", ""));
            tr.label = dt.isEmpty() ? tr.lang : dt;
            tr.mime = "text/vtt";
            tr.url = base + "/Videos/" + itemId + "/" + msId + "/Subtitles/" + idx + "/Stream.vtt?api_key=" + token;
            out.add(tr);
        }
    }

    /** 拉取 Emby 服务端 10 部原生同类推荐影片（可直接点进播放）。 */
    public static List<Catalog.Item> loadEmbySimilar(Store store, String mountId, String itemId) {
        try {
            Mount m = findMount(store, mountId);
            if (m == null || itemId == null || itemId.isEmpty()) return Collections.emptyList();
            authenticateEmby(m);
            String base = trimTrailingSlash(m.url);
            String url = base + "/Items/" + URLEncoder.encode(itemId, "UTF-8")
                    + "/Similar?UserId=" + URLEncoder.encode(m.userId, "UTF-8")
                    + "&Limit=10&Fields=Overview,MediaSources,ProductionYear,CommunityRating,BackdropImageTags";
            String json = httpRequest("GET", url, embyHeaders(m.token), null);
            return parseEmbyItems(json, m, "同类推荐");
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    /** 在所有已挂载 Emby 服务器上执行实时服务端关键词搜索（独立于在线点播源）。 */
    public static List<Catalog.Item> searchEmby(Store store, String onlyMountId, String keyword) {
        List<Catalog.Item> out = new ArrayList<>();
        if (keyword == null || keyword.trim().isEmpty()) return out;
        String q = keyword.trim();
        for (Mount m : loadMounts(store)) {
            if (!TYPE_EMBY.equals(m.type)) continue;
            if (onlyMountId != null && !onlyMountId.isEmpty() && !onlyMountId.equals(m.id)) continue;
            try {
                authenticateEmby(m);
                String base = trimTrailingSlash(m.url);
                String url = base + "/Users/" + URLEncoder.encode(m.userId, "UTF-8")
                        + "/Items?Recursive=true&IncludeItemTypes=Movie,Series&SearchTerm="
                        + URLEncoder.encode(q, "UTF-8")
                        + "&Limit=40&Fields=Overview,MediaSources,ProductionYear,CommunityRating,BackdropImageTags";
                String json = httpRequest("GET", url, embyHeaders(m.token), null);
                out.addAll(parseEmbyItems(json, m, m.name));
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static String extractEmbyTechTags(JSONObject item) {
        JSONArray sources = item.optJSONArray("MediaSources");
        if (sources == null || sources.length() == 0) return "";
        JSONObject ms = sources.optJSONObject(0);
        if (ms == null) return "";
        JSONArray streams = ms.optJSONArray("MediaStreams");
        if (streams == null) return "";
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < streams.length(); i++) {
            JSONObject st = streams.optJSONObject(i);
            if (st == null) continue;
            String type = st.optString("Type", "");
            if ("Video".equalsIgnoreCase(type)) {
                int h = st.optInt("Height", 0);
                if (h >= 2000 && !tags.contains("4K")) tags.add("4K");
                else if (h >= 1000 && !tags.contains("1080P") && !tags.contains("4K")) tags.add("1080P");
                String vr = st.optString("VideoRange", "") + " " + st.optString("VideoRangeType", "") + " " + st.optString("DisplayTitle", "");
                String low = vr.toLowerCase(Locale.ROOT);
                if ((low.contains("dovi") || low.contains("dolby") || st.optInt("DvProfile", 0) > 0) && !tags.contains("Dolby Vision")) {
                    tags.add("Dolby Vision");
                } else if (low.contains("hdr10+") && !tags.contains("HDR10+")) {
                    tags.add("HDR10+");
                } else if (low.contains("hdr") && !tags.contains("HDR10") && !tags.contains("Dolby Vision")) {
                    tags.add("HDR10");
                }
                String codec = st.optString("Codec", "").toUpperCase(Locale.ROOT);
                if (("HEVC".equals(codec) || "H265".equals(codec)) && tags.size() < 3) tags.add("HEVC");
            } else if ("Audio".equalsIgnoreCase(type)) {
                String dt = st.optString("DisplayTitle", "").toLowerCase(Locale.ROOT);
                if (dt.contains("atmos") && !tags.contains("Atmos") && tags.size() < 3) tags.add("Atmos");
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(tags.get(i));
        }
        return sb.toString();
    }

    private static Map<String, String> embyHeaders(String token) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Emby-Authorization", EMBY_AUTH_HEADER);
        if (token != null && !token.isEmpty()) h.put("X-Emby-Token", token);
        return h;
    }

    // ================= 2. AList / OpenList 网盘挂载 =================

    private static final class RemoteFile {
        String name, url, parentFolder;
        Map<String, String> headers = new LinkedHashMap<>();
    }

    private static List<Catalog.Item> scanAlist(Store store, Mount m, SyncCallback cb) throws Exception {
        String base = trimTrailingSlash(m.url);
        String token = m.token;
        if ((token == null || token.isEmpty()) && !m.username.isEmpty()) {
            JSONObject loginBody = new JSONObject();
            loginBody.put("username", m.username);
            loginBody.put("password", m.password);
            Map<String, String> lh = new LinkedHashMap<>();
            lh.put("Content-Type", "application/json; charset=utf-8");
            String loginResp = httpRequest("POST", base + "/api/auth/login", lh, loginBody.toString());
            JSONObject lr = new JSONObject(loginResp);
            if (lr.optInt("code", -1) != 200) throw new IOException("AList 登录失败：" + lr.optString("message", "请检查账号密码"));
            JSONObject data = lr.optJSONObject("data");
            token = data != null ? data.optString("token", "") : "";
            m.token = token;
            addOrUpdateMount(store, m);
        }
        List<RemoteFile> files = new ArrayList<>();
        walkAlistDir(base, token, m.path, 0, files);
        return buildAndScrapeFiles(store, m, files, cb);
    }

    private static void walkAlistDir(String base, String token, String dir, int depth, List<RemoteFile> out) throws Exception {
        if (depth > 3 || out.size() >= 250) return;
        JSONObject body = new JSONObject();
        body.put("path", dir);
        body.put("password", "");
        body.put("page", 1);
        body.put("per_page", 100);
        body.put("refresh", false);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json; charset=utf-8");
        if (token != null && !token.isEmpty()) h.put("Authorization", token);
        String resp = httpRequest("POST", base + "/api/fs/list", h, body.toString());
        JSONObject obj = new JSONObject(resp);
        if (obj.optInt("code", -1) != 200) throw new IOException("AList 目录读取失败：" + obj.optString("message", dir));
        JSONObject data = obj.optJSONObject("data");
        JSONArray content = data != null ? data.optJSONArray("content") : null;
        if (content == null) return;
        String folderName = lastSegment(dir);
        for (int i = 0; i < content.length() && out.size() < 250; i++) {
            JSONObject entry = content.optJSONObject(i);
            if (entry == null) continue;
            String name = entry.optString("name", "");
            if (name.isEmpty()) continue;
            String childPath = ("/".equals(dir) ? "" : trimTrailingSlash(dir)) + "/" + name;
            if (entry.optBoolean("is_dir", false)) {
                walkAlistDir(base, token, childPath, depth + 1, out);
            } else if (MediaScraper.isVideoFile(name)) {
                RemoteFile rf = new RemoteFile();
                rf.name = name;
                rf.parentFolder = folderName;
                String sign = entry.optString("sign", "");
                rf.url = base + "/d" + encodePath(childPath) + (sign.isEmpty() ? "" : ("?sign=" + URLEncoder.encode(sign, "UTF-8")));
                if (token != null && !token.isEmpty()) rf.headers.put("Authorization", token);
                out.add(rf);
            }
        }
    }

    // ================= 3. WebDAV 网盘 / NAS 挂载 =================

    private static List<Catalog.Item> scanWebDav(Store store, Mount m, SyncCallback cb) throws Exception {
        String rootUrl = joinUrl(m.url, m.path);
        String authHeader = basicAuth(m.username, m.password);
        List<RemoteFile> files = new ArrayList<>();
        walkWebDavDir(rootUrl, authHeader, 0, files);
        return buildAndScrapeFiles(store, m, files, cb);
    }

    private static void walkWebDavDir(String dirUrl, String authHeader, int depth, List<RemoteFile> out) throws Exception {
        if (depth > 3 || out.size() >= 250) return;
        String normalizedDir = dirUrl.endsWith("/") ? dirUrl : (dirUrl + "/");
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Depth", "1");
        h.put("Content-Type", "application/xml; charset=utf-8");
        if (!authHeader.isEmpty()) h.put("Authorization", authHeader);
        String xml = httpRequest("PROPFIND", normalizedDir, h,
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:displayname/></d:prop></d:propfind>");
        List<WebDavEntry> entries = parseWebDavXml(xml, normalizedDir);
        String folderName = lastSegment(URI.create(normalizedDir).getPath());
        for (WebDavEntry e : entries) {
            if (out.size() >= 250) break;
            if (e.isDir) {
                walkWebDavDir(e.url, authHeader, depth + 1, out);
            } else if (MediaScraper.isVideoFile(e.name)) {
                RemoteFile rf = new RemoteFile();
                rf.name = e.name;
                rf.url = e.url;
                rf.parentFolder = folderName;
                if (!authHeader.isEmpty()) rf.headers.put("Authorization", authHeader);
                out.add(rf);
            }
        }
    }

    static final class WebDavEntry {
        String name, url;
        boolean isDir;
    }

    /** 轻量零依赖解析 WebDAV PROPFIND XML 响应。 */
    static List<WebDavEntry> parseWebDavXml(String xml, String baseDirUrl) {
        List<WebDavEntry> out = new ArrayList<>();
        if (xml == null || xml.isEmpty()) return out;
        URI baseUri;
        try { baseUri = URI.create(baseDirUrl); } catch (Exception e) { return out; }
        String basePath = trimTrailingSlash(baseUri.getRawPath());
        Pattern respPat = Pattern.compile("(?is)<(?:[a-z0-9_]+:)?response\\b[^>]*>(.*?)</(?:[a-z0-9_]+:)?response>");
        Pattern hrefPat = Pattern.compile("(?is)<(?:[a-z0-9_]+:)?href\\b[^>]*>(.*?)</(?:[a-z0-9_]+:)?href>");
        Pattern colPat = Pattern.compile("(?is)<(?:[a-z0-9_]+:)?collection\\b");
        Matcher rm = respPat.matcher(xml);
        while (rm.find()) {
            String block = rm.group(1);
            Matcher hm = hrefPat.matcher(block);
            if (!hm.find()) continue;
            String rawHref = hm.group(1).trim();
            if (rawHref.isEmpty()) continue;
            try {
                URI resolved = baseUri.resolve(rawHref);
                String p = trimTrailingSlash(resolved.getRawPath());
                if (p.equals(basePath)) continue; // 跳过当前目录自身
                WebDavEntry entry = new WebDavEntry();
                entry.url = resolved.toASCIIString();
                entry.isDir = colPat.matcher(block).find() || rawHref.endsWith("/");
                String decodedPath = URLDecoder.decode(trimTrailingSlash(resolved.getPath()), "UTF-8");
                entry.name = lastSegment(decodedPath);
                if (!entry.name.isEmpty()) out.add(entry);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 将扫描出的网盘/WebDAV 视频文件自动分组（电影单卡 / 剧集聚合分集）并调用 MediaScraper 刮削海报与元数据。 */
    private static List<Catalog.Item> buildAndScrapeFiles(Store store, Mount m, List<RemoteFile> files, SyncCallback cb) {
        LinkedHashMap<String, List<Catalog.Item>> seriesBuckets = new LinkedHashMap<>();
        LinkedHashMap<String, MediaScraper.ParsedMedia> seriesMeta = new LinkedHashMap<>();
        List<Catalog.Item> movies = new ArrayList<>();

        for (RemoteFile rf : files) {
            MediaScraper.ParsedMedia pm = MediaScraper.parseFilename(rf.name, rf.parentFolder);
            Catalog.Item ep = new Catalog.Item();
            ep.title = pm.isSeries ? (pm.cleanTitle + " · " + pm.episodeLabel()) : pm.cleanTitle;
            ep.url = rf.url;
            ep.headers.putAll(rf.headers);
            ep.source = "cloud:" + m.id;
            ep.sourceName = m.name;
            ep.year = pm.year;
            ep.remarks = pm.techBadgeLine().isEmpty() ? m.typeBadge() : pm.techBadgeLine();
            ep.category = pm.isSeries ? "网盘剧集" : "网盘电影";
            ep.vodId = pm.isSeries ? ("series:" + Catalog.titleKey(pm.cleanTitle)) : ("file:" + Math.abs(rf.url.hashCode()));
            ep.group = pm.isSeries ? "series" : "movie";

            if (pm.isSeries) {
                String key = Catalog.titleKey(pm.cleanTitle);
                if (!seriesBuckets.containsKey(key)) {
                    seriesBuckets.put(key, new ArrayList<>());
                    seriesMeta.put(key, pm);
                }
                seriesBuckets.get(key).add(ep);
            } else {
                movies.add(ep);
            }
        }

        List<Catalog.Item> result = new ArrayList<>();
        // 聚合并刮削剧集
        for (Map.Entry<String, List<Catalog.Item>> e : seriesBuckets.entrySet()) {
            List<Catalog.Item> eps = e.getValue();
            Collections.sort(eps, (a, b) -> a.title.compareToIgnoreCase(b.title));
            MediaScraper.ParsedMedia pm = seriesMeta.get(e.getKey());
            Catalog.Item card = Catalog.Item.from(eps.get(0).json());
            card.title = pm != null ? pm.cleanTitle : Catalog.seriesTitle(eps.get(0));
            card.url = ""; // 剧集卡片走详情页选集
            String tech = pm != null ? pm.techBadgeLine() : "";
            card.remarks = "共 " + eps.size() + " 集" + (tech.isEmpty() ? "" : (" · " + tech));
            if (cb != null) cb.onProgress("正在刮削「" + card.title + "」…");
            MediaScraper.enrichMetadata(store, card, pm);
            for (Catalog.Item ep : eps) ep.poster = card.poster;
            store.cache(SERIES_EP_PREFIX + card.vodId, eps);
            result.add(card);
        }
        // 刮削电影
        for (Catalog.Item movie : movies) {
            if (cb != null) cb.onProgress("正在刮削「" + movie.title + "」…");
            MediaScraper.ParsedMedia pm = MediaScraper.parseFilename(movie.title + ".mkv", null);
            pm.year = movie.year;
            MediaScraper.enrichMetadata(store, movie, pm);
            result.add(movie);
        }
        return result;
    }

    public static List<Catalog.Item> loadCloudEpisodes(Store store, Catalog.Item item) {
        if (item == null) return Collections.emptyList();
        if (!item.url.isEmpty()) return Collections.singletonList(item);
        return store.cached(SERIES_EP_PREFIX + item.vodId);
    }

    public static Mount findMount(Store store, String mountId) {
        for (Mount m : loadMounts(store)) {
            if (m.id.equals(mountId)) return m;
        }
        return null;
    }

    // ================= HTTP 工具（支持 GET / POST / PROPFIND） =================

    private static String httpRequest(String method, String url, Map<String, String> headers, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(true);
        try {
            conn.setRequestMethod(method);
        } catch (ProtocolException e) {
            // Android HttpURLConnection 对 WebDAV PROPFIND 需通过反射设置 method
            try {
                java.lang.reflect.Field f = HttpURLConnection.class.getDeclaredField("method");
                f.setAccessible(true);
                f.set(conn, method);
            } catch (Exception ex) {
                throw new IOException("当前系统不支持 " + method + " 请求", ex);
            }
        }
        conn.setRequestProperty("User-Agent", "BestBox/3.2.0 (Android TV)");
        if (headers != null) {
            for (Map.Entry<String, String> h : headers.entrySet()) {
                conn.setRequestProperty(h.getKey(), h.getValue());
            }
        }
        if (body != null) {
            conn.setDoOutput(true);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) { os.write(bytes); }
        }
        int code = conn.getResponseCode();
        InputStream in = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
        String text = readStream(in);
        if (code < 200 || code >= 400) {
            throw new IOException("HTTP " + code + (text.isEmpty() ? "" : (" " + text.substring(0, Math.min(120, text.length())))));
        }
        return text;
    }

    private static String readStream(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try (InputStream s = in) {
            while ((n = s.read(buf)) != -1) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String basicAuth(String user, String pass) {
        if ((user == null || user.isEmpty()) && (pass == null || pass.isEmpty())) return "";
        String raw = (user == null ? "" : user) + ":" + (pass == null ? "" : pass);
        return "Basic " + Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static String trimTrailingSlash(String s) {
        if (s == null) return "";
        String r = s.trim();
        while (r.length() > 1 && r.endsWith("/")) r = r.substring(0, r.length() - 1);
        return r;
    }

    private static String joinUrl(String base, String path) {
        String b = trimTrailingSlash(base);
        String p = (path == null || path.trim().isEmpty()) ? "/" : path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        return b + encodePath(p);
    }

    private static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (seg.isEmpty()) continue;
            try { sb.append('/').append(URLEncoder.encode(seg, "UTF-8").replace("+", "%20")); }
            catch (Exception e) { sb.append('/').append(seg); }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    private static String lastSegment(String path) {
        if (path == null) return "";
        String p = trimTrailingSlash(path);
        int idx = p.lastIndexOf('/');
        return idx >= 0 ? p.substring(idx + 1) : p;
    }
}
