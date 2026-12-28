package com.wangshaojie.libretv;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class Ipv6LiveManagerTest {

    @Test
    public void stripsDollarRouteTagsAndDetectsIpv6Literal() {
        String m3u = "#EXTM3U\n"
                + "#EXTINF:-1 group-title=\"央视频道\",CCTV1\n"
                + "http://[2409:8087:1a0a:df::404b]:80/ottrrs.hl.chinamobile.com/PLTV/88888888/224/3221226016/index.m3u8$IPV6•线路2\n";
        List<Catalog.Item> parsed = Catalog.m3u(m3u, "https://example.com/ipv6.m3u");
        assertEquals(1, parsed.size());
        assertEquals("http://[2409:8087:1a0a:df::404b]:80/ottrrs.hl.chinamobile.com/PLTV/88888888/224/3221226016/index.m3u8", parsed.get(0).url);
        assertTrue(parsed.get(0).ipv6);
        assertTrue(Catalog.isIpv6Literal(parsed.get(0).url));
        assertFalse(Catalog.isIpv4Literal(parsed.get(0).url));
    }

    @Test
    public void rejectsRawIpv4LiteralAndJunkEntries() {
        Catalog.Item v4 = new Catalog.Item();
        v4.title = "CCTV-1 综合";
        v4.url = "http://218.13.14.6:60050/tsfile/live/1001_1.m3u8";
        assertFalse(Ipv6LiveManager.isEligible(v4));

        Catalog.Item junk = new Catalog.Item();
        junk.title = "2026-12-27 更新时间";
        junk.url = "http://[2409:8087:8:21::18]:6610/test.m3u8";
        assertFalse(Ipv6LiveManager.isEligible(junk));

        Catalog.Item v6 = new Catalog.Item();
        v6.title = "CCTV-1 综合";
        v6.url = "http://[2409:8087:8:21::18]:6610/test.m3u8";
        assertTrue(Ipv6LiveManager.isEligible(v6));
    }

    @Test
    public void classifiesAllFiveRequestedCategories() {
        assertEquals(Ipv6LiveManager.CAT_CCTV, Ipv6LiveManager.classify("CCTV-1 综合", "央视频道", null));
        assertEquals(Ipv6LiveManager.CAT_CCTV, Ipv6LiveManager.classify("CCTV-5+ 体育赛事", "", null));
        assertEquals(Ipv6LiveManager.CAT_SATELLITE, Ipv6LiveManager.classify("湖南卫视", "卫视频道", null));
        assertEquals(Ipv6LiveManager.CAT_LOCAL, Ipv6LiveManager.classify("广东珠江", "广东频道", null));
        assertEquals(Ipv6LiveManager.CAT_LOCAL, Ipv6LiveManager.classify("上海五星体育", "地方频道", null));
        assertEquals(Ipv6LiveManager.CAT_HK_MO_TW, Ipv6LiveManager.classify("凤凰中文", "港澳台", null));
        assertEquals(Ipv6LiveManager.CAT_HK_MO_TW, Ipv6LiveManager.classify("TVB翡翠台", "", null));
        assertEquals(Ipv6LiveManager.CAT_HK_MO_TW, Ipv6LiveManager.classify("东森新闻", "", null));
        assertEquals(Ipv6LiveManager.CAT_INTL, Ipv6LiveManager.classify("NHK World Japan", "国际频道", null));
        assertEquals(Ipv6LiveManager.CAT_INTL, Ipv6LiveManager.classify("BBC World News", "", Ipv6LiveManager.CAT_INTL));
    }

    @Test
    public void canonicalizesChannelNamesForMultiRouteMerging() {
        assertEquals("CCTV-1 综合", Ipv6LiveManager.canonicalName("CCTV1"));
        assertEquals("CCTV-1 综合", Ipv6LiveManager.canonicalName("CCTV-1综合高清"));
        assertEquals("CCTV-5+ 体育赛事", Ipv6LiveManager.canonicalName("CCTV5+ [IPv6]"));
        assertEquals("湖南卫视", Ipv6LiveManager.canonicalName("湖南卫视高清"));
        assertEquals("凤凰中文", Ipv6LiveManager.canonicalName("凤凰卫视中文台 HD"));
    }

    @Test
    public void buildsGithubMirrors() {
        List<String> mirrors = Ipv6LiveManager.mirrorsFor("https://raw.githubusercontent.com/alantang1977/iptv_api/main/output/live_ipv6.m3u");
        assertTrue(mirrors.size() >= 3);
        assertTrue(mirrors.get(1).contains("cdn.jsdelivr.net/gh/alantang1977/iptv_api@main/output/live_ipv6.m3u"));
    }
}
