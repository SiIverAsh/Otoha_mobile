# iOS 测试与打包

[iOS 工作流](../.github/workflows/ios.yml) 在 Apple Silicon Mac 上测试 Compose 客户端，并为 iPhone 生成未签名的 Release IPA。
下载后需要自行签名才能安装到真机。
工作流不需要 Apple 证书，也不会提交到 TestFlight 或 App Store。

## 在 Mac 上运行

准备 Apple Silicon Mac、完整的 Xcode 26.4、iOS 模拟器和 JDK 21。
在仓库根目录执行以下命令，先运行共享测试，再打开 Xcode 工程。

```sh
./gradlew -p ios jvmTest iosSimulatorArm64Test
open ios/Otoha.xcodeproj
```

选择 **Otoha** 方案和 iPhone 模拟器，按 **Run**。
Xcode 在编译 Swift 前执行 `embedAndSignAppleFrameworkForXcode`，自动构建并链接静态框架 `OtohaKit`。
可以在 **Edit Scheme → Run → Arguments** 添加 `--offline-preview`，用 Debug 构建检查两个音源的目录、标签多选、收藏和日历空状态。
预览使用内置样例，不提供音频，不会写入本机资料库。
测试真实搜索、推荐、日历数据或播放前请移除该参数。
在真机上运行时，在 **Signing & Capabilities** 选择自己的开发团队，按需更换为该团队可用的 Bundle ID。

## 获取测试构建

推送涉及 `ios/`、Gradle Wrapper 或 iOS 工作流的改动，或为这些改动创建 PR，即可触发构建。
在 GitHub 的 **Actions → iOS** 打开对应提交的运行记录。
工作流文件进入默认分支后，还可以使用 **Run workflow** 手动选择分支。

工作流在 `macos-26` 上使用 Xcode 26.4 和 JDK 21，依次完成以下检查。

1. 在 JVM 和 iOS 模拟器上运行 Kotlin 测试，两端都必须实际执行测试用例。
2. 构建 Debug 应用并安装到 iPhone 模拟器，使用 `--offline-preview` 离线启动，10 秒后检查应用进程并截图。
3. 用 `iphoneos` SDK 归档 Release，核对 arm64 架构、目标平台、应用标识和构建号。
4. 将 `Payload/Otoha.app` 打成 IPA，检查压缩包和主程序内容并生成 SHA-256 校验文件。

**Artifacts** 中的 `ios-test-reports` 包含测试报告和启动截图，`ios-release-unsigned` 包含 IPA 和 `SHA256SUMS`。
两份产物均保留 14 天。
解压构建产物后，在包含 IPA 的目录运行 `shasum -a 256 -c SHA256SUMS` 校验下载内容。
启动检查无法覆盖真机播放、网络切换、耳机控制和锁屏续播，验收项见 [iOS 路线图](ios-roadmap.md)。

## 发布 iOS 预发布版

只有推送形如 `ios-vX.Y.Z` 的版本标签才会发布 GitHub 预发布版。
普通分支推送、PR 和手动构建只生成 Actions 产物。
工作流将标签中的版本号写入应用，使用本次运行编号作为构建号。
例如，确认当前提交就是要发布的版本，并且版本号尚未使用后，执行以下命令。

```sh
git tag ios-v0.1.0
git push origin refs/tags/ios-v0.1.0
```

发布任务仅在测试和打包通过后运行，写入前会复核 IPA 校验值和标签指向的提交。
预发布版附带 `Otoha-iOS-unsigned.ipa` 和 `SHA256SUMS`，不会成为仓库的 Latest 版本。
Android 版本号和签名配置保持独立。
