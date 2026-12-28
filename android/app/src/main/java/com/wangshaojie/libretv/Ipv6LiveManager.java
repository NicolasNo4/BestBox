package com.wangshaojie.libretv;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/**
 * GitHub IPv6 高清直播源聚合、智能分类与启动自动测活去无效引擎。
 *
 * 覆盖五大高清分类（全部优先纯 IPv6 字面量与 IPv6 双栈高清流）：
 *   1. CCTV 央视（CCTV-1~17 / 5+ / 4K / 8K / CGTN / CHC）
 *   2. 各地卫视（各省高清卫视全覆盖）
 *   3. 地方频道（各省市高清地方电视台）
 *   4. 港澳台（凤凰 / TVB 翡翠明珠 / ViuTV / HOY / RTHK / 澳视 / 东森 / TVBS / 中天 / 民视 / 三立等）
 *   5. 国际高清（NHK / BBC / CNN / Bloomberg / DW / France24 / Al Jazeera / CNA / HBO / Discovery 等）
 *
 * 每次启动 App 时在后台自动：
 *   - 并发拉取 GitHub 活跃 IPv6 M3U 仓库（自动走 Raw / jsDelivr / gh-proxy 多镜像容错）；
 *   - 清洗去重、归并同一频道多条高清线路（IPv6 优先 + 延迟升序）；
 *   - 并发测活每个流地址：自动剔除超时 / 404 / 失效源，保留并补充最新有效源。
 */
public final class Ipv6LiveManager {
    public static final String CACHE_KEY = "ipv6-live-validated";
    public static final String STATS_KEY = "ipv6-live-stats";

    public static final String CAT_ALL = "全部高清";
    public static final String CAT_CCTV = "CCTV 央视";
    public static final String CAT_SATELLITE = "各地卫视";
    public static final String CAT_LOCAL = "地方频道";
    public static final String CAT_HK_MO_TW = "港澳台";
    public static final String CAT_INTL = "国际高清";

    public static final String[] CATEGORIES = {
            CAT_ALL, CAT_CCTV, CAT_SATELLITE, CAT_LOCAL, CAT_HK_MO_TW, CAT_INTL
    };

    static final class Feed {
        final String name;
        final String url;
        final String hintCategory; // null = auto classify
        Feed(String name, String url, String hintCategory) {
            this.name = name;
            this.url = url;
            this.hintCategory = hintCategory;
        }
    }

    /** 精选活跃 GitHub IPv6 高清直播源仓库清单 */
    static final Feed[] FEEDS = {
            new Feed("alantang IPv6", "https://raw.githubusercontent.com/alantang1977/iptv_api/main/output/live_ipv6.m3u", null),
            new Feed("Guovin IPv6", "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/ipv6/result.m3u", null),
            new Feed("suxuang IPv6", "https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv6.m3u", null),
            new Feed("fanmingming IPv6", "https://raw.githubusercontent.com/fanmingming/live/main/tv/m3u/ipv6.m3u", null),
            new Feed("Rivens7 IPv6", "https://raw.githubusercontent.com/Rivens7/Livelist/main/IPTV.m3u", null),
            new Feed("ChinaIPTV 香港", "https://raw.githubusercontent.com/hujingguang/ChinaIPTV/main/HongKong.m3u8", CAT_HK_MO_TW),
            new Feed("ChinaIPTV 台湾", "https://raw.githubusercontent.com/hujingguang/ChinaIPTV/main/TaiWan.m3u8", CAT_HK_MO_TW),
            new Feed("ChinaIPTV 澳门", "https://raw.githubusercontent.com/hujingguang/ChinaIPTV/main/Macao.m3u8", CAT_HK_MO_TW),
            new Feed("ChinaIPTV 国际", "https://raw.githubusercontent.com/hujingguang/ChinaIPTV/main/Global.m3u8", CAT_INTL),
            new Feed("iptv-org HK", "https://iptv-org.github.io/iptv/countries/hk.m3u", CAT_HK_MO_TW),
            new Feed("iptv-org TW", "https://iptv-org.github.io/iptv/countries/tw.m3u", CAT_HK_MO_TW),
            new Feed("iptv-org MO", "https://iptv-org.github.io/iptv/countries/mo.m3u", CAT_HK_MO_TW),
            new Feed("iptv-org 国际新闻", "https://iptv-org.github.io/iptv/categories/news.m3u", CAT_INTL)
    };

    public static final class SyncStats {
        public int validChannels;
        public int validRoutes;
        public int removedRoutes;
        public int addedChannels;
        public boolean ipv6NetworkOk = true;
        public long updatedAt;
        public String message = "";

        JSONObject json() {
            JSONObject j = new JSONObject();
            try {
                j.put("validChannels", validChannels)
                 .put("validRoutes", validRoutes)
                 .put("removedRoutes", removedRoutes)
                 .put("addedChannels", addedChannels)
                 .put("ipv6NetworkOk", ipv6NetworkOk)
                 .put("updatedAt", updatedAt)
                 .put("message", message);
            } catch (Exception ignored) {}
            return j;
        }

        public static SyncStats from(JSONObject j) {
            SyncStats s = new SyncStats();
            if (j == null) return s;
            s.validChannels = j.optInt("validChannels", 0);
            s.validRoutes = j.optInt("validRoutes", 0);
            s.removedRoutes = j.optInt("removedRoutes", 0);
            s.addedChannels = j.optInt("addedChannels", 0);
            s.ipv6NetworkOk = j.optBoolean("ipv6NetworkOk", true);
            s.updatedAt = j.optLong("updatedAt", 0L);
            s.message = j.optString("message", "");
            return s;
        }
    }

    public interface SyncListener {
        void onProgress(String text);
        void onUpdated(List<Catalog.Item> channels, SyncStats stats, boolean done);
    }

    private static final Pattern CCTV_NUM = Pattern.compile("(?i)cctv[-\\s]*(\\d{1,2})(\\+?)");
    private static final String[] SAT_PRIORITY = {
            "湖南卫视", "浙江卫视", "江苏卫视", "东方卫视", "北京卫视", "广东卫视", "深圳卫视", "山东卫视",
            "安徽卫视", "四川卫视", "天津卫视", "重庆卫视", "辽宁卫视", "黑龙江卫视", "河南卫视", "湖北卫视",
            "河北卫视", "东南卫视", "贵州卫视", "云南卫视", "江西卫视", "陕西卫视", "山西卫视", "广西卫视",
            "吉林卫视", "甘肃卫视", "内蒙古卫视", "宁夏卫视", "青海卫视", "新疆卫视", "西藏卫视", "海南卫视",
            "厦门卫视", "三沙卫视", "兵团卫视", "延边卫视", "大湾区卫视", "海峡卫视", "黄河卫视"
    };

    private static final String[] LOCAL_KEYWORDS = {
            "北京", "BRTV", "上海", "五星体育", "纪实人文", "东方影视", "都市频道", "新闻综合",
            "广东", "珠江", "岭南", "大湾区", "深圳", "广州", "佛山", "东莞", "珠海",
            "浙江", "钱江", "杭州", "宁波", "温州", "民生休闲",
            "江苏", "南京", "苏州", "无锡", "常州", "城市频道",
            "湖南", "经视", "金鹰", "潇湘", "长沙",
            "四川", "成都", "重庆", "山东", "齐鲁", "青岛", "济南",
            "河南", "郑州", "湖北", "武汉", "安徽", "合肥", "河北", "石家庄",
            "福建", "厦门", "福州", "江西", "南昌", "陕西", "西安", "山西", "太原",
            "辽宁", "沈阳", "大连", "吉林", "长春", "黑龙江", "哈尔滨",
            "广西", "南宁", "云南", "昆明", "贵州", "贵阳", "天津", "内蒙古", "新疆", "海南", "甘肃", "青海", "宁夏"
    };

    private static final String[] HK_MO_TW_KEYWORDS = {
            "凤凰", "鳳凰", "PHOENIX", "翡翠", "TVB", "明珠", "J2", "VIUTV", "HOY", "RTHK", "香港",
            "無線", "无线新闻", "无线星河", "有線", "有线", "NOW", "澳视", "澳視", "澳门", "澳門", "澳亚", "澳亞", "莲花", "蓮花",
            "东森", "東森", "中天", "民视", "民視", "三立", "TVBS", "纬来", "緯來", "公视", "公視",
            "华视", "華視", "台视", "台視", "中视", "中視", "年代", "非凡", "寰宇", "壹电视", "壹電視",
            "大爱", "大愛", "靖天", "龙华", "龍華", "博斯", "台湾", "台灣", "星空", "星卫", "星衛", "美亚", "天映"
    };

    private static final String[] INTL_KEYWORDS = {
            "NHK", "BBC", "CNN", "BLOOMBERG", "DW", "FRANCE 24", "FRANCE24", "EURONEWS", "AL JAZEERA", "ALJAZEERA",
            "CGTN", "CNA", "CHANNEL NEWS ASIA", "KBS", "ARIRANG", "DISCOVERY", "NAT GEO", "NATIONAL GEOGRAPHIC",
            "HBO", "FOX", "ESPN", "SKY NEWS", "CNBC", "ABC NEWS", "CBS NEWS", "NBC", "MSNBC", "RT ", "RT-",
            "WION", "TRT", "ARTE", "TV5", "MTV", "ANIMAL PLANET", "HISTORY", "SONY", "AXN", "EUROSPORT", "BEIN", "FASHION"
    };

    private static final String[] JUNK_KEYWORDS = {
            "更新时间", "公告", "说明", "测试", "购物", "商城", "广播", "RADIO", "FM ", "AM ", "标清", "360P", "480P",
            "维护", "失效", "二维码", "公众号", "微信", "赞助", "捐赠", "成人", "福利", "18+"
    };

    private Ipv6LiveManager() {}

    /** 构建 GitHub Raw 的多镜像地址，保障国内宽带高成功率拉取。 */
    public static List<String> mirrorsFor(String url) {
        List<String> out = new ArrayList<>();
        if (url == null || url.trim().isEmpty()) return out;
        String clean = url.trim();
        out.add(clean);
        if (clean.startsWith("https://raw.githubusercontent.com/")) {
            String rest = clean.substring("https://raw.githubusercontent.com/".length());
            String[] parts = rest.split("/", 4);
            if (parts.length == 4) {
                out.add("https://cdn.jsdelivr.net/gh/" + parts[0] + "/" + parts[1] + "@" + parts[2] + "/" + parts[3]);
                out.add("https://fastly.jsdelivr.net/gh/" + parts[0] + "/" + parts[1] + "@" + parts[2] + "/" + parts[3]);
            }
            out.add("https://gh-proxy.com/" + clean);
        } else if (clean.startsWith("https://iptv-org.github.io/")) {
            out.add("https://gh-proxy.com/" + clean);
        }
        return out;
    }

    /** 判断频道条目是否属于可收录的 IPv6 高清直播流（排除纯 IPv4 数字地址、垃圾条目和标清/广播）。 */
    public static boolean isEligible(Catalog.Item item) {
        if (item == null || item.url == null || item.url.isEmpty()) return false;
        String title = item.title == null ? "" : item.title.trim();
        if (title.isEmpty() || title.length() > 42) return false;
        String up = title.toUpperCase(Locale.ROOT);
        if (up.matches(".*202[0-9][-/.]\\d{1,2}[-/.]\\d{1,2}.*")) return false;
        for (String junk : JUNK_KEYWORDS) {
            if (up.contains(junk) || title.contains(junk)) return false;
        }
        // IPv6 专区只接收 IPv6 字面量地址或域名（双栈/CDN IPv6），排除纯 IPv4 数字直连
        if (Catalog.isIpv4Literal(item.url)) return false;
        return Catalog.httpUrl(item.url, null) != null;
    }

    /** 规范化频道名称，便于将不同仓库的同一频道自动合并为多线路备援。 */
    public static String canonicalName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        // 去掉常见括号标签与清晰度/运营商后缀
        s = s.replaceAll("\\[[^\\]]*\\]", "")
             .replaceAll("【[^】]*】", "")
             .replaceAll("「[^」]*」", "")
             .replaceAll("\\((?i)(hd|fhd|uhd|4k|1080p|720p|ipv6|v6|备用|高码|高清|超清|移动|联通|电信|画质)\\)", "")
             .replaceAll("(?i)\\s*(FHD|UHD|1080P|720P|IPv6|IPV6|V6|高清|超清|蓝光|高码|原画|备用\\d*|线路\\d*)$", "")
             .replaceAll("(?i)\\s+HD$", "")
             .trim();
        // 统一 CCTV 命名
        Matcher m = CCTV_NUM.matcher(s);
        if (m.find()) {
            String num = m.group(1);
            String plus = m.group(2);
            String label = cctvDisplayName(num + plus);
            if (label != null) return label;
            return "CCTV-" + num + plus;
        }
        if (s.toUpperCase(Locale.ROOT).contains("CCTV") && s.toUpperCase(Locale.ROOT).contains("4K")) return "CCTV-4K 超高清";
        if (s.toUpperCase(Locale.ROOT).contains("CCTV") && s.toUpperCase(Locale.ROOT).contains("8K")) return "CCTV-8K 超高清";
        // 统一常见卫视名
        if (s.endsWith("卫视台")) s = s.substring(0, s.length() - 1);
        if (s.equals("上海卫视") || s.equals("东方卫视高清")) s = "东方卫视";
        if (s.equals("福建东南卫视")) s = "东南卫视";
        if (s.equals("内蒙卫视")) s = "内蒙古卫视";
        if (s.equals("凤凰卫视中文台") || s.equals("凤凰中文台")) s = "凤凰中文";
        if (s.equals("凤凰卫视资讯台") || s.equals("凤凰资讯台")) s = "凤凰资讯";
        if (s.equals("凤凰卫视香港台") || s.equals("凤凰香港台")) s = "凤凰香港";
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String cctvDisplayName(String code) {
        switch (code) {
            case "1": return "CCTV-1 综合";
            case "2": return "CCTV-2 财经";
            case "3": return "CCTV-3 综艺";
            case "4": return "CCTV-4 中文国际";
            case "5": return "CCTV-5 体育";
            case "5+": return "CCTV-5+ 体育赛事";
            case "6": return "CCTV-6 电影";
            case "7": return "CCTV-7 国防军事";
            case "8": return "CCTV-8 电视剧";
            case "9": return "CCTV-9 纪录";
            case "10": return "CCTV-10 科教";
            case "11": return "CCTV-11 戏曲";
            case "12": return "CCTV-12 社会与法";
            case "13": return "CCTV-13 新闻";
            case "14": return "CCTV-14 少儿";
            case "15": return "CCTV-15 音乐";
            case "16": return "CCTV-16 奥林匹克";
            case "17": return "CCTV-17 农业农村";
            default: return null;
        }
    }

    /** 将频道自动归入五大高清分类之一；不匹配或低质量返回 null。 */
    public static String classify(String title, String rawGroup, String hintCategory) {
        String t = title == null ? "" : title.trim();
        String g = rawGroup == null ? "" : rawGroup.trim();
        String upT = t.toUpperCase(Locale.ROOT);
        String upG = g.toUpperCase(Locale.ROOT);

        // 1. CCTV 央视
        if (upT.contains("CCTV") || upT.startsWith("CHC") || upT.contains("风云剧场") || upT.contains("第一剧场")
                || upT.contains("怀旧剧场") || upT.contains("国防军事") || upT.contains("央视")
                || (upT.startsWith("CGTN") && !CAT_INTL.equals(hintCategory))) {
            return CAT_CCTV;
        }
        // 2. 港澳台（优先于卫视判断，避免凤凰卫视/香港卫视/澳亚卫视误落国内卫视）
        for (String kw : HK_MO_TW_KEYWORDS) {
            if (upT.contains(kw) || t.contains(kw)) return CAT_HK_MO_TW;
        }
        if (g.contains("港澳台") || g.contains("港·澳·台") || g.contains("香港") || g.contains("台湾") || g.contains("澳门")
                || CAT_HK_MO_TW.equals(hintCategory)) {
            return CAT_HK_MO_TW;
        }
        // 3. 各地卫视
        if (t.contains("卫视") || g.contains("卫视")) {
            return CAT_SATELLITE;
        }
        // 4. 国际高清
        for (String kw : INTL_KEYWORDS) {
            if (upT.contains(kw) || t.contains(kw)) return CAT_INTL;
        }
        if (g.contains("国际") || g.contains("海外") || g.contains("欧美") || upG.contains("NEWS")
                || CAT_INTL.equals(hintCategory)) {
            // 国际源只筛选主流知名国际台或明确高清频道，避免塞入几百个冷门小台
            if (CAT_INTL.equals(hintCategory) && !isWellKnownInternational(upT)) return null;
            return CAT_INTL;
        }
        // 5. 国内地方台
        if (g.contains("地方") || g.contains("省") || g.contains("市") || g.contains("频道")) {
            for (String kw : LOCAL_KEYWORDS) {
                if (upT.contains(kw) || t.contains(kw) || g.contains(kw)) return CAT_LOCAL;
            }
        }
        for (String kw : LOCAL_KEYWORDS) {
            if (upT.contains(kw) || t.contains(kw)) return CAT_LOCAL;
        }
        return null;
    }

    private static boolean isWellKnownInternational(String upTitle) {
        for (String kw : INTL_KEYWORDS) {
            if (upTitle.contains(kw)) return true;
        }
        return false;
    }

    /** 启动或手动触发：后台并发拉取 GitHub IPv6 源 + 测活去无效 + 合并多线路 + 持久化。 */
    public static void syncAndPrune(Store store, AtomicBoolean cancelled, SyncListener listener) {
        if (store == null) return;
        List<Catalog.Item> previous = store.cached(CACHE_KEY);
        Set<String> prevNames = new HashSet<>();
        for (Catalog.Item it : previous) prevNames.add(Catalog.titleKey(it.title));

        notifyProgress(listener, "正在同步 GitHub IPv6 高清直播源…");

        // 阶段 1：并发拉取所有 GitHub 仓库
        ExecutorService fetchPool = Executors.newFixedThreadPool(6);
        List<Future<List<Catalog.Item>>> futures = new ArrayList<>();
        for (Feed feed : FEEDS) {
            futures.add(fetchPool.submit(() -> fetchFeed(feed, cancelled)));
        }

        // 按「分类 + 规范名」归并候选线路
        final Map<String, ChannelBucket> buckets = new LinkedHashMap<>();
        int feedsOk = 0;
        for (int i = 0; i < futures.size(); i++) {
            if (cancelled != null && cancelled.get()) break;
            try {
                List<Catalog.Item> list = futures.get(i).get(16, TimeUnit.SECONDS);
                if (list != null && !list.isEmpty()) {
                    feedsOk++;
                    Feed feed = FEEDS[i];
                    for (Catalog.Item raw : list) {
                        if (!isEligible(raw)) continue;
                        String canon = canonicalName(raw.title);
                        if (canon.isEmpty()) continue;
                        String cat = classify(canon, raw.group, feed.hintCategory);
                        if (cat == null) continue;
                        String key = cat + "|" + Catalog.titleKey(canon);
                        ChannelBucket b = buckets.get(key);
                        if (b == null) {
                            b = new ChannelBucket(canon, cat, feed.name);
                            buckets.put(key, b);
                        }
                        b.addCandidate(raw.url, raw.headers);
                    }
                }
            } catch (Exception ignored) {}
        }
        fetchPool.shutdownNow();

        if (cancelled != null && cancelled.get()) return;
        if (buckets.isEmpty()) {
            SyncStats st = SyncStats.from(store.object(STATS_KEY));
            st.message = previous.isEmpty() ? "暂未拉取到 GitHub IPv6 源，请检查网络" : "网络波动，继续使用上次已验证的 " + previous.size() + " 个频道";
            if (listener != null) listener.onUpdated(previous, st, true);
            return;
        }

        // 对候选频道排序并限制最大单台测活线路数（每台最多 5 条，IPv6 字面量排最前）
        List<ChannelBucket> ordered = sortBuckets(new ArrayList<>(buckets.values()));
        // 限制国际与地方台总量，保证启动测活 10~20 秒内完成、体验丝滑
        ordered = capBuckets(ordered);

        // 若本地尚无缓存，先推送一版未测活预览，让界面秒开有内容
        if (previous.isEmpty()) {
            List<Catalog.Item> preview = buildItemsFromBuckets(ordered, false);
            SyncStats preStats = new SyncStats();
            preStats.validChannels = preview.size();
            preStats.message = "已从 " + feedsOk + " 个 GitHub 仓库拉取 " + preview.size() + " 台，正在测活剔除失效源…";
            if (listener != null) listener.onUpdated(preview, preStats, false);
        } else {
            notifyProgress(listener, "已拉取 " + ordered.size() + " 台，正在自动测活剔除无效源…");
        }

        // 阶段 2：并发测活每个候选 URL（快速 HTTP/HLS 连通校验，IPv6 原生直连）
        final List<RouteCandidate> allRoutes = new ArrayList<>();
        for (ChannelBucket b : ordered) {
            allRoutes.addAll(b.routes);
        }

        final AtomicInteger checked = new AtomicInteger();
        final AtomicInteger okV6Literal = new AtomicInteger();
        final AtomicInteger triedV6Literal = new AtomicInteger();
        final AtomicInteger removed = new AtomicInteger();
        final JSONObject health = store.object("channel-health");
        ExecutorService probePool = Executors.newFixedThreadPool(10);
        CountDownLatch latch = new CountDownLatch(allRoutes.size());

        for (RouteCandidate rc : allRoutes) {
            probePool.execute(() -> {
                try {
                    if (cancelled != null && cancelled.get()) return;
                    if (rc.ipv6Literal) triedV6Literal.incrementAndGet();
                    long t0 = System.nanoTime();
                    boolean alive = probeStream(rc.url, rc.headers, cancelled);
                    long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
                    rc.probed = true;
                    rc.alive = alive;
                    rc.latencyMs = ms;
                    if (alive) {
                        if (rc.ipv6Literal) okV6Literal.incrementAndGet();
                        if (!rc.ipv6Literal) rc.hasIpv6Dns = hasAaaaRecord(rc.url);
                        synchronized (health) {
                            try {
                                health.put(rc.url, new JSONObject().put("ok", true).put("millis", ms).put("time", System.currentTimeMillis()));
                            } catch (Exception ignored) {}
                        }
                    } else {
                        removed.incrementAndGet();
                        synchronized (health) {
                            try {
                                health.put(rc.url, new JSONObject().put("ok", false).put("millis", ms).put("time", System.currentTimeMillis()));
                            } catch (Exception ignored) {}
                        }
                    }
                    int done = checked.incrementAndGet();
                    if (done % 25 == 0 || done == allRoutes.size()) {
                        notifyProgress(listener, "自动测活中 " + done + "/" + allRoutes.size() + " · 已剔除 " + removed.get() + " 条失效源");
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        try { latch.await(35, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        probePool.shutdownNow();
        if (cancelled != null && cancelled.get()) return;

        // 判断当前设备网络是否具备公网 IPv6 出口
        boolean ipv6NetworkReachable = triedV6Literal.get() == 0 || okV6Literal.get() > 0;
        List<Catalog.Item> validated = buildItemsFromBuckets(ordered, true);

        // 如果设备当前无 IPv6 出口（例如纯 IPv4 测试网络）且有效频道极少，保留精选列表并提示用户开启路由器 IPv6
        SyncStats stats = new SyncStats();
        stats.updatedAt = System.currentTimeMillis();
        stats.ipv6NetworkOk = ipv6NetworkReachable;
        stats.removedRoutes = removed.get();

        if (!ipv6NetworkReachable && validated.size() < 12) {
            // 仍保留测活通过的双栈台 + 精选 IPv6 清单作为兜底展示
            Set<String> existingKeys = new HashSet<>();
            for (Catalog.Item it : validated) existingKeys.add(it.group + "|" + Catalog.titleKey(it.title));
            for (Catalog.Item fallback : buildItemsFromBuckets(ordered, false)) {
                if (existingKeys.add(fallback.group + "|" + Catalog.titleKey(fallback.title))) {
                    validated.add(fallback);
                }
            }
            stats.validChannels = validated.size();
            stats.validRoutes = countRoutes(validated);
            stats.message = "已同步 " + validated.size() + " 台（当前网络暂未检测到 IPv6 出口，双栈高清台可直接播放）";
        } else {
            int added = 0;
            for (Catalog.Item it : validated) {
                if (!prevNames.contains(Catalog.titleKey(it.title))) added++;
            }
            stats.validChannels = validated.size();
            stats.validRoutes = countRoutes(validated);
            stats.addedChannels = added;
            stats.message = "已自动更新 · 有效 " + stats.validChannels + " 台（" + stats.validRoutes
                    + " 条高清线路）· 已移除 " + stats.removedRoutes + " 条失效源"
                    + (added > 0 && !previous.isEmpty() ? (" · 新增 " + added + " 台") : "");
        }

        store.putObject("channel-health", health);
        store.cache(CACHE_KEY, validated);
        store.putObject(STATS_KEY, stats.json());
        if (listener != null) listener.onUpdated(validated, stats, true);
    }

    /** 常规直播 M3U 订阅列表自动测活：移除失效频道，仅保留有效频道。 */
    public static List<Catalog.Item> pruneRegularLive(Store store, List<Catalog.Item> raw, AtomicBoolean cancelled) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        // 限制单次后台自动测活最多 120 条，避免阻塞
        List<Catalog.Item> sample = raw.size() > 120 ? raw.subList(0, 120) : raw;
        final List<Catalog.Item> valid = Collections.synchronizedList(new ArrayList<>());
        final JSONObject health = store.object("channel-health");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch latch = new CountDownLatch(sample.size());
        for (Catalog.Item item : sample) {
            pool.execute(() -> {
                try {
                    if (cancelled != null && cancelled.get()) return;
                    long t0 = System.nanoTime();
                    boolean ok = probeStream(item.url, item.headers, cancelled);
                    long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
                    synchronized (health) {
                        try { health.put(item.url, new JSONObject().put("ok", ok).put("millis", ms).put("time", System.currentTimeMillis())); } catch (Exception ignored) {}
                    }
                    if (ok) valid.add(item);
                } finally {
                    latch.countDown();
                }
            });
        }
        try { latch.await(22, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        pool.shutdownNow();
        store.putObject("channel-health", health);
        // 保留顺序
        Set<String> okUrls = new HashSet<>();
        for (Catalog.Item it : valid) okUrls.add(it.url);
        List<Catalog.Item> ordered = new ArrayList<>();
        for (Catalog.Item it : sample) if (okUrls.contains(it.url)) ordered.add(it);
        return ordered;
    }

    private static List<Catalog.Item> fetchFeed(Feed feed, AtomicBoolean cancelled) {
        for (String url : mirrorsFor(feed.url)) {
            if (cancelled != null && cancelled.get()) return Collections.emptyList();
            try {
                String body = Net.get(url);
                List<Catalog.Item> parsed = Catalog.m3u(body, url);
                if (!parsed.isEmpty()) return parsed;
            } catch (Exception ignored) {}
        }
        return Collections.emptyList();
    }

    /** 轻量快速流媒体测活：3.5 秒超时，校验 HTTP 200 及合法 HLS/音视频流头。 */
    private static boolean probeStream(String address, Map<String, String> headers, AtomicBoolean cancelled) {
        String current = address;
        for (int hop = 0; hop < 4; hop++) {
            if (cancelled != null && cancelled.get()) return false;
            HttpURLConnection c = null;
            try {
                URL url = new URL(current);
                c = Net.open(url, headers == null ? Collections.emptyMap() : headers, Net.BROWSER_UA, 3500, 4000);
                c.setRequestProperty("Range", "bytes=0-4095");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return false;
                    current = new URL(url, loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) return false;
                String ct = c.getContentType() == null ? "" : c.getContentType().toLowerCase(Locale.ROOT);
                if (ct.contains("text/html")) return false;
                byte[] buf = new byte[512];
                int n;
                try (InputStream in = c.getInputStream()) {
                    n = in.read(buf);
                }
                if (n < 8) return false;
                String head = new String(buf, 0, n, StandardCharsets.UTF_8).trim();
                if (head.startsWith("<!") || head.toLowerCase(Locale.ROOT).startsWith("<html")) return false;
                if (head.startsWith("#EXTM3U")) return true;
                boolean mediaMagic = (buf[0] & 0xFF) == 0x47
                        || (buf[0] == 'F' && buf[1] == 'L' && buf[2] == 'V')
                        || (n >= 8 && buf[4] == 'f' && buf[5] == 't' && buf[6] == 'y' && buf[7] == 'p');
                return mediaMagic || ct.contains("mpegurl") || ct.startsWith("video/") || ct.contains("octet-stream") || ct.contains("mp2t");
            } catch (Exception e) {
                return false;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return false;
    }

    private static boolean hasAaaaRecord(String url) {
        try {
            String host = Net.hostOf(url);
            if (host == null) return false;
            for (InetAddress addr : InetAddress.getAllByName(host)) {
                if (addr instanceof Inet6Address) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static List<Catalog.Item> buildItemsFromBuckets(List<ChannelBucket> buckets, boolean onlyAlive) {
        List<Catalog.Item> out = new ArrayList<>();
        for (ChannelBucket b : buckets) {
            List<RouteCandidate> picked = new ArrayList<>();
            for (RouteCandidate r : b.routes) {
                if (!onlyAlive || r.alive) picked.add(r);
            }
            if (picked.isEmpty()) continue;
            // IPv6 字面量最优先，其次按延迟升序
            Collections.sort(picked, (a, c) -> {
                if (a.ipv6Literal != c.ipv6Literal) return a.ipv6Literal ? -1 : 1;
                if (a.hasIpv6Dns != c.hasIpv6Dns) return a.hasIpv6Dns ? -1 : 1;
                return Long.compare(a.latencyMs, c.latencyMs);
            });
            RouteCandidate best = picked.get(0);
            Catalog.Item item = new Catalog.Item();
            item.title = b.title;
            item.group = b.category;
            item.url = best.url;
            item.live = true;
            item.ipv6 = best.ipv6Literal || best.hasIpv6Dns;
            item.sourceName = "GitHub IPv6 高清";
            item.source = CACHE_KEY;
            item.headers.putAll(best.headers);
            for (int i = 1; i < picked.size() && i < 6; i++) {
                item.backupUrls.add(picked.get(i).url);
            }
            out.add(item);
        }
        return out;
    }

    private static List<ChannelBucket> sortBuckets(List<ChannelBucket> list) {
        Collections.sort(list, (a, b) -> {
            int ca = categoryOrder(a.category), cb = categoryOrder(b.category);
            if (ca != cb) return Integer.compare(ca, cb);
            int ra = channelRank(a.category, a.title), rb = channelRank(b.category, b.title);
            if (ra != rb) return Integer.compare(ra, rb);
            // 纯 IPv6 线路多的排前面
            int va = a.ipv6Count(), vb = b.ipv6Count();
            if (va != vb) return Integer.compare(vb, va);
            return a.title.compareToIgnoreCase(b.title);
        });
        return list;
    }

    private static List<ChannelBucket> capBuckets(List<ChannelBucket> sorted) {
        Map<String, Integer> limits = new HashMap<>();
        limits.put(CAT_CCTV, 45);
        limits.put(CAT_SATELLITE, 50);
        limits.put(CAT_LOCAL, 70);
        limits.put(CAT_HK_MO_TW, 55);
        limits.put(CAT_INTL, 45);
        Map<String, Integer> counts = new HashMap<>();
        List<ChannelBucket> out = new ArrayList<>();
        for (ChannelBucket b : sorted) {
            int c = counts.containsKey(b.category) ? counts.get(b.category) : 0;
            int max = limits.containsKey(b.category) ? limits.get(b.category) : 40;
            if (c < max) {
                counts.put(b.category, c + 1);
                out.add(b);
            }
        }
        return out;
    }

    private static int categoryOrder(String cat) {
        if (CAT_CCTV.equals(cat)) return 0;
        if (CAT_SATELLITE.equals(cat)) return 1;
        if (CAT_LOCAL.equals(cat)) return 2;
        if (CAT_HK_MO_TW.equals(cat)) return 3;
        if (CAT_INTL.equals(cat)) return 4;
        return 5;
    }

    private static int channelRank(String cat, String title) {
        if (CAT_CCTV.equals(cat)) {
            Matcher m = CCTV_NUM.matcher(title);
            if (m.find()) {
                int n = Integer.parseInt(m.group(1));
                return n * 10 + (m.group(2).isEmpty() ? 0 : 5);
            }
            if (title.contains("4K")) return 180;
            if (title.contains("8K")) return 185;
            if (title.startsWith("CGTN")) return 200;
            if (title.startsWith("CHC")) return 220;
            return 300;
        }
        if (CAT_SATELLITE.equals(cat)) {
            for (int i = 0; i < SAT_PRIORITY.length; i++) {
                if (title.contains(SAT_PRIORITY[i])) return i;
            }
            return 100;
        }
        return 50;
    }

    private static int countRoutes(List<Catalog.Item> items) {
        int total = 0;
        for (Catalog.Item it : items) total += it.allUrls().size();
        return total;
    }

    private static void notifyProgress(SyncListener listener, String msg) {
        if (listener != null) listener.onProgress(msg);
    }

    private static final class RouteCandidate {
        final String url;
        final Map<String, String> headers;
        final boolean ipv6Literal;
        boolean hasIpv6Dns;
        boolean probed;
        boolean alive;
        long latencyMs = 9999L;

        RouteCandidate(String url, Map<String, String> headers) {
            this.url = url;
            this.headers = headers == null ? Collections.emptyMap() : new LinkedHashMap<>(headers);
            this.ipv6Literal = Catalog.isIpv6Literal(url);
        }
    }

    private static final class ChannelBucket {
        final String title, category, sourceName;
        final List<RouteCandidate> routes = new ArrayList<>();
        final Set<String> seen = new HashSet<>();

        ChannelBucket(String title, String category, String sourceName) {
            this.title = title;
            this.category = category;
            this.sourceName = sourceName;
        }

        void addCandidate(String url, Map<String, String> headers) {
            if (!seen.add(url)) return;
            RouteCandidate rc = new RouteCandidate(url, headers);
            // 纯 IPv6 字面量插前面，每台最多保留 5 条候选
            if (rc.ipv6Literal) {
                routes.add(0, rc);
                if (routes.size() > 5) routes.remove(routes.size() - 1);
            } else if (routes.size() < 5) {
                routes.add(rc);
            }
        }

        int ipv6Count() {
            int c = 0;
            for (RouteCandidate r : routes) if (r.ipv6Literal) c++;
            return c;
        }
    }
}
