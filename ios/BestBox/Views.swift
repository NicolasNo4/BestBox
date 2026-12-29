import SwiftUI
import AVKit

struct VideoPlayerSheet: View {
    let item: MediaItem
    @Environment(\.dismiss) private var dismiss
    @State private var player: AVPlayer?
    @State private var routeIdx: Int = 0

    private var allUrls: [String] {
        var list: [String] = []
        if !item.url.isEmpty { list.append(item.url) }
        list.append(contentsOf: item.backupUrls)
        return list
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            if let player {
                VideoPlayer(player: player)
                    .ignoresSafeArea()
            } else {
                ProgressView("正在缓冲 4K / 高清流…")
                    .tint(.white)
                    .foregroundStyle(.white)
            }
            HStack(spacing: 12) {
                Button {
                    player?.pause()
                    dismiss()
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.headline.bold())
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(.ultraThinMaterial, in: Circle())
                }
                Text(item.title)
                    .font(.headline)
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .shadow(radius: 4)
                Spacer()
                if allUrls.count > 1 {
                    Button("切换线路 (\(routeIdx + 1)/\(allUrls.count))") {
                        routeIdx = (routeIdx + 1) % allUrls.count
                        startPlayback()
                    }
                    .font(.caption.bold())
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(.ultraThinMaterial, in: Capsule())
                    .foregroundStyle(.white)
                }
            }
            .padding(.horizontal, 18)
            .padding(.top, 14)
        }
        .onAppear { startPlayback() }
        .onDisappear { player?.pause() }
    }

    private func startPlayback() {
        guard routeIdx < allUrls.count, let u = URL(string: allUrls[routeIdx]) else { return }
        let p = AVPlayer(url: u)
        if item.resumeSeconds > 5 && !item.isLive {
            p.seek(to: CMTime(seconds: item.resumeSeconds, preferredTimescale: 600))
        }
        player = p
        p.play()
    }
}

struct LiveTVView: View {
    @EnvironmentObject var store: BestBoxStore
    @Environment(\.horizontalSizeClass) private var hSize
    @State private var selectedCat = "全部频道"
    @State private var loading = false
    @State private var playingItem: MediaItem?

    private var filtered: [MediaItem] {
        if selectedCat == "全部频道" { return store.liveChannels }
        return store.liveChannels.filter { $0.group == selectedCat }
    }

    var body: some View {
        let cols = Array(repeating: GridItem(.flexible(), spacing: 14), count: hSize == .regular ? 4 : 2)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(BestBoxStore.liveCategories, id: \.self) { cat in
                            Button {
                                withAnimation(.easeOut(duration: 0.2)) { selectedCat = cat }
                            } label: {
                                Text(cat)
                                    .font(.subheadline.bold())
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 9)
                                    .background(selectedCat == cat ? Color.white : Color.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
                                    .foregroundStyle(selectedCat == cat ? Color.black : Color.white)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(5)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
                }

                if loading && store.liveChannels.isEmpty {
                    ProgressView("正在同步 GitHub IPv4 高清电视台…")
                        .frame(maxWidth: .infinity, minHeight: 200)
                } else {
                    LazyVGrid(columns: cols, spacing: 14) {
                        ForEach(filtered) { ch in
                            Button { playingItem = ch } label: {
                                VStack(alignment: .leading, spacing: 8) {
                                    HStack {
                                        Text("IPv4 HD")
                                            .font(.caption2.bold())
                                            .padding(.horizontal, 7)
                                            .padding(.vertical, 3)
                                            .background(Color.green.opacity(0.25), in: Capsule())
                                            .foregroundStyle(Color.green)
                                        Spacer()
                                        if !ch.backupUrls.isEmpty {
                                            Text("\(ch.backupUrls.count + 1)线")
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                    Spacer()
                                    Text(ch.title)
                                        .font(.headline)
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                    Text(ch.group)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(14)
                                .frame(height: 112)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
                                .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.white.opacity(0.14), lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(Color(red: 0.04, green: 0.05, blue: 0.08).ignoresSafeArea())
        .navigationTitle("电视台")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { Task { await reload() } } label: { Image(systemName: "arrow.clockwise") }
            }
        }
        .task {
            if store.liveChannels.isEmpty { await reload() }
        }
        .fullScreenCover(item: $playingItem) { ch in
            VideoPlayerSheet(item: ch)
        }
    }

    private func reload() async {
        loading = true
        let list = await BestBoxAPI.fetchLiveChannels()
        store.liveChannels = list
        loading = false
    }
}

struct MediaLibraryView: View {
    @EnvironmentObject var store: BestBoxStore
    @Environment(\.horizontalSizeClass) private var hSize
    @State private var showMountSheet = false
    @State private var syncing = false
    @State private var errorMsg = ""

    var body: some View {
        let cols = Array(repeating: GridItem(.flexible(), spacing: 14), count: hSize == .regular ? 5 : 3)
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if store.mounts.isEmpty {
                    VStack(spacing: 14) {
                        Image(systemName: "film.stack")
                            .font(.system(size: 46))
                            .foregroundStyle(.blue)
                        Text("个人 4K 杜比影院媒体库")
                            .font(.title2.bold())
                            .foregroundStyle(.white)
                        Text("挂载你的 Emby / Jellyfin 媒体库，支持 iPhone 与 iPad 4K HDR / 杜比视界直连硬解与画中画播放。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button("挂载 Emby / Jellyfin") { showMountSheet = true }
                            .buttonStyle(.borderedProminent)
                    }
                    .padding(32)
                    .frame(maxWidth: .infinity)
                    .background(Color.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 20))
                } else {
                    if !store.resumeItems.isEmpty {
                        Text("继续观看").font(.title3.bold()).foregroundStyle(.white)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 14) {
                                ForEach(store.resumeItems) { it in
                                    NavigationLink(value: it) {
                                        ZStack(alignment: .bottomLeading) {
                                            AsyncImage(url: URL(string: it.backdrop.isEmpty ? it.poster : it.backdrop)) { img in
                                                img.resizable().scaledToFill()
                                            } placeholder: { Color.white.opacity(0.08) }
                                            .frame(width: hSize == .regular ? 280 : 220, height: hSize == .regular ? 158 : 124)
                                            .clipped()
                                            LinearGradient(colors: [.clear, .black.opacity(0.85)], startPoint: .center, endPoint: .bottom)
                                            Text(it.title)
                                                .font(.caption.bold())
                                                .foregroundStyle(.white)
                                                .lineLimit(1)
                                                .padding(10)
                                        }
                                        .clipShape(RoundedRectangle(cornerRadius: 14))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    Text("全部影片（\(store.libraryItems.count)）")
                        .font(.title3.bold())
                        .foregroundStyle(.white)

                    LazyVGrid(columns: cols, spacing: 16) {
                        ForEach(store.libraryItems) { it in
                            NavigationLink(value: it) {
                                PosterCard(item: it)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                if !errorMsg.isEmpty {
                    Text(errorMsg).font(.caption).foregroundStyle(.red)
                }
            }
            .padding(16)
        }
        .background(Color(red: 0.04, green: 0.05, blue: 0.08).ignoresSafeArea())
        .navigationTitle("媒体库")
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if syncing { ProgressView() }
                Button { Task { await syncAll() } } label: { Image(systemName: "arrow.clockwise") }
                Button { showMountSheet = true } label: { Image(systemName: "plus") }
            }
        }
        .sheet(isPresented: $showMountSheet) {
            AddEmbySheet { mount in
                store.mounts.append(mount)
                store.saveMounts()
                Task { await syncAll() }
            }
        }
        .task {
            if store.libraryItems.isEmpty && !store.mounts.isEmpty { await syncAll() }
        }
    }

    private func syncAll() async {
        syncing = true
        errorMsg = ""
        var items: [MediaItem] = []
        var resumes: [MediaItem] = []
        for idx in store.mounts.indices {
            do {
                let auth = try await BestBoxAPI.authenticateEmby(store.mounts[idx])
                store.mounts[idx] = auth
                let res = try await BestBoxAPI.syncEmby(mount: auth)
                items.append(contentsOf: res.items.map { store.applyOverride(to: $0) })
                resumes.append(contentsOf: res.resume.map { store.applyOverride(to: $0) })
            } catch {
                errorMsg = error.localizedDescription
            }
        }
        store.saveMounts()
        store.libraryItems = items
        store.resumeItems = resumes
        syncing = false
    }
}

struct VodSearchView: View {
    @Environment(\.horizontalSizeClass) private var hSize
    @State private var query = ""
    @State private var results: [MediaItem] = []
    @State private var searching = false

    var body: some View {
        let cols = Array(repeating: GridItem(.flexible(), spacing: 14), count: hSize == .regular ? 5 : 3)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 10) {
                    TextField("搜索 4K / 1080P 高清电影、美剧、动漫…", text: $query)
                        .textFieldStyle(.plain)
                        .padding(12)
                        .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
                        .foregroundStyle(.white)
                        .onSubmit { Task { await doSearch() } }
                    Button("搜索") { Task { await doSearch() } }
                        .buttonStyle(.borderedProminent)
                }

                if searching {
                    ProgressView("正在并发聚合 8 个高清片源…")
                        .frame(maxWidth: .infinity, minHeight: 160)
                } else {
                    LazyVGrid(columns: cols, spacing: 16) {
                        ForEach(results) { it in
                            NavigationLink(value: it) {
                                PosterCard(item: it)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(Color(red: 0.04, green: 0.05, blue: 0.08).ignoresSafeArea())
        .navigationTitle("高清影视搜索")
    }

    private func doSearch() async {
        searching = true
        results = await BestBoxAPI.searchVod(keyword: query)
        searching = false
    }
}

struct PosterCard: View {
    let item: MediaItem
    var body: some View {
        ZStack(alignment: .topTrailing) {
            AsyncImage(url: URL(string: item.poster)) { img in
                img.resizable().scaledToFill()
            } placeholder: {
                ZStack {
                    Color.white.opacity(0.08)
                    Text(item.title)
                        .font(.caption.bold())
                        .foregroundStyle(.secondary)
                        .padding(8)
                        .multilineTextAlignment(.center)
                }
            }
            .aspectRatio(2 / 3, contentMode: .fit)
            .clipped()
            if !item.rating.isEmpty {
                Text(item.rating)
                    .font(.caption2.bold())
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .background(.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 6))
                    .foregroundStyle(.yellow)
                    .padding(6)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .shadow(color: .black.opacity(0.4), radius: 8, y: 4)
    }
}

struct MediaDetailView: View {
    @EnvironmentObject var store: BestBoxStore
    let initialItem: MediaItem
    @State private var item: MediaItem
    @State private var episodes: [MediaItem] = []
    @State private var loadingEps = false
    @State private var playingItem: MediaItem?
    @State private var showEditMeta = false

    init(initialItem: MediaItem) {
        self.initialItem = initialItem
        _item = State(initialValue: initialItem)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                ZStack(alignment: .bottomLeading) {
                    AsyncImage(url: URL(string: item.backdrop.isEmpty ? item.poster : item.backdrop)) { img in
                        img.resizable().scaledToFill()
                    } placeholder: { Color.white.opacity(0.08) }
                    .frame(height: 360)
                    .clipped()
                    LinearGradient(colors: [.clear, Color(red: 0.04, green: 0.05, blue: 0.08)], startPoint: .center, endPoint: .bottom)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(item.title).font(.largeTitle.bold()).foregroundStyle(.white)
                        HStack(spacing: 10) {
                            if !item.year.isEmpty { Text(item.year) }
                            if !item.category.isEmpty { Text(item.category) }
                            if !item.rating.isEmpty { Text("★ \(item.rating)").foregroundStyle(.yellow) }
                        }
                        .font(.subheadline.bold())
                        .foregroundStyle(.white.opacity(0.85))
                        if !item.summary.isEmpty {
                            Text(item.summary).font(.footnote).foregroundStyle(.white.opacity(0.75)).lineLimit(3)
                        }
                        HStack(spacing: 12) {
                            Button {
                                if let first = episodes.first {
                                    store.remember(first)
                                    playingItem = first
                                } else if !item.url.isEmpty {
                                    store.remember(item)
                                    playingItem = item
                                }
                            } label: {
                                Label("立即播放", systemImage: "play.fill")
                                    .font(.headline)
                                    .padding(.horizontal, 22)
                                    .padding(.vertical, 11)
                                    .background(.white, in: Capsule())
                                    .foregroundStyle(.black)
                            }
                            Button("更改元数据") { showEditMeta = true }
                                .font(.subheadline.bold())
                                .padding(.horizontal, 16)
                                .padding(.vertical, 11)
                                .background(.ultraThinMaterial, in: Capsule())
                                .foregroundStyle(.white)
                        }
                    }
                    .padding(20)
                }

                VStack(alignment: .leading, spacing: 12) {
                    Text(episodes.count <= 1 ? "正片" : "选集（共 \(episodes.count) 集）")
                        .font(.headline)
                        .foregroundStyle(.white)
                    if loadingEps {
                        ProgressView()
                    } else {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(episodes) { ep in
                                    Button {
                                        store.remember(ep)
                                        playingItem = ep
                                    } label: {
                                        VStack(alignment: .leading, spacing: 6) {
                                            AsyncImage(url: URL(string: ep.poster.isEmpty ? item.backdrop : ep.poster)) { img in
                                                img.resizable().scaledToFill()
                                            } placeholder: { Color.white.opacity(0.08) }
                                            .frame(width: 210, height: 118)
                                            .clipShape(RoundedRectangle(cornerRadius: 12))
                                            Text(ep.title)
                                                .font(.caption.bold())
                                                .foregroundStyle(.white)
                                                .lineLimit(1)
                                        }
                                        .frame(width: 210)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .background(Color(red: 0.04, green: 0.05, blue: 0.08).ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .task {
            item = store.applyOverride(to: initialItem)
            await loadEpisodes()
        }
        .fullScreenCover(item: $playingItem) { ep in
            VideoPlayerSheet(item: ep)
        }
        .sheet(isPresented: $showEditMeta) {
            EditMetadataSheet(item: item) { ovr in
                store.setOverride(ovr, for: item)
                item = store.applyOverride(to: item)
            }
        }
    }

    private func loadEpisodes() async {
        loadingEps = true
        if item.source.hasPrefix("emby:") {
            let mid = String(item.source.dropFirst(5))
            if item.group == "series" || item.url.isEmpty,
               let m = store.mounts.first(where: { $0.id == mid }) {
                episodes = (try? await BestBoxAPI.loadEmbyEpisodes(mount: m, series: item)) ?? []
            } else {
                episodes = [item]
            }
        } else if !item.source.isEmpty {
            episodes = await BestBoxAPI.loadVodEpisodes(item: item)
        } else if !item.url.isEmpty {
            episodes = [item]
        }
        loadingEps = false
    }
}

struct EditMetadataSheet: View {
    @EnvironmentObject var store: BestBoxStore
    @Environment(\.dismiss) private var dismiss
    let item: MediaItem
    let onApply: (MetadataOverride) -> Void

    @State private var query: String = ""
    @State private var year: String = ""
    @State private var typeFilter: String = "all"
    @State private var candidates: [TmdbCandidate] = []
    @State private var searching = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                HStack(spacing: 8) {
                    TextField("片名", text: $query).textFieldStyle(.roundedBorder)
                    TextField("年份", text: $year).textFieldStyle(.roundedBorder).frame(width: 84)
                }
                Picker("类型", selection: $typeFilter) {
                    Text("全部").tag("all")
                    Text("剧集 TV").tag("tv")
                    Text("电影").tag("movie")
                }
                .pickerStyle(.segmented)
                Button("搜索 TMDB") { Task { await runSearch() } }
                    .buttonStyle(.borderedProminent)
                if store.tmdbApiKey.isEmpty {
                    Text("请先在「设置」中填入你的 TMDB API Key").font(.caption).foregroundStyle(.orange)
                }
                if searching { ProgressView() }
                List(candidates) { c in
                    Button {
                        onApply(MetadataOverride(
                            tmdbId: c.tmdbId, mediaType: c.mediaType, title: c.title,
                            year: c.year, rating: c.rating, poster: c.poster,
                            backdrop: c.backdrop, overview: c.overview
                        ))
                        dismiss()
                    } label: {
                        HStack(spacing: 12) {
                            AsyncImage(url: URL(string: c.poster)) { i in i.resizable().scaledToFill() } placeholder: { Color.gray.opacity(0.2) }
                                .frame(width: 48, height: 72)
                                .clipShape(RoundedRectangle(cornerRadius: 6))
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(c.mediaType == "tv" ? "剧集" : "电影")
                                        .font(.caption2.bold())
                                        .padding(.horizontal, 6).padding(.vertical, 2)
                                        .background(c.mediaType == "tv" ? Color.blue : Color.purple, in: Capsule())
                                        .foregroundStyle(.white)
                                    Text(c.title).font(.headline).lineLimit(1)
                                }
                                Text("\(c.year)  \(c.rating.isEmpty ? "" : "★ \(c.rating)")")
                                    .font(.caption).foregroundStyle(.secondary)
                                if !c.overview.isEmpty {
                                    Text(c.overview).font(.caption2).foregroundStyle(.secondary).lineLimit(2)
                                }
                            }
                        }
                    }
                }
            }
            .padding()
            .navigationTitle("更改元数据")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
            .onAppear {
                query = item.title
                year = item.year
                typeFilter = item.group == "series" ? "tv" : "all"
                Task { await runSearch() }
            }
        }
    }

    private func runSearch() async {
        searching = true
        candidates = await BestBoxAPI.searchTmdb(query: query, year: year, typeFilter: typeFilter, apiKey: store.tmdbApiKey)
        searching = false
    }
}

struct AddEmbySheet: View {
    @Environment(\.dismiss) private var dismiss
    let onAdd: (EmbyMount) -> Void
    @State private var name = "我的 Emby"
    @State private var url = "http://"
    @State private var username = ""
    @State private var password = ""
    @State private var token = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("Emby / Jellyfin 服务器") {
                    TextField("名称", text: $name)
                    TextField("服务器地址 (http://ip:8096)", text: $url).textInputAutocapitalization(.never)
                    TextField("用户名", text: $username).textInputAutocapitalization(.never)
                    SecureField("密码", text: $password)
                    TextField("或直接填写 API Key（可选）", text: $token).textInputAutocapitalization(.never)
                }
            }
            .navigationTitle("挂载媒体库")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onAdd(EmbyMount(name: name, url: url, username: username, password: password, token: token))
                        dismiss()
                    }
                    .disabled(url.count < 10)
                }
            }
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var store: BestBoxStore
    @State private var tmdbInput = ""

    var body: some View {
        Form {
            Section("已挂载媒体库") {
                if store.mounts.isEmpty {
                    Text("暂未挂载，请在「媒体库」右上角点击 ＋ 添加").foregroundStyle(.secondary)
                } else {
                    ForEach(store.mounts) { m in
                        VStack(alignment: .leading) {
                            Text(m.name).font(.headline)
                            Text(m.url).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .onDelete { idx in
                        store.mounts.remove(atOffsets: idx)
                        store.saveMounts()
                    }
                }
            }
            Section("TMDB 刮削与更改元数据") {
                TextField("输入 TMDB API Key", text: $tmdbInput).textInputAutocapitalization(.never)
                Button("保存 API Key") { store.saveTmdbKey(tmdbInput) }
            }
            Section("关于 BestBox") {
                LabeledContent("版本", value: "v3.9.0 (iOS / iPadOS)")
                LabeledContent("支持特性", value: "4K HDR · 杜比视界 · AirPlay · 画中画")
            }
        }
        .navigationTitle("设置")
        .onAppear { tmdbInput = store.tmdbApiKey }
    }
}
