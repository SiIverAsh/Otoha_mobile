# Otoha Mobile 🎧

> **iOS 开发分支** · [测试与打包](docs/ios-release.md) · [开发路线图](docs/ios-roadmap.md) · [Android 主分支](https://github.com/SiIverAsh/Otoha_mobile/tree/main)
>
> iPhone 客户端使用 Compose Multiplatform 和 AVPlayer，支持 ASMR.one 与 ASMR18，默认仅显示全年龄作品。
> 在「发现」组合筛选标签、声优、社团和系列，在「日历」查看 DLsite 预告与关注更新。
> 「最近」提供续听和收听统计，「设置 → 个人数据」支持导出记录及恢复 iOS 备份。
> 在 macOS 上用 Xcode 打开 [ios/Otoha.xcodeproj](ios/Otoha.xcodeproj)，或从 Actions 下载未签名 IPA 并自行签名。

## Android 版

在 Android 上搜索、收藏和收听 ASMR.one 与 ASMR18 的音声作品。

**[下载 APK](https://github.com/SiIverAsh/Otoha_mobile/releases)** · Android 8.0 及以上 · 在线播放

在发布页的 **Assets** 中下载并安装 `Otoha-Mobile-vX.Y.Z.apk`。
安装后可在「设置 → 版本更新」中检查更新。

## 主要功能

| 功能 | 说明 |
| --- | --- |
| 搜索与筛选 | 搜索当前音源，切换音源时自动使用相同关键词。组合筛选遇到部分请求失败时，可单独重试失败的作品。 |
| 排序与翻页 | ASMR.one、收藏和最近收听可按发售时间排序，每页最多 30 部，点页码可跳转。 |
| 个性推荐 | 根据收藏和点过的标签，从两个音源推荐作品。在发现页恢复联网后自动补查缺失的推荐。 |
| 作品详情 | 查看创作人员和同系列作品，切换语言或音轨版本。 |
| 名称翻译（实验性） | 点作品详情页的 Google 翻译图标，翻译日文作品名、目录、版本和音轨名，再点可切回原文。 |
| 新作提醒 | 关注声优和社团，在「收藏 → 关注」查看新作。 |
| 播放控制 | 支持后台播放、0.75× 至 2× 倍速和睡眠定时。 |
| 字幕与章节 | 点击字幕或章节即可跳转，授权后还可跨应用显示悬浮字幕。临时断网导致字幕加载失败时，恢复联网后会重试。 |
| 收藏与播放列表 | 收藏喜欢的作品，用自定义播放列表按主题分组。 |
| 断点续听 | 在「最近 → 接着听」恢复上次的队列、进度和倍速。 |
| 收听统计 | 查看收听时长、活动热力图、每日明细和「声优与社团周榜」。 |

以上功能以 `main` 分支为准，各版本差异见[发布说明](https://github.com/SiIverAsh/Otoha_mobile/releases)。

发现和搜索按需请求当前页，最近访问的页面会暂存在内存中。
需要最新结果时，在发现页点「刷新」，或在搜索页再次提交相同关键词。
关注更新和播放地址刷新会直接查询服务器。

## 内容与隐私

默认只显示明确标为全年龄的作品。
可在「设置」中开启「显示受限和未分级作品」。

收藏、播放列表和收听记录保存在本机。
获取推荐时，应用会向音源发送用于筛选的标签。

在「设置 → 翻译设置」中可选 12 种目标语言，默认为简体中文。
确认翻译时，应用会通过非官方网页接口将当前作品的名称、目录、版本和音轨名称（含章节曲目）发送给 Google 翻译。
无痕模式下也会发送这些文字，不会上传音频或播放地址。
翻译过程中再点图标可取消请求。
译文仅在当前详情页临时保留，长按复制音轨名仍会得到原文。
此功能无需下载模型，遇到网络错误或限流时会保留原文。

开启「无痕聆听」后，应用会暂停记录收听历史、时长、进度和标签访问，并隐藏推荐。
关闭后，重新选曲才会恢复记录。
无痕期间播放仍需联网，封面也可能缓存在本机。

## 本地开发

用 Android Studio 打开项目根目录，将 Gradle JDK 设为 **JDK 21**。
通过 SDK Manager 安装 **Android SDK Platform 36** 和 **Build Tools 35.0.0**。
同步完成后，选择 `app` 模块和设备，点击 **Run**。

### 构建 APK

通过 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir` 指定 Android SDK 路径。
在项目根目录运行以下命令，首次构建需要联网下载依赖。

```sh
./gradlew :app:assembleDebug
```

生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 运行检查

正则兼容性检查需要系统 ICU，macOS 自带，Debian 和 Ubuntu 需安装 `libicu-dev`。

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebugAndroidTest
python3 scripts/check-icu-regex.py
python3 -m unittest discover -s scripts -p 'test_*.py'
```

运行设备测试时，先启动模拟器或连接已授权的设备，再执行 `./gradlew :app:connectedDebugAndroidTest`。

### 项目结构

- [core](core/src/main/) 负责音源请求、作品解析和字幕处理。[单元测试](core/src/test/)
- [app](app/src/main/) 包含 Compose 界面、Media3 播放服务和本地存储。[单元测试](app/src/test/)

[CI 工作流](.github/workflows/android.yml) · [音源验证记录](docs/source-validation.md) · [签名与发布](docs/releasing.md)

## 许可与来源

项目采用 [GPL-3.0-or-later](LICENSE)，完整条款见 [COPYING](COPYING)。
部分音源和字幕解析规则及测试样例移植自 [Otoha](https://github.com/SiIverAsh/Otoha)，详见[第三方来源说明](THIRD_PARTY_NOTICES.md)。
