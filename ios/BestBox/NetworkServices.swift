import Foundation

enum BestBoxAPI {
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 25
        cfg.httpAdditionalHeaders = ["User-Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15"]
        return URLSession(configuration: cfg)
    }()

    // MARK: - Emby / Jellyfin
    static func authenticateEmby(_ mount: EmbyMount) async throws -> EmbyMount {
        var m = mount
        let base = m.url.trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
        m.url = base
        if !m.token.isEmpty && !m.userId.isEmpty { return m }

        if !m.token.isEmpty {
            guard let u = URL(string: "\(base)/Users") else { throw URLError(.badURL) }
            var req = URLRequest(url: u)
            req.setValue(m.token, forHTTPHeaderField: "X-Emby-Token")
            let (data, _) = try await session.data(for: req)
            if let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]],
               let uid = arr.first?["Id"] as? String {
                m.userId = uid
                return m
            }
        }

        guard let u = URL(string: "\(base)/Users/AuthenticateByName") else { throw URLError(.badURL) }
        var req = URLRequest(url: u)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("MediaBrowser Client=\"BestBox\", Device=\"iOS\", DeviceId=\"bestbox-ios-01\", Version=\"3.9.0\"", forHTTPHeaderField: "X-Emby-Authorization")
        req.httpBody = try JSONSerialization.data(withJSONObject: ["Username": m.username, "Pw": m.password])
        let (data, _) = try await session.data(for: req)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let token = obj["AccessToken"] as? String,
              let user = obj["User"] as? [String: Any],
              let uid = user["Id"] as? String else {
            throw NSError(domain: "BestBox", code: 401, userInfo: [NSLocalizedDescriptionKey: "Emby 登录认证失败"])
        }
        m.token = token
        m.userId = uid
        return m
    }

    static func syncEmby(mount: EmbyMount) async throws -> (items: [MediaItem], resume: [MediaItem]) {
        let m = try await authenticateEmby(mount)
        let base = m.url
        let uid = m.userId

        var resumeList: [MediaItem] = []
        if let rUrl = URL(string: "\(base)/Users/\(uid)/Items/Resume?Recursive=true&Limit=16&Fields=Overview,MediaSources,ProductionYear,CommunityRating,BackdropImageTags,UserData") {
            var req = URLRequest(url: rUrl)
            req.setValue(m.token, forHTTPHeaderField: "X-Emby-Token")
            if let (data, _) = try? await session.data(for: req) {
                resumeList = parseEmbyItems(data: data, mount: m, viewName: "继续观看")
            }
        }

        var allItems: [MediaItem] = []
        var seen = Set<String>()
        if let vUrl = URL(string: "\(base)/Users/\(uid)/Views") {
            var req = URLRequest(url: vUrl)
            req.setValue(m.token, forHTTPHeaderField: "X-Emby-Token")
            if let (vData, _) = try? await session.data(for: req),
               let vRoot = try? JSONSerialization.jsonObject(with: vData) as? [String: Any],
               let views = vRoot["Items"] as? [[String: Any]] {
                for v in views {
                    guard let vid = v["Id"] as? String, let vName = v["Name"] as? String else { continue }
                    let colType = (v["CollectionType"] as? String ?? "").lowercased()
                    if ["music", "books", "livetv", "playlists", "photos"].contains(colType) { continue }
                    if let iUrl = URL(string: "\(base)/Users/\(uid)/Items?ParentId=\(vid)&Recursive=true&IncludeItemTypes=Movie,Series&Fields=Overview,MediaSources,ProductionYear,CommunityRating,BackdropImageTags,UserData&SortBy=DateCreated&SortOrder=Descending&Limit=150") {
                        var iReq = URLRequest(url: iUrl)
                        iReq.setValue(m.token, forHTTPHeaderField: "X-Emby-Token")
                        if let (iData, _) = try? await session.data(for: iReq) {
                            for it in parseEmbyItems(data: iData, mount: m, viewName: vName) {
                                if seen.insert(it.vodId).inserted { allItems.append(it) }
                            }
                        }
                    }
                }
            }
        }
        return (allItems, resumeList)
    }

    static func loadEmbyEpisodes(mount: EmbyMount, series: MediaItem) async throws -> [MediaItem] {
        let base = mount.url.trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
        guard let u = URL(string: "\(base)/Shows/\(series.vodId)/Episodes?UserId=\(mount.userId)&Fields=Overview,MediaSources&Limit=300") else {
            return []
        }
        var req = URLRequest(url: u)
        req.setValue(mount.token, forHTTPHeaderField: "X-Emby-Token")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["Items"] as? [[String: Any]] else { return [] }
        return arr.compactMap { ep in
            guard let eid = ep["Id"] as? String else { return nil }
            let sNum = ep["ParentIndexNumber"] as? Int ?? 1
            let eNum = ep["IndexNumber"] as? Int ?? 1
            let epName = ep["Name"] as? String ?? ""
            var it = MediaItem()
            it.id = eid
            it.vodId = eid
            it.seriesId = series.seriesId.isEmpty ? series.vodId : series.seriesId
            it.title = "\(series.title) · S\(String(format: "%02d", sNum))E\(String(format: "%02d", eNum)) \(epName)".trimmingCharacters(in: .whitespaces)
            it.url = "\(base)/Videos/\(eid)/stream?Static=true&api_key=\(mount.token)"
            it.poster = "\(base)/Items/\(eid)/Images/Primary?maxWidth=960&quality=95&api_key=\(mount.token)"
            it.backdrop = series.backdrop
            it.summary = ep["Overview"] as? String ?? ""
            it.group = "series"
            it.year = series.year
            it.category = series.category
            it.source = series.source
            it.sourceName = series.sourceName
            return it
        }
    }

    private static func parseEmbyItems(data: Data, mount: EmbyMount, viewName: String) -> [MediaItem] {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["Items"] as? [[String: Any]] else { return [] }
        let base = mount.url
        return arr.compactMap { obj in
            guard let id = obj["Id"] as? String, let name = obj["Name"] as? String else { return nil }
            let itemType = obj["Type"] as? String ?? "Movie"
            let isEp = itemType.caseInsensitiveCompare("Episode") == .orderedSame
            let sid = (isEp ? (obj["SeriesId"] as? String) : nil) ?? id
            let displayTitle = (isEp ? (obj["SeriesName"] as? String) : nil) ?? name
            var it = MediaItem()
            it.id = "\(mount.id):\(sid)"
            it.vodId = sid
            it.seriesId = sid
            it.title = displayTitle
            it.source = "emby:\(mount.id)"
            it.sourceName = mount.name
            if let yr = obj["ProductionYear"] as? Int, yr > 0 { it.year = "\(yr)" }
            if let r = obj["CommunityRating"] as? Double, r > 0.1 { it.rating = String(format: "%.1f", r) }
            it.summary = obj["Overview"] as? String ?? ""
            it.category = viewName.isEmpty ? (itemType == "Series" || isEp ? "剧集" : "电影") : viewName
            it.group = (itemType.caseInsensitiveCompare("Series") == .orderedSame || isEp) ? "series" : "movie"
            it.poster = "\(base)/Items/\(sid)/Images/Primary?maxHeight=900&quality=95&api_key=\(mount.token)"
            if let bgs = obj["BackdropImageTags"] as? [String], !bgs.isEmpty {
                it.backdrop = "\(base)/Items/\(id)/Images/Backdrop/0?maxWidth=1920&quality=96&api_key=\(mount.token)"
            } else if isEp {
                it.backdrop = "\(base)/Items/\(sid)/Images/Backdrop/0?maxWidth=1920&quality=96&api_key=\(mount.token)"
            }
            if itemType.caseInsensitiveCompare("Movie") == .orderedSame || isEp {
                it.url = "\(base)/Videos/\(id)/stream?Static=true&api_key=\(mount.token)"
            }
            if let ud = obj["UserData"] as? [String: Any], let ticks = ud["PlaybackPositionTicks"] as? Int64 {
                it.resumeSeconds = Double(ticks) / 10_000_000.0
            }
            return it
        }
    }

    // MARK: - IPv4 HD Live TV M3U
    static func fetchLiveChannels() async -> [MediaItem] {
        var merged: [String: MediaItem] = [:]
        var order: [String] = []
        for feed in BestBoxStore.defaultLiveFeeds {
            guard let url = URL(string: feed),
                  let (data, _) = try? await session.data(from: url),
                  let text = String(data: data, encoding: .utf8) else { continue }
            var currentTitle = ""
            var currentGroup = ""
            for raw in text.components(separatedBy: .newlines) {
                let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                if line.isEmpty { continue }
                if line.hasPrefix("#EXTINF") {
                    if let r = line.range(of: "group-title=\""),
                       let end = line[r.upperBound...].firstIndex(of: "\"") {
                        currentGroup = String(line[r.upperBound..<end])
                    }
                    if let comma = line.lastIndex(of: ",") {
                        currentTitle = String(line[line.index(after: comma)...]).trimmingCharacters(in: .whitespaces)
                    }
                } else if !line.hasPrefix("#"), (line.hasPrefix("http://") || line.hasPrefix("https://")), !line.contains("://[") {
                    let cleanUrl = line.components(separatedBy: "$").first ?? line
                    let title = currentTitle.isEmpty ? "高清频道" : currentTitle
                    let cat = classifyLiveChannel(title: title, group: currentGroup)
                    let key = title.lowercased().replacingOccurrences(of: " ", with: "")
                    if var existing = merged[key] {
                        if existing.url != cleanUrl && !existing.backupUrls.contains(cleanUrl) && existing.backupUrls.count < 5 {
                            existing.backupUrls.append(cleanUrl)
                            merged[key] = existing
                        }
                    } else {
                        var ch = MediaItem()
                        ch.id = "live:\(key)"
                        ch.title = title
                        ch.url = cleanUrl
                        ch.group = cat
                        ch.category = cat
                        ch.source = "live"
                        ch.isLive = true
                        merged[key] = ch
                        order.append(key)
                    }
                    currentTitle = ""
                }
            }
            if order.count >= 120 { break }
        }
        return order.compactMap { merged[$0] }
    }

    private static func classifyLiveChannel(title: String, group: String) -> String {
        let up = (title + " " + group).uppercased()
        if up.contains("CCTV") || up.contains("央视") || up.contains("CGTN") { return "CCTV 央视" }
        if up.contains("卫视") { return "各地卫视" }
        if up.contains("港澳") || up.contains("香港") || up.contains("台湾") || up.contains("凤凰") || up.contains("TVB") || up.contains("翡翠") { return "港澳台" }
        if up.contains("国际") || up.contains("HBO") || up.contains("BBC") || up.contains("CNN") || up.contains("NHK") || up.contains("DISCOVERY") { return "国际高清" }
        return "地方频道"
    }

    // MARK: - Online HD VOD Search
    static func searchVod(keyword: String) async -> [MediaItem] {
        let q = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, let enc = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else { return [] }
        return await withTaskGroup(of: [MediaItem].self) { group in
            for src in BestBoxStore.defaultVodSources where src.enabled {
                group.addTask {
                    let sep = src.url.contains("?") ? "&" : "?"
                    guard let u = URL(string: "\(src.url)\(sep)ac=videolist&wd=\(enc)"),
                          let (data, _) = try? await session.data(from: u),
                          let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                          let list = root["list"] as? [[String: Any]] else { return [] }
                    return list.prefix(12).compactMap { v in
                        guard let name = v["vod_name"] as? String, !name.isEmpty else { return nil }
                        var it = MediaItem()
                        it.title = name
                        it.vodId = "\(v["vod_id"] ?? "")"
                        it.source = src.url
                        it.sourceName = src.name
                        it.poster = v["vod_pic"] as? String ?? ""
                        it.summary = v["vod_content"] as? String ?? ""
                        it.year = v["vod_year"] as? String ?? ""
                        it.remarks = v["vod_remarks"] as? String ?? ""
                        it.category = v["type_name"] as? String ?? "高清影视"
                        return it
                    }
                }
            }
            var all: [MediaItem] = []
            for await batch in group { all.append(contentsOf: batch) }
            return all
        }
    }

    static func loadVodEpisodes(item: MediaItem) async -> [MediaItem] {
        let sep = item.source.contains("?") ? "&" : "?"
        guard let u = URL(string: "\(item.source)\(sep)ac=videolist&ids=\(item.vodId)"),
              let (data, _) = try? await session.data(from: u),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["list"] as? [[String: Any]],
              let first = list.first,
              let playUrl = first["vod_play_url"] as? String else { return [] }
        let groups = playUrl.components(separatedBy: "$$$")
        let chosen = groups.first { $0.contains(".m3u8") } ?? groups.first ?? ""
        return chosen.components(separatedBy: "#").compactMap { seg in
            let parts = seg.components(separatedBy: "$")
            let rawUrl = (parts.count >= 2 ? parts[1] : parts[0]).trimmingCharacters(in: .whitespacesAndNewlines)
            guard rawUrl.hasPrefix("http://") || rawUrl.hasPrefix("https://") else { return nil }
            let epLabel = parts.count >= 2 ? parts[0] : "正片"
            var ep = item
            ep.id = "\(item.vodId):\(epLabel):\(rawUrl)"
            ep.title = "\(item.title) · \(epLabel)"
            ep.url = rawUrl
            return ep
        }
    }

    // MARK: - TMDB Candidate Search
    static func searchTmdb(query: String, year: String, typeFilter: String, apiKey: String) async -> [TmdbCandidate] {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty, let encQ = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else { return [] }
        let kinds = typeFilter == "tv" ? ["tv"] : (typeFilter == "movie" ? ["movie"] : ["tv", "movie"])
        var out: [TmdbCandidate] = []
        for k in kinds {
            var urlStr = "https://api.themoviedb.org/3/search/\(k)?api_key=\(key)&language=zh-CN&query=\(encQ)"
            let cleanY = year.filter(\.isNumber)
            if cleanY.count == 4 { urlStr += (k == "tv" ? "&first_air_date_year=" : "&year=") + cleanY }
            guard let u = URL(string: urlStr),
                  let (data, _) = try? await session.data(from: u),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let results = root["results"] as? [[String: Any]] else { continue }
            for o in results.prefix(10) {
                guard let tid = o["id"] as? Int else { continue }
                let title = (o["title"] as? String) ?? (o["name"] as? String) ?? ""
                let date = (o["release_date"] as? String) ?? (o["first_air_date"] as? String) ?? ""
                let yr = date.count >= 4 ? String(date.prefix(4)) : ""
                let vote = o["vote_average"] as? Double ?? 0
                let pp = o["poster_path"] as? String ?? ""
                let bp = o["backdrop_path"] as? String ?? ""
                out.append(TmdbCandidate(
                    tmdbId: tid,
                    mediaType: k,
                    title: title,
                    year: yr,
                    rating: vote > 0.1 ? String(format: "%.1f", vote) : "",
                    poster: pp.isEmpty ? "" : "https://image.tmdb.org/t/p/w500\(pp)",
                    backdrop: bp.isEmpty ? "" : "https://image.tmdb.org/t/p/original\(bp)",
                    overview: o["overview"] as? String ?? ""
                ))
            }
        }
        return out
    }
}
