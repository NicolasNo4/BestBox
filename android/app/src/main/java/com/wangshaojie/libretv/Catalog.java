package com.wangshaojie.libretv;

import org.json.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;

/** Portable parsers: shared phone/TV data model, no Android framework dependencies. */
public final class Catalog {
    private Catalog() {}
    public static final class SubtitleTrack {
        public String label = "", lang = "", url = "", mime = "text/vtt";
        public JSONObject json() {
            JSONObject j = new JSONObject();
            try { j.put("label", label).put("lang", lang).put("url", url).put("mime", mime); } catch (JSONException ignored) {}
            return j;
        }
        public static SubtitleTrack from(JSONObject j) {
            SubtitleTrack s = new SubtitleTrack();
            if (j == null) return s;
            s.label = j.optString("label", "");
            s.lang = j.optString("lang", "");
            s.url = j.optString("url", "");
            s.mime = j.optString("mime", "text/vtt");
            return s;
        }
    }

    public static final class Item {
        public String title="", url="", group="", source="", sourceName="", vodId="", seriesId="", tmdbId="", poster="",backdrop="",logo="",summary="",rating="",year="",remarks="",category="";
        public boolean live;
        public boolean ipv6;
        public long resumeMs = 0L;
        public final Map<String,String> headers = new LinkedHashMap<>();
        public final List<String> backupUrls = new ArrayList<>();
        public final List<SubtitleTrack> subtitles = new ArrayList<>();

        public JSONObject json() {
            JSONObject j=new JSONObject();
            try {
                j.put("title",title).put("url",url).put("group",group).put("source",source).put("sourceName",sourceName)
                 .put("vodId",vodId).put("seriesId",seriesId).put("tmdbId",tmdbId).put("live",live).put("ipv6",ipv6).put("resumeMs",resumeMs).put("headers",new JSONObject(headers))
                 .put("poster",poster).put("backdrop",backdrop).put("logo",logo).put("summary",summary).put("rating",rating).put("year",year)
                 .put("remarks",remarks).put("category",category);
                if(!backupUrls.isEmpty()) j.put("backupUrls", new JSONArray(backupUrls));
                if(!subtitles.isEmpty()) {
                    JSONArray sa = new JSONArray();
                    for(SubtitleTrack s : subtitles) sa.put(s.json());
                    j.put("subtitles", sa);
                }
            } catch(JSONException e) { throw new IllegalStateException(e); }
            return j;
        }
        public static Item from(JSONObject j) {
            Item i=new Item(); i.title=j.optString("title"); i.url=j.optString("url"); i.group=j.optString("group");
            i.source=j.optString("source");i.sourceName=j.optString("sourceName");i.vodId=j.optString("vodId");i.seriesId=j.optString("seriesId");i.tmdbId=j.optString("tmdbId");i.live=j.optBoolean("live");
            i.ipv6=j.optBoolean("ipv6", isIpv6Literal(i.url));
            i.resumeMs=j.optLong("resumeMs", 0L);
            i.poster=j.optString("poster");i.backdrop=j.optString("backdrop");i.logo=j.optString("logo");i.summary=j.optString("summary");i.rating=j.optString("rating");i.year=j.optString("year");i.remarks=j.optString("remarks");i.category=j.optString("category");
            JSONObject h=j.optJSONObject("headers");if(h!=null)for(Iterator<String> k=h.keys();k.hasNext();){String key=k.next();i.headers.put(key,h.optString(key));}
            JSONArray bu=j.optJSONArray("backupUrls");
            if(bu!=null){
                for(int n=0;n<bu.length();n++){
                    String u=bu.optString(n,"").trim();
                    if(!u.isEmpty()&&!u.equals(i.url)&&!i.backupUrls.contains(u))i.backupUrls.add(u);
                }
            }
            JSONArray sa=j.optJSONArray("subtitles");
            if(sa!=null){
                for(int n=0;n<sa.length();n++){
                    JSONObject sj=sa.optJSONObject(n);
                    if(sj!=null) i.subtitles.add(SubtitleTrack.from(sj));
                }
            }
            return i;
        }
        public List<String> allUrls() {
            List<String> out = new ArrayList<>();
            if (url != null && !url.isEmpty()) out.add(url);
            for (String b : backupUrls) {
                if (b != null && !b.isEmpty() && !out.contains(b)) out.add(b);
            }
            return out;
        }
    }

    /** 判断 URL 的主机部分是否为 IPv6 字面量（如 http://[2409:8087:...]/...）。 */
    public static boolean isIpv6Literal(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        int scheme = raw.indexOf("://");
        if (scheme < 0) return false;
        int start = scheme + 3;
        return start < raw.length() && raw.charAt(start) == '[' && raw.indexOf(']', start) > start + 2;
    }

    /** 判断 URL 主机是否为纯 IPv4 字面量（如 http://1.2.3.4:8080/...）。 */
    public static boolean isIpv4Literal(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        try {
            String host = new URI(raw).getHost();
            return host != null && host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
        } catch (Exception e) {
            return false;
        }
    }

    /** 清理直播源 URL 尾部常见的线路标签（如 $IPV6•线路1）。 */
    public static String stripRouteTag(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        int dollar = s.indexOf('$');
        if (dollar > 8) s = s.substring(0, dollar).trim();
        return s;
    }

    public static String httpUrl(String raw,String base) {
        if (raw == null) return null;
        String clean = stripRouteTag(raw);
        if (clean.isEmpty()) return null;
        try {
            URI u=base==null?new URI(clean):new URI(base).resolve(clean);
            String s=u.getScheme();
            return ("http".equalsIgnoreCase(s)||"https".equalsIgnoreCase(s))&&u.getHost()!=null?u.toASCIIString():null;
        }catch(Exception e){
            // 部分 IPv6 URL 含未编码空格或特殊查询字符，尝试最小转义后再解析
            try {
                String escaped = clean.replace(" ", "%20").replace("{", "%7B").replace("}", "%7D");
                URI u=base==null?new URI(escaped):new URI(base).resolve(escaped);
                String s=u.getScheme();
                return ("http".equalsIgnoreCase(s)||"https".equalsIgnoreCase(s))&&u.getHost()!=null?u.toASCIIString():null;
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public static List<Item> m3u(String text,String base) {
        List<Item> out=new ArrayList<>(); Set<String> seen=new HashSet<>();
        if(text==null||text.trim().isEmpty())return out;
        if(text.contains("#EXT-X-TARGETDURATION")||text.contains("#EXT-X-STREAM-INF")){Item i=new Item();i.title="直接播放";i.url=base;i.live=true;i.ipv6=isIpv6Literal(base);out.add(i);return out;}
        String normalized = text.replace("\uFEFF","");
        // 兼容 TXT 直播源格式（分类,#genre# + 频道名,URL）
        if(!normalized.contains("#EXTINF") && normalized.contains(",#genre#")){
            return parseTxtLive(normalized, base);
        }
        String name="",group="";Map<String,String> headers=new LinkedHashMap<>();
        Pattern attrs=Pattern.compile("([\\w-]+)=\"([^\"]*)\"");
        for(String raw:normalized.split("\\r?\\n")) {
            String line=raw.trim(); if(line.isEmpty())continue;
            if(line.startsWith("#EXTINF")) {
                headers=new LinkedHashMap<>();group="";Matcher m=attrs.matcher(line);
                while(m.find())if(m.group(1).equalsIgnoreCase("group-title"))group=m.group(2);
                String clean=attrs.matcher(line).replaceAll("");int comma=clean.indexOf(',');name=comma>=0?clean.substring(comma+1).trim():"";
            }else if(line.startsWith("#EXTGRP:")){group=line.substring(8).trim();}
            else if(line.startsWith("#EXTVLCOPT:")) {
                int eq=line.indexOf('=');if(eq>0){String key=line.substring(11,eq).toLowerCase(Locale.ROOT);if(key.equals("http-referrer")||key.equals("http-referer"))headers.put("Referer",line.substring(eq+1));if(key.equals("http-user-agent"))headers.put("User-Agent",line.substring(eq+1));}
            }else if(!line.startsWith("#")) {
                String lineNoDollar = stripRouteTag(line);
                int pipe=lineNoDollar.indexOf('|');String address=pipe>=0?lineNoDollar.substring(0,pipe):lineNoDollar;
                if(pipe>=0)for(String pair:lineNoDollar.substring(pipe+1).split("&")){int eq=pair.indexOf('=');if(eq>0)try{String key=URLDecoder.decode(pair.substring(0,eq),"UTF-8");if(key.equalsIgnoreCase("referer"))headers.put("Referer",URLDecoder.decode(pair.substring(eq+1),"UTF-8"));if(key.equalsIgnoreCase("user-agent"))headers.put("User-Agent",URLDecoder.decode(pair.substring(eq+1),"UTF-8"));}catch(Exception ignored){}}
                String url=httpUrl(address,base);if(url!=null&&seen.add(url)){Item i=new Item();i.title=name.isEmpty()?"频道 "+(out.size()+1):name;i.url=url;i.group=group;i.live=true;i.ipv6=isIpv6Literal(url);i.headers.putAll(headers);out.add(i);}
                name="";group="";headers=new LinkedHashMap<>();
            }
        }return out;
    }

    private static List<Item> parseTxtLive(String text, String base) {
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String currentGroup = "";
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.endsWith(",#genre#")) {
                currentGroup = line.substring(0, line.length() - 8).trim();
                continue;
            }
            int comma = line.indexOf(',');
            if (comma <= 0) continue;
            String title = line.substring(0, comma).trim();
            String urlsPart = line.substring(comma + 1).trim();
            for (String seg : urlsPart.split("#")) {
                String url = httpUrl(seg, base);
                if (url != null && seen.add(url)) {
                    Item i = new Item();
                    i.title = title;
                    i.url = url;
                    i.group = currentGroup;
                    i.live = true;
                    i.ipv6 = isIpv6Literal(url);
                    out.add(i);
                }
            }
        }
        return out;
    }

    public static List<Item> search(String json,String url,String name)throws JSONException {
        JSONObject data=new JSONObject(json);JSONArray list=data.optJSONArray("list");List<Item> out=new ArrayList<>();
        if(list==null){if(!data.has("list"))throw new JSONException("不是 Apple CMS JSON 接口");return out;}
        for(int n=0;n<list.length();n++){JSONObject v=list.optJSONObject(n);if(v==null)continue;Item i=new Item();i.title=v.optString("vod_name");i.vodId=v.optString("vod_id");i.group=v.optString("vod_remarks");i.source=url;i.sourceName=name;i.poster=v.optString("vod_pic");i.summary=v.optString("vod_content");i.rating=v.optString("vod_douban_score");i.year=v.optString("vod_year");i.remarks=v.optString("vod_remarks");i.category=v.optString("type_name");out.add(i);}return out;
    }
    public static List<Item> recommendations(String json,String type)throws JSONException{
        JSONArray subjects=new JSONObject(json).getJSONArray("subjects");List<Item> out=new ArrayList<>();
        for(int n=0;n<subjects.length();n++){JSONObject s=subjects.getJSONObject(n);Item i=new Item();i.title=s.optString("title");i.poster=s.optString("cover");i.rating=s.optString("rate");i.category=type.equals("tv")?"剧集":"电影";if(!i.title.isEmpty())out.add(i);}return out;
    }
    /** 解析豆瓣 rexxar 多维组合推荐接口（支持类型 + 地区 + 排序自由组合）。 */
    public static List<Item> rexxarRecommendations(String json,String type)throws JSONException{
        JSONArray list=new JSONObject(json).optJSONArray("items");List<Item> out=new ArrayList<>();
        if(list==null)return out;
        for(int n=0;n<list.length();n++){
            JSONObject s=list.optJSONObject(n);if(s==null)continue;
            String title=s.optString("title").trim();if(title.isEmpty())continue;
            Item i=new Item();
            i.title=title;
            JSONObject pic=s.optJSONObject("pic");
            if(pic!=null)i.poster=pic.optString("normal",pic.optString("large",""));
            if(i.poster.isEmpty())i.poster=s.optString("cover_url","");
            JSONObject r=s.optJSONObject("rating");
            if(r!=null){double val=r.optDouble("value",0);if(val>0)i.rating=String.format(Locale.US,"%.1f",val);}
            i.year=s.optString("year","");
            i.category=type.equals("tv")?"剧集":"电影";
            out.add(i);
        }
        return out;
    }
    public static String titleKey(String title){return title.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s·•]","");}
    public static String seriesTitle(Item item){int split=item.title.indexOf(" · ");return split>0?item.title.substring(0,split).trim():item.title.trim();}
    public static String episodeTitle(Item item){int split=item.title.indexOf(" · ");return split>=0?item.title.substring(split+3).trim():"";}
    public static LinkedHashMap<String,List<Item>> episodes(String json)throws JSONException {return episodes(json,"","");}
    public static LinkedHashMap<String,List<Item>> episodes(String json,String source,String sourceName)throws JSONException {
        JSONObject data=new JSONObject(json);JSONArray list=data.optJSONArray("list");if(list==null||list.length()==0)throw new JSONException("未获取到影片详情");
        JSONObject v=list.getJSONObject(0);String[] groups=v.optString("vod_play_url").split("\\$\\$\\$");String[] names=v.optString("vod_play_from").split("\\$\\$\\$");
        LinkedHashMap<String,List<Item>> result=new LinkedHashMap<>();
        for(int g=0;g<groups.length;g++){List<Item> items=new ArrayList<>();for(String ep:groups[g].split("#")){int split=ep.indexOf('$');String u=httpUrl(split>=0?ep.substring(split+1):ep,null);if(u==null)continue;Item i=new Item();i.title=v.optString("vod_name")+" · "+(split>=0?ep.substring(0,split):"正片");i.url=u;i.poster=v.optString("vod_pic");i.summary=v.optString("vod_content");i.year=v.optString("vod_year");i.vodId=v.optString("vod_id");i.source=source;i.sourceName=sourceName;items.add(i);if(items.size()==500)break;}if(!items.isEmpty())result.put((g<names.length&&!names[g].isEmpty()?names[g]:"线路 "+(g+1)),items);}
        if(result.isEmpty())throw new JSONException("此源没有可直接播放的地址（不支持网页解析线路）");
        LinkedHashMap<String,List<Item>> ordered=new LinkedHashMap<>();
        for(Map.Entry<String,List<Item>> route:result.entrySet())if(directRoute(route.getValue()))ordered.put(route.getKey(),route.getValue());
        for(Map.Entry<String,List<Item>> route:result.entrySet())if(!ordered.containsKey(route.getKey()))ordered.put(route.getKey(),route.getValue());
        return ordered;
    }
    static boolean directRoute(List<Item> episodes){if(episodes.isEmpty())return false;try{String path=new URI(episodes.get(0).url).getPath().toLowerCase(Locale.ROOT);return path.matches(".*\\.(m3u8|mpd|mp4|m4v|mkv|webm|ts|flv|mov|avi|mp3|aac)$");}catch(Exception e){return false;}}
}
