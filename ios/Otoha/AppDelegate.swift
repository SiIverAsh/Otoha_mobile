import OtohaKit
import UIKit

@main
@MainActor
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    private let audio = AudioPlayer()
    private var client: OtohaApp?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        let app = OtohaApp(audio: audio, preview: previewCatalog)
        client = app
        audio.onProgress = { [weak app] position, duration, active in
            app?.progress(positionMs: position, durationMs: duration, playing: active)
        }
        audio.onError = { [weak app] message in app?.failed(message: message) }
        audio.onEnded = { [weak app] in app?.ended() }
        audio.onPrevious = { [weak app] in app?.previous() }
        audio.onNext = { [weak app] in app?.next() }

        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = app.viewController()
        self.window = window
        window.makeKeyAndVisible()
        return true
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        client?.checkpoint()
    }

    func applicationWillTerminate(_ application: UIApplication) {
        client?.close()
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

extension AudioPlayer: AudioOutput {
    func changeSpeed(speed: Float) {
        setSpeed(speed)
    }
}
