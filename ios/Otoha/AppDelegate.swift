import OtohaKit
import UIKit

@main
@MainActor
final class AppDelegate: UIResponder, UIApplicationDelegate {
    private let audio = AudioPlayer()

    // Keep the audio session alive if UIKit disconnects the window.
    fileprivate lazy var client: OtohaApp = {
        let app = OtohaApp(audio: audio, preview: previewCatalog)
        audio.onProgress = { [weak app] position, duration, active in
            app?.progress(positionMs: position, durationMs: duration, playing: active)
        }
        audio.onError = { [weak app] message in app?.failed(message: message) }
        audio.onEnded = { [weak app] in app?.ended() }
        audio.onPrevious = { [weak app] in app?.previous() }
        audio.onNext = { [weak app] in app?.next() }

        return app
    }()

    func applicationWillTerminate(_ application: UIApplication) {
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
        window.rootViewController = delegate.client.viewController()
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
