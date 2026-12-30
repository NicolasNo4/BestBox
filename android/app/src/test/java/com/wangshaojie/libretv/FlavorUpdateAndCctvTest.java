package com.wangshaojie.libretv;

import org.junit.Test;
import static org.junit.Assert.*;

public class FlavorUpdateAndCctvTest {
    @Test
    public void cctvLeadingZerosMergeIntoUnifiedChannelWhileKeepingPlusSeparate() {
        assertEquals("CCTV-5 体育", Ipv6LiveManager.canonicalName("CCTV-05"));
        assertEquals("CCTV-5 体育", Ipv6LiveManager.canonicalName("CCTV-5 体育"));
        assertEquals("CCTV-5 体育", Ipv6LiveManager.canonicalName("CCTV5高清"));
        assertEquals("CCTV-5+ 体育赛事", Ipv6LiveManager.canonicalName("CCTV-5+"));
        assertEquals("CCTV-5+ 体育赛事", Ipv6LiveManager.canonicalName("CCTV-05+"));
        assertEquals("CCTV-2 财经", Ipv6LiveManager.canonicalName("CCTV-02"));
        assertEquals("CCTV-6 电影", Ipv6LiveManager.canonicalName("CCTV-06"));
    }

    @Test
    public void appUpdaterPicksMatchingFlavorApk() throws Exception {
        String json = "{"
                + "\"versionCode\":71,\"versionName\":\"3.9.2-tv\",\"tag\":\"v3.9.2\","
                + "\"apkName\":\"BestBox-v3.9.2-tv.apk\","
                + "\"apkUrl\":\"https://github.com/NicolasNo4/BestBox/releases/download/v3.9.2/BestBox-v3.9.2-tv.apk\","
                + "\"sha256\":\"aaaa\",\"sizeBytes\":100,"
                + "\"flavors\":{"
                + "  \"phone\":{\"versionName\":\"3.9.2-android-phone\",\"apkName\":\"BestBox-v3.9.2-android-phone.apk\",\"apkUrl\":\"https://github.com/NicolasNo4/BestBox/releases/download/v3.9.2/BestBox-v3.9.2-android-phone.apk\",\"sha256\":\"bbbb\",\"sizeBytes\":200},"
                + "  \"pad\":{\"versionName\":\"3.9.2-android-pad\",\"apkName\":\"BestBox-v3.9.2-android-pad.apk\",\"apkUrl\":\"https://github.com/NicolasNo4/BestBox/releases/download/v3.9.2/BestBox-v3.9.2-android-pad.apk\",\"sha256\":\"cccc\",\"sizeBytes\":300}"
                + "}}";
        AppUpdater.ReleaseInfo phone = AppUpdater.parse(json, "phone");
        assertEquals("BestBox-v3.9.2-android-phone.apk", phone.apkName);
        assertEquals("bbbb", phone.sha256);

        AppUpdater.ReleaseInfo pad = AppUpdater.parse(json, "pad");
        assertEquals("BestBox-v3.9.2-android-pad.apk", pad.apkName);
        assertEquals("cccc", pad.sha256);

        AppUpdater.ReleaseInfo tv = AppUpdater.parse(json, "tv");
        assertEquals("BestBox-v3.9.2-tv.apk", tv.apkName);
        assertEquals("aaaa", tv.sha256);
    }
}
