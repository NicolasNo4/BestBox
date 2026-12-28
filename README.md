<div align="center">

# BestBox（Google TV 风格大屏点播 & IPv6 高清直播）

### Material Design 3 视觉重构 · 自动切源容错 · GitHub IPv6 高清直播自动测活更新

[![Version](https://img.shields.io/badge/version-3.0.0--tv-4285F4?style=flat-square)](android/app/build.gradle)
[![Android TV](https://img.shields.io/badge/Android%20TV-5.0%2B-34A853?style=flat-square&logo=android&logoColor=white)](android/)
[![License](https://img.shields.io/badge/license-AGPL--3.0--or--later-EA4335?style=flat-square)](LICENSE)

</div>

---

## 核心升级亮点

- **全新 Google Material Design 3 / Google TV 视觉设计**
  - 全新四色几何棱镜 **BestBox** 应用图标（全密度方形 / 圆形 / Android 8+ 自适应矢量 / 16:9 Android TV 宽屏横幅 / Android 12+ 启动屏）。
  - Google TV 深曜石画布 (`#0E1117`) + 左侧悬浮导航轨 + Google Blue Tonal 胶囊按钮 + 冰白高亮聚焦环。
  - 影院级沉浸播放器重构：顶部自动识别 `4K UHD / 1080P HD` 分辨率徽标、`● LIVE` 红标、`IPv6` 绿标、四色 Material 缓冲环与一键「线路切换」。
- **彻底修复播放返回逻辑**
  - 按遥控器返回键立即同步停止并释放 ExoPlayer 与音频焦点，彻底解决后台继续播放与需要反复按返回键才能退出的问题。
- **播放源超时 / 异常自动跳转下一播放源**
  - 内置连接与缓冲超时看门狗（直播 9s / 点播 13s）。
  - 自动三级容错：同节目备用线路 → 点播自动跨源切换（续播当前进度） / 直播自动切至下一可用频道，同时顶部悬浮胶囊实时提示。
- **专属「IPv6 高清直播」栏目 + 启动自动测活去无效**
  - 直接聚合 GitHub 活跃 IPv6 高清直播仓库，自动归类五大高清分类：**CCTV 央视 / 各地卫视 / 地方频道 / 港澳台 / 国际高清**。
  - 每次打开 App 自动在后台拉取最新直播源、并发测活、自动移除失效源并加入新有效源，同一频道自动合并多条线路并按 IPv6 优先与最低延迟排序。

## 本地构建与安装

```bash
cd android
gradle testDebugUnitTest assembleDebug --no-daemon
adb connect <电视IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 开源协议与致谢

基于 LibreSpark/LibreTV、wangshaojie/LibreTV-App 与 winterren/BinTV-androidtv-app 衍生优化，遵循 **AGPL-3.0-or-later** 协议。
