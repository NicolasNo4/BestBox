package com.wangshaojie.libretv;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public final class MediaScraperTest {

    @Test public void parses4kDolbyVisionMovieFilename() {
        MediaScraper.ParsedMedia pm = MediaScraper.parseFilename(
                "Dune.Part.Two.2024.2160p.WEB-DL.DV.HDR.DDP5.1.Atmos.H.265.mkv", "Movies");
        assertEquals("Dune Part Two", pm.cleanTitle);
        assertEquals("2024", pm.year);
        assertFalse(pm.isSeries);
        assertEquals("4K", pm.resolution);
        assertEquals("Dolby Vision", pm.hdr);
        assertEquals("Atmos", pm.audio);
        assertEquals("HEVC", pm.codec);
        assertTrue(pm.techBadgeLine().contains("4K"));
        assertTrue(pm.techBadgeLine().contains("Dolby Vision"));
    }

    @Test public void parsesChineseSeriesEpisodeAndFolderFallback() {
        MediaScraper.ParsedMedia pm = MediaScraper.parseFilename(
                "庆余年.S02E05.2024.4K.HDR10.HEVC.mp4", "庆余年");
        assertEquals("庆余年", pm.cleanTitle);
        assertTrue(pm.isSeries);
        assertEquals(2, pm.season);
        assertEquals(5, pm.episode);
        assertEquals("S02E05", pm.episodeLabel());
        assertEquals("4K", pm.resolution);
        assertEquals("HDR10", pm.hdr);

        MediaScraper.ParsedMedia epOnly = MediaScraper.parseFilename("S01E03.mkv", "三体.2023.4K.DolbyVision");
        assertEquals("三体", epOnly.cleanTitle);
        assertTrue(epOnly.isSeries);
        assertEquals("S01E03", epOnly.episodeLabel());
        assertEquals("Dolby Vision", epOnly.hdr);
    }

    @Test public void parsesWebDavPropfindXml() {
        String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<D:multistatus xmlns:D=\"DAV:\">"
                + "<D:response><D:href>/dav/movies/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>"
                + "<D:response><D:href>/dav/movies/Interstellar.2014.2160p.DV.mkv</D:href><D:propstat><D:prop><D:resourcetype/></D:prop></D:propstat></D:response>"
                + "<D:response><D:href>/dav/movies/SciFi/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>"
                + "</D:multistatus>";
        List<MediaLibraryManager.WebDavEntry> list = MediaLibraryManager.parseWebDavXml(xml, "http://192.168.31.10:5244/dav/movies/");
        assertEquals(2, list.size());
        assertFalse(list.get(0).isDir);
        assertEquals("Interstellar.2014.2160p.DV.mkv", list.get(0).name);
        assertTrue(list.get(1).isDir);
        assertEquals("SciFi", list.get(1).name);
    }

    @Test public void parsesEmbyMoviesWith4kDolbyVisionTags() throws Exception {
        String json = "{\"Items\":[{\"Id\":\"12345\",\"Name\":\"沙丘2\",\"Type\":\"Movie\",\"ProductionYear\":2024,"
                + "\"CommunityRating\":8.4,\"Overview\":\"保罗踏上复仇之路\","
                + "\"MediaSources\":[{\"MediaStreams\":[{\"Type\":\"Video\",\"Height\":2160,\"Codec\":\"hevc\",\"VideoRangeType\":\"DOVI\",\"DvProfile\":8},"
                + "{\"Type\":\"Audio\",\"DisplayTitle\":\"Dolby Atmos 7.1\"}]}]}]}";
        MediaLibraryManager.Mount m = new MediaLibraryManager.Mount();
        m.id = "m1";
        m.name = "客厅 Emby";
        m.type = MediaLibraryManager.TYPE_EMBY;
        m.url = "http://192.168.31.10:8096";
        m.token = "tok123";

        List<Catalog.Item> items = MediaLibraryManager.parseEmbyItems(json, m);
        assertEquals(1, items.size());
        Catalog.Item it = items.get(0);
        assertEquals("沙丘2", it.title);
        assertEquals("8.4", it.rating);
        assertEquals("emby:m1", it.source);
        assertTrue(it.url.contains("/Videos/12345/stream?Static=true&api_key=tok123"));
        assertTrue(it.remarks.contains("4K"));
        assertTrue(it.remarks.contains("Dolby Vision"));
    }
}
