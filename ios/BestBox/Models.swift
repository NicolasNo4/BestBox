import Foundation

struct MediaItem: Identifiable, Codable, Hashable {
    var id: String = UUID().uuidString
    var title: String = ""
    var url: String = ""
    var backupUrls: [String] = []
    var group: String = ""        // "series" | "movie" | live category
    var category: String = ""
    var source: String = ""       // "emby:<mountId>" | vod API url | "live"
    var sourceName: String = ""
    var vodId: String = ""
    var seriesId: String = ""
    var poster: String = ""
    var backdrop: String = ""
    var logo: String = ""
    var summary: String = ""
    var rating: String = ""
    var year: String = ""
    var remarks: String = ""
    var isLive: Bool = false
    var resumeSeconds: Double = 0
}

struct EmbyMount: Identifiable, Codable, Hashable {
    var id: String = UUID().uuidString
    var name: String
    var url: String
    var username: String = ""
    var password: String = ""
    var token: String = ""
    var userId: String = ""
}

struct VodSource: Identifiable, Codable, Hashable {
    var id: String { url }
    var name: String
    var url: String
    var enabled: Bool = true
}

struct TmdbCandidate: Identifiable, Hashable {
    var id: String { "\(mediaType):\(tmdbId)" }
    var tmdbId: Int
    var mediaType: String // "tv" | "movie"
    var title: String
    var year: String
    var rating: String
    var poster: String
    var backdrop: String
    var overview: String
}

struct MetadataOverride: Codable {
    var tmdbId: Int
    var mediaType: String
    var title: String
    var year: String
    var rating: String
    var poster: String
    var backdrop: String
    var overview: String
}

@MainActor
final class BestBoxStore: ObservableObject {
    @Published var mounts: [EmbyMount] = []
    @Published var libraryItems: [MediaItem] = []
    @Published var resumeItems: [MediaItem] = []
    @Published var liveChannels: [MediaItem] = []
    @Published var history: [MediaItem] = []
    @Published var tmdbApiKey: String = ""
    @Published var overrides: [String: MetadataOverride] = [:]

    static let defaultVodSources: [VodSource] = [
        VodSource(name: "魔都4K超清", url: "https://www.mdzyapi.com/api.php/provide/vod"),
        VodSource(name: "最大1080P", url: "https://api.zuidapi.com/api.php/provide/vod"),
        VodSource(name: "极速高清(无广)", url: "https://jszyapi.com/api.php/provide/vod/at/json"),
        VodSource(name: "豪华高清(无广)", url: "https://hhzyapi.com/api.php/provide/vod"),
        VodSource(name: "红牛高清(无广)", url: "https://hongniuzy2.com/api.php/provide/vod"),
        VodSource(name: "光速高清(无广)", url: "https://api.guangsuapi.com/api.php/provide/vod"),
        VodSource(name: "金鹰高清(无广)", url: "https://jinyingzy.com/api.php/provide/vod"),
        VodSource(name: "速播高清(无广)", url: "https://subocaiji.com/api.php/provide/vod")
    ]

    static let defaultLiveFeeds: [String] = [
        "https://raw.githubusercontent.com/alantang1977/iptv_api/main/output/live_ipv4.m3u",
        "https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv4.m3u",
        "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/ipv4/result.m3u",
        "https://live.zbds.top/tv/iptv4.m3u"
    ]

    static let liveCategories: [String] = [
        "全部频道", "CCTV 央视", "各地卫视", "地方频道", "港澳台", "国际高清"
    ]

    private let defaults = UserDefaults.standard

    init() {
        load()
    }

    func load() {
        if let d = defaults.data(forKey: "bb_mounts"), let v = try? JSONDecoder().decode([EmbyMount].self, from: d) {
            mounts = v
        }
        if let d = defaults.data(forKey: "bb_history"), let v = try? JSONDecoder().decode([MediaItem].self, from: d) {
            history = v
        }
        if let d = defaults.data(forKey: "bb_overrides"), let v = try? JSONDecoder().decode([String: MetadataOverride].self, from: d) {
            overrides = v
        }
        tmdbApiKey = defaults.string(forKey: "bb_tmdb_key") ?? ""
    }

    func saveMounts() {
        if let d = try? JSONEncoder().encode(mounts) { defaults.set(d, forKey: "bb_mounts") }
    }

    func saveTmdbKey(_ key: String) {
        tmdbApiKey = key.trimmingCharacters(in: .whitespacesAndNewlines)
        defaults.set(tmdbApiKey, forKey: "bb_tmdb_key")
    }

    func overrideKey(for item: MediaItem) -> String {
        if item.source.hasPrefix("emby:") {
            let sid = item.seriesId.isEmpty ? item.vodId : item.seriesId
            if !sid.isEmpty { return "emby:\(item.source):\(sid)" }
        }
        return "title:\(item.title.lowercased()):\(item.group):\(item.year)"
    }

    func applyOverride(to item: MediaItem) -> MediaItem {
        guard let ovr = overrides[overrideKey(for: item)] else { return item }
        var copy = item
        copy.title = ovr.title.isEmpty ? copy.title : ovr.title
        copy.year = ovr.year.isEmpty ? copy.year : ovr.year
        copy.rating = ovr.rating.isEmpty ? copy.rating : ovr.rating
        copy.poster = ovr.poster.isEmpty ? copy.poster : ovr.poster
        copy.backdrop = ovr.backdrop.isEmpty ? copy.backdrop : ovr.backdrop
        copy.summary = ovr.overview.isEmpty ? copy.summary : ovr.overview
        copy.group = ovr.mediaType == "tv" ? "series" : "movie"
        return copy
    }

    func setOverride(_ ovr: MetadataOverride, for item: MediaItem) {
        let key = overrideKey(for: item)
        overrides[key] = ovr
        if let d = try? JSONEncoder().encode(overrides) { defaults.set(d, forKey: "bb_overrides") }
        libraryItems = libraryItems.map { applyOverride(to: $0) }
        resumeItems = resumeItems.map { applyOverride(to: $0) }
        history = history.map { applyOverride(to: $0) }
        if let d = try? JSONEncoder().encode(history) { defaults.set(d, forKey: "bb_history") }
    }

    func remember(_ item: MediaItem) {
        guard !item.isLive else { return }
        let key = overrideKey(for: item)
        history.removeAll { overrideKey(for: $0) == key }
        history.insert(applyOverride(to: item), at: 0)
        if history.count > 40 { history = Array(history.prefix(40)) }
        if let d = try? JSONEncoder().encode(history) { defaults.set(d, forKey: "bb_history") }
    }
}
