package com.wangshaojie.libretv;

import org.junit.Test;
import static org.junit.Assert.*;

public class HlsAdFilterTest {
    @Test
    public void stripsForeignDirectoryAdBlocksLikeModu4k() {
        StringBuilder pl = new StringBuilder();
        pl.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n");
        for (int i = 0; i < 20; i++) {
            pl.append("#EXTINF:2.0,\n/20240829/IoQP6k8a/2000kb/hls/m").append(i).append(".ts\n");
        }
        pl.append("#EXT-X-DISCONTINUITY\n");
        for (int i = 0; i < 5; i++) {
            pl.append("#EXTINF:3.5,\n/20261118/vFOz0Q6m/10137kb/hls/ad").append(i).append(".ts\n");
        }
        pl.append("#EXT-X-DISCONTINUITY\n");
        for (int i = 20; i < 40; i++) {
            pl.append("#EXTINF:2.0,\n/20240829/IoQP6k8a/2000kb/hls/m").append(i).append(".ts\n");
        }
        pl.append("#EXT-X-ENDLIST\n");

        HlsAdFilter.CleanResult res = HlsAdFilter.clean(pl.toString(), "https://play.modujx16.com/20240829/IoQP6k8a/2000kb/hls/mixed.m3u8");
        assertEquals(1, res.strippedBlocks);
        assertEquals(5, res.strippedSegments);
        assertFalse(res.playlist.contains("vFOz0Q6m"));
        assertTrue(res.playlist.contains("m0.ts"));
        assertTrue(res.playlist.contains("m39.ts"));
    }

    @Test
    public void preservesSameDirectoryDecoyDiscontinuitiesLikeZuida1080p() {
        StringBuilder pl = new StringBuilder();
        pl.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n");
        for (int b = 0; b < 5; b++) {
            if (b > 0) pl.append("#EXT-X-DISCONTINUITY\n");
            for (int i = 0; i < 6; i++) {
                pl.append("#EXTINF:2.0,\nhttps://snv15.tscjzy.com/202612/08/JFn0paK55t21/video/2000k_1080/hls/s")
                  .append(b).append("_").append(i).append(".ts\n");
            }
        }
        pl.append("#EXT-X-ENDLIST\n");

        HlsAdFilter.CleanResult res = HlsAdFilter.clean(pl.toString(), "https://v15.zuidazym3u8.com/index.m3u8");
        assertEquals(0, res.strippedBlocks);
        assertEquals(0, res.strippedSegments);
        assertTrue(res.playlist.contains("s4_5.ts"));
    }
}
