import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        // Android NowhereApp.onCreate 대응: 앱 시작 시 구독 상태 확인
        ProStore.shared.start()
        return true
    }

    func application(_ application: UIApplication,
                     configurationForConnecting connectingSceneSession: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: "Default", sessionRole: connectingSceneSession.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(_ scene: UIScene,
               willConnectTo session: UISceneSession,
               options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }

        let navigation = StatusBarNavigationController(rootViewController: MainViewController())
        navigation.navigationBar.prefersLargeTitles = false
        navigation.navigationBar.tintColor = UIColor(red: 0x12 / 255, green: 0x59 / 255, blue: 0xC3 / 255, alpha: 1)

        let window = UIWindow(windowScene: windowScene)
        // 화면이 밝은 바탕 하나로 만들어져 있어 어두운 모드에서도 밝게 둔다
        window.overrideUserInterfaceStyle = .light
        window.rootViewController = navigation
        window.makeKeyAndVisible()
        self.window = window
    }
}

/// 상태 표시줄 글자색을 지금 보이는 화면이 정하게 한다 (사진을 크게 볼 때는 흰색).
final class StatusBarNavigationController: UINavigationController {
    override var childForStatusBarStyle: UIViewController? {
        return topViewController
    }
}
