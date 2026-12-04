# Otoha Mobile 🎧

在 Android 上搜索、收藏和播放来自 ASMR.one 与 ASMR18 的音声作品。

支持 **Android 8.0 及以上**。在发布页的 **Assets** 中下载 `Otoha-Mobile-vX.Y.Z.apk` 即可安装。[下载 APK](https://github.com/SiIverAsh/Otoha_mobile/releases)

打开「设置 → 版本更新」会自动检查 GitHub Release，预发布版会单独标注。
有新版本时点「下载并安装」，按 Android 提示确认即可覆盖更新并保留本机数据。
首次更新时，系统可能会要求允许 Otoha 安装应用。

## 🎵 功能描述

| 功能 | 用法 |
| --- | --- |
| 搜索与发现 | 「全局搜索」用同一个关键词查询两个音源，结果按音源独立翻页。在「发现」可同时选择多个标签，筛选同时符合这些标签的作品，也可以按声优或社团筛选，或直接粘贴 ASMR18 作品链接。 |
| 发售时间排序 | 在「发现」（含筛选结果）和「全局搜索」中，ASMR.one 可按发售时间从早到晚或从晚到早排列，翻页时沿用所选顺序。ASMR18 在线列表按站点默认顺序展示。「收藏」和「最近」也可以按发售时间排序，日期未知的作品在两种顺序下都排在最后。 |
| 作品推荐 | 「发现 → 猜你喜欢」根据收藏和点过的标签推荐两个音源的作品。应用在设备上计算 TF-IDF 和余弦相似度，推荐卡片会标明音源。 |
| 系列合集 | 发现首页、搜索、收藏和最近收听默认逐部显示作品。在「发现 → 系列」选择系列，或轻点作品详情页的「系列 · 系列名」标签，即可在唱片卡中浏览本页可见的同系列作品。点卡头可收起或展开，清除系列筛选后恢复普通作品列表。长按详情页的系列标签可复制系列名。ASMR18 提供站点系列目录，ASMR.one 会补查 DLsite 系列。 |
| 作品元数据 | 长按作品卡片可查看画师、剧本、声优等资料。画师取自上游的「插画」署名，多人署名会一并显示。轻点卡片仍可打开作品详情。 |
| 版本与队列 | 一部作品按目录提供多个版本时，选中的版本会独立排队，顺播时不会串到其他版本。点底部播放栏的曲名回到作品详情，点右侧上箭头展开播放器。 |
| 字幕与章节 | ASMR.one 音轨会自动匹配同目录下的同名字幕。ASMR18 优先用站点章节或作品说明中可确认适用版本的起始时间分轨。站点时间不足以分轨时，会尝试用 DLsite 曲目表与对应 HLS 的总时长校验后分轨。各版本单独排队，支持顺播和续听。整轨上的章节可在播放器中跳转，章节和队列的展开动画跟随系统设置。 |
| 后台与睡眠播放 | 支持 HLS 流式播放，切到其他应用也能继续听。播放器提供 0.75× 至 2× 倍速，睡眠定时可选 15、30 或 60 分钟，也可在播完当前音轨或当前作品时停止。 |
| 收藏与续听 | 在作品详情点「收藏」，以后可以从「收藏」页找到它。「最近 → 接着听」会恢复上次的队列、位置和倍速。播放中途断网时，播放器会等待重新联网后尝试续播。 |
| 累计收听时长 | 在「最近」页查看这台设备上的实际播放时间，后台播放也会计入。用 2× 听 10 分钟就记 10 分钟。暂停、缓冲和拖动跳过的片段不计入。 |

默认只显示明确标为全年龄的作品。「设置 → 显示受限和未分级作品」同时控制发现、搜索、收藏和续播入口。设置中也可以切换浅色、深色或跟随系统的主题。

ASMR.one 音轨只有编号时，打开详情会尝试从 DLsite 补全曲名。
每组音轨的编号和时长都匹配时才会显示官方曲名。

打开「无痕聆听」会暂停记录收听历史、时长、进度和标签访问，并隐藏猜你喜欢。关闭后重新选曲才恢复收听记录。
「设置 → 清除收听记录」也会将累计时长归零并清除标签访问记录。
收藏和标签访问记录保存在设备上，获取推荐候选时音源会收到用于筛选的标签。
播放仍需联网，音源和 CDN 仍会收到请求。
封面缓存可以在设置中单独清理。

## 🛠️ 如何开发

### 在本地运行

1. 克隆仓库，用 Android Studio 打开项目根目录。
2. 将 Gradle JDK 设为 **JDK 21**，在 SDK Manager 安装 **Android SDK Platform 36** 和 **Build Tools 35.0.0**。
3. 等待 Gradle 同步完成，选择 `app` 和一台 Android 8.0 及以上的设备或模拟器，点击 **Run**。

也可以从项目根目录使用 Gradle Wrapper 构建。命令行通过 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir` 定位 Android SDK，首次构建需要联网下载依赖。

```sh
./gradlew :app:assembleDebug
```

生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 从哪里改起

- **音源与字幕**　两个站点的请求、作品解析和字幕格式处理都在纯 Kotlin 的 `core` 模块，对应的 JVM 测试也在这里。[core 源码](core/src/main/) · [core 测试](core/src/test/)
- **界面与播放**　Compose 页面、Media3 后台播放服务、弱网恢复和本地收听记录在 `app` 模块。[app 源码](app/src/main/) · [app 单元测试](app/src/test/)

### 运行测试

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
python3 scripts/check-icu-regex.py
python3 -m unittest discover -s scripts -p 'test_*.py'
```

单元测试使用离线样例。正则兼容性检查使用系统 ICU，macOS 自带，Debian 或 Ubuntu 需安装 `libicu-dev`。要在设备上运行 Android 测试，启动模拟器或连接已授权的测试机，再执行 `./gradlew :app:connectedDebugAndroidTest`。[CI 工作流](.github/workflows/android.yml) · [音源验证记录](docs/source-validation.md) · [签名与发布说明](docs/releasing.md)

项目采用 **GPL-3.0-or-later**。部分音源和字幕解析规则及测试样例移植自 Otoha。[Otoha 原项目](https://github.com/SiIverAsh/Otoha) · [许可证](LICENSE) · [完整条款](COPYING) · [第三方来源说明](THIRD_PARTY_NOTICES.md)
