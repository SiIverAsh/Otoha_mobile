import MetricKit
import Network
import OSLog
import OtohaKit
import UIKit
import UniformTypeIdentifiers

@main
@MainActor
final class AppDelegate: UIResponder, UIApplicationDelegate {
    private let audio = AudioPlayer()
    private let network = NWPathMonitor()

    // Keep the audio session alive if UIKit disconnects the window.
    fileprivate lazy var client: OtohaApp = {
        let app = OtohaApp(audio: audio, preview: previewCatalog)
        audio.onProgress = { [weak app] position, duration, active, audible in
            app?.progress(
                positionMs: position, durationMs: duration, playing: active, audible: audible)
        }
        audio.onError = { [weak app] message in app?.failed(message: message) }
        audio.onEnded = { [weak app] in app?.ended() }
        audio.onPrevious = { [weak app] in app?.previous() }
        audio.onNext = { [weak app] in app?.next() }

        network.pathUpdateHandler = { [weak app] path in
            let online = path.status == .satisfied
            Task { @MainActor in app?.setOnline(online: online) }
        }
        network.start(queue: .main)
        return app
    }()

    func applicationWillTerminate(_ application: UIApplication) {
        network.cancel()
        client.close()
    }

    // The smoke test renders through the same parser without contacting a host.
    private var previewCatalog: String? {
        #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--offline-preview") {
                return """
                    {"works":[
                      {"id":1,"age_category_string":"general","title":"落雨时分，海边的末班车","name":"水色放送室"},
                      {"id":2,"age_category_string":"general","title":"夏日庭院的风铃","name":"青葉音声"},
                      {"id":3,"age_category_string":"general","title":"夜读书店","name":"小灯社"},
                      {"id":4,"age_category_string":"general","title":"月光下的灯塔","name":"白波スタジオ"}
                    ]}
                    """
            }
        #endif
        return nil
    }
}

@MainActor
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private weak var client: OtohaApp?

    func scene(
        _ scene: UIScene,
        willConnectTo session: UISceneSession,
        options connectionOptions: UIScene.ConnectionOptions
    ) {
        guard let scene = scene as? UIWindowScene,
            let delegate = UIApplication.shared.delegate as? AppDelegate
        else { return }
        client = delegate.client
        let window = UIWindow(windowScene: scene)
        let writer = SceneFiles(window: window)
        window.rootViewController = delegate.client.viewController(writer: writer)
        self.window = window
        window.makeKeyAndVisible()
    }

    func sceneDidEnterBackground(_ scene: UIScene) {
        client?.checkpoint()
    }
}

extension AudioPlayer: @MainActor AudioOutput {
    func changeSpeed(speed: Float) {
        setSpeed(speed)
    }
}

/// Swift keeps the picker, protected staging file and callbacks in one scene.
@MainActor
private final class SceneFiles: NSObject, @MainActor NativeFiles, UIDocumentPickerDelegate {
    private enum Pending {
        case writing(URL, backup: Bool, completion: (String?) -> Void)
        case reading(maxBytes: Int, completion: (String?, String?) -> Void)
    }

    private weak var window: UIWindow?
    private var pending: Pending?

    init(window: UIWindow) {
        self.window = window
    }

    var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "未知"
    }

    func setAppearance(mode: String) {
        switch mode {
        case "DARK": window?.overrideUserInterfaceStyle = .dark
        case "LIGHT": window?.overrideUserInterfaceStyle = .light
        default: window?.overrideUserInterfaceStyle = .unspecified
        }
    }

    func doCopyDiagnostics() {
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "未知"
        let device = UIDevice.current
        var report = """
            Otoha 本地诊断
            应用版本：\(version) (\(build))
            型号：\(device.model)
            系统：\(device.systemName) \(device.systemVersion)
            报告只保存在本机，不会自动上传。
            """
        // Crash reasons and stack traces may contain personal data.
        let crashes = MXMetricManager.shared.pastDiagnosticPayloads.compactMap { payload in
            payload.crashDiagnostics?.last.map { (payload.timeStampEnd, $0) }
        }
        if let (date, crash) = crashes.max(by: { $0.0 < $1.0 }) {
            report += "\nMetricKit 报告时间（UTC）：\(date)"
            if let code = crash.exceptionType { report += "\n异常类型：\(code)" }
            if let signal = crash.signal { report += "\n信号：\(signal)" }
        } else {
            report += "\n系统暂未提供崩溃报告。"
        }
        UIPasteboard.general.setItems(
            [[UTType.utf8PlainText.identifier: report]], options: [.localOnly: true])
    }

    func save(json: String, backup: Bool, completion: @escaping (String?) -> Void) {
        guard pending == nil else {
            completion("请先完成上一次文件操作。")
            return
        }
        let timestamp = Int64(Date().timeIntervalSince1970 * 1_000)
        let kind = backup ? "backup" : "personal"
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent("otoha-\(kind)-\(timestamp).json")
        pending = .writing(file, backup: backup, completion: completion)
        Task {
            do {
                try await Self.write(json, to: file)
            } catch {
                finish(message: "导出失败，请检查剩余空间后重试。")
                return
            }
            present(UIDocumentPickerViewController(forExporting: [file], asCopy: true))
        }
    }

    func preserveLibrary(json: String, completion: @escaping (String?) -> Void) {
        Task {
            do {
                try await Self.archive(json)
                completion(nil)
            } catch {
                completion("无法在本机备份原始记录，已取消导入。请检查可用空间后重试。")
            }
        }
    }

    private nonisolated static func archive(_ json: String) async throws {
        let manager = FileManager.default
        let support = try manager.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil,
            create: true)
        var folder = support.appendingPathComponent("Recovery", isDirectory: true)
        try manager.createDirectory(at: folder, withIntermediateDirectories: true)
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try folder.setResourceValues(attributes)
        let file = folder.appendingPathComponent("otoha-library-\(UUID().uuidString).json")
        try await write(json, to: file)
    }

    func readBackup(maxBytes: Int32, completion: @escaping (String?, String?) -> Void) {
        guard pending == nil else {
            completion(nil, "请先完成上一次文件操作。")
            return
        }
        pending = .reading(maxBytes: Int(maxBytes), completion: completion)
        present(UIDocumentPickerViewController(forOpeningContentTypes: [.json, .plainText]))
    }

    private func present(_ picker: UIDocumentPickerViewController) {
        guard let presenter = window?.rootViewController,
            presenter.viewIfLoaded?.window != nil, presenter.presentedViewController == nil
        else {
            finish(message: "无法打开文件选择器，请返回设置重试。")
            return
        }
        picker.delegate = self
        presenter.present(picker, animated: true)
    }

    private nonisolated static func write(_ json: String, to file: URL) async throws {
        try Data(json.utf8).write(to: file, options: [.atomic, .completeFileProtection])
    }

    private nonisolated static func read(_ url: URL, maxBytes: Int) async throws -> String {
        let hasAccess = url.startAccessingSecurityScopedResource()
        defer {
            if hasAccess { url.stopAccessingSecurityScopedResource() }
        }
        // Let the Files provider download cloud documents before reading.
        let coordinator = NSFileCoordinator()
        var coordinationError: NSError?
        var result: Result<String, Error>?
        coordinator.coordinate(readingItemAt: url, options: [], error: &coordinationError) {
            local in
            result = Result { try readDocument(local, maxBytes: maxBytes) }
        }
        if let coordinationError { throw coordinationError }
        guard let result else { throw CocoaError(.fileReadUnknown) }
        return try result.get()
    }

    private nonisolated static func readDocument(_ url: URL, maxBytes: Int) throws -> String {
        let input = try FileHandle(forReadingFrom: url)
        defer {
            do {
                try input.close()
            } catch {
                Logger().warning("Backup close failed: \((error as NSError).code)")
            }
        }
        var bytes = Data()
        while bytes.count <= maxBytes {
            let count = min(64 * 1_024, maxBytes + 1 - bytes.count)
            guard let chunk = try input.read(upToCount: count), !chunk.isEmpty else { break }
            bytes.append(chunk)
        }
        guard bytes.count <= maxBytes else { throw CocoaError(.fileReadTooLarge) }
        guard let json = String(data: bytes, encoding: .utf8) else {
            throw CocoaError(.fileReadInapplicableStringEncoding)
        }
        return json
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        finish()
    }

    func documentPicker(
        _ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]
    ) {
        guard let url = urls.first, let pending else {
            finish()
            return
        }
        switch pending {
        case .writing(_, let backup, _):
            finish(message: backup ? "备份已导出" : "个人数据已导出")
        case .reading(let maxBytes, _):
            Task {
                do {
                    let json = try await Self.read(url, maxBytes: maxBytes)
                    finish(json: json)
                } catch CocoaError.fileReadTooLarge {
                    finish(message: "备份文件过大，请选择不超过 \(maxBytes / 1_048_576) MB 的文件。")
                } catch {
                    finish(message: "无法读取备份，请检查文件权限和 UTF-8 编码。")
                }
            }
        }
    }

    private func finish(json: String? = nil, message: String? = nil) {
        guard let pending else { return }
        self.pending = nil
        switch pending {
        case .reading(_, let completion):
            completion(json, message)
        case .writing(let file, _, let completion):
            do {
                try FileManager.default.removeItem(at: file)
            } catch CocoaError.fileNoSuchFile {
                // A failed atomic write may have left no file.
            } catch {
                Logger().warning("Export cleanup failed: \((error as NSError).code)")
            }
            completion(message)
        }
    }
}
