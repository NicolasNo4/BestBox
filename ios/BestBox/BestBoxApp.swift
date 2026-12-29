import SwiftUI

enum BestBoxTab: String, CaseIterable, Identifiable {
    case live = "电视台"
    case library = "媒体库"
    case search = "高清搜索"
    case settings = "设置"

    var id: String { rawValue }
    var icon: String {
        switch self {
        case .live: return "tv"
        case .library: return "film.stack"
        case .search: return "magnifyingglass"
        case .settings: return "gearshape"
        }
    }
}

@main
struct BestBoxApp: App {
    @StateObject private var store = BestBoxStore()

    var body: some Scene {
        WindowGroup {
            RootAdaptiveView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
        }
    }
}

struct RootAdaptiveView: View {
    @Environment(\.horizontalSizeClass) private var hSize
    @State private var selectedTab: BestBoxTab? = .library
    @State private var phoneTab: BestBoxTab = .library

    var body: some View {
        if hSize == .regular {
            // iPad 宽屏原生 SplitView 侧边栏布局
            NavigationSplitView {
                List(BestBoxTab.allCases, selection: $selectedTab) { tab in
                    Label(tab.rawValue, systemImage: tab.icon)
                        .tag(tab)
                }
                .navigationTitle("BestBox")
            } detail: {
                NavigationStack {
                    tabContent(selectedTab ?? .library)
                        .navigationDestination(for: MediaItem.self) { item in
                            MediaDetailView(initialItem: item)
                        }
                }
            }
        } else {
            // iPhone 底部玻璃导航栏布局
            TabView(selection: $phoneTab) {
                ForEach(BestBoxTab.allCases) { tab in
                    NavigationStack {
                        tabContent(tab)
                            .navigationDestination(for: MediaItem.self) { item in
                                MediaDetailView(initialItem: item)
                            }
                    }
                    .tabItem { Label(tab.rawValue, systemImage: tab.icon) }
                    .tag(tab)
                }
            }
        }
    }

    @ViewBuilder
    private func tabContent(_ tab: BestBoxTab) -> some View {
        switch tab {
        case .live: LiveTVView()
        case .library: MediaLibraryView()
        case .search: VodSearchView()
        case .settings: SettingsView()
        }
    }
}
