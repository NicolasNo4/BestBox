<div align="center">

# BestBox（Apple TV+ 玻璃质感 & Disney+ 侧栏大屏影院）

### 极简扁平 `BEST` 图标 · Apple TV+ 液态毛玻璃界面 · Disney+ 可展开侧栏 · 纯 IPv4 高清「电视台」自动测活

[![Version](https://img.shields.io/badge/version-3.1.0--tv-0A84FF?style=flat-square)](android/app/build.gradle)
[![Android TV](https://img.shields.io/badge/Android%20TV-5.0%2B-30D158?style=flat-square&logo=android&logoColor=white)](android/)
[![License](https://img.shields.io/badge/license-AGPL--3.0--or--later-FF453A?style=flat-square)](LICENSE)

</div>

---

## 核心特性（v3.1.0-tv）

- **极简扁平 `BEST` 品牌图标与 16:9 TV 横幅**
  - 哑光深邃黑底 + 几何粗体 `BEST` 字标 + 冰蓝短条点缀，清爽克制，覆盖全密度方形/圆形/自适应矢量与 Android TV 横幅。
- **Apple TV+ 液态玻璃质感界面**
  - 深邃午夜影院渐变画布 + 半透明烟熏磨砂玻璃容器 + 1dp 镜面高光描边 + 标志性纯白磨砂聚焦胶囊。
  - 首页顶部新增 **Apple TV+ 液态玻璃精选 Hero 横幅**，一键直达点播或「电视台」。
  - **Apple TV+ 悬浮毛玻璃播放控制坞**：顶部悬浮毛玻璃信息条（`● LIVE`、`IPv4 HD`、线路、自动识别 `4K UHD / 1080P HD`）、纯净磨砂白进度条与居中四边留空悬浮控制坞。
- **Disney+ 经典可展开毛玻璃侧边栏**
  - 左侧悬浮毛玻璃导航轨配 Disney+ 标志性左侧发光指示竖条：焦点在侧栏时展开显示图标 + 文字，进入内容区后自动收起为极简图标栏，把最大视野留给影片画面。
  - 精简为 6 个一级栏目：**首页 / 电影 / 剧集 / 电视台 / 搜索 / 我的**。
- **统一纯 IPv4 高清「电视台」+ 每次启动自动测活去无效**
  - 专为关闭 IPv6 的家庭宽带（如观看 Netflix 关闭 IPv6）打造，严格过滤纯 IPv6 字面量地址，仅收录高可达率 **IPv4 高清直播源**。
  - 聚合 GitHub 活跃 IPv4 仓库（`alantang1977/iptv_api`、`suxuang/myIPTV`、`Guovin/iptv-api`、`live.zbds.top`、`ChinaIPTV`、`aptv`、`iptv-org`），自动归类 **CCTV 央视 / 各地卫视 / 地方频道 / 港澳台 / 国际高清**。
  - 每次打开 App 自动后台更新并并发测活：自动剔除失效源、加入最新有效源、按最低延迟排序并归并多条备援线路。
- **彻底修复播放返回逻辑 & 超时自动切源**
  - 按一次返回键立即同步停止并释放 ExoPlayer 与音频焦点，绝不后台残留播放，无需重复按返回键。
  - 内置连接与缓冲超时看门狗（直播 9s/11s、点播 13s/16s），超时或异常自动依次切换同频道备用线路 → 点播自动跨源续播 / 直播自动切台。

## 本地构建

```bash
cd android
gradle testDebugUnitTest assembleRelease --no-daemon
```

## 开源协议与致谢

基于 LibreSpark/LibreTV、wangshaojie/LibreTV-App 与 winterren/BinTV-androidtv-app 衍生优化，遵循 **AGPL-3.0-or-later** 协议。
