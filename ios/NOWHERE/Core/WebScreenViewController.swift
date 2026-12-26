import UIKit
import WebKit

/// Android의 "WebView 하나를 화면에 꽉 채우는 Activity" 대응.
/// HTML 안에서 부르는 `Android.함수이름()` 호출을 iOS 네이티브 코드로 전달한다.
class WebScreenViewController: UIViewController, WKNavigationDelegate, WKUIDelegate {

    let webView: WKWebView
    private let page: String
    private let fullScreen: Bool

    /// 페이지가 `Android.xxx(...)`를 부르면 (함수 이름, 인자)로 호출된다.
    var onBridgeCall: ((String, [Any]) -> Void)?

    /// page: 화면 파일 이름 ("index.html"). fullScreen이면 상태 표시줄 아래까지 채운다.
    init(title: String?, page: String, fullScreen: Bool) {
        self.page = page
        self.fullScreen = fullScreen

        let configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true

        // window.Android 객체를 만들어 어떤 함수 이름이 불려도 iOS로 전달한다.
        let bridgeScript = """
        window.Android = new Proxy({}, {
            get: function(target, name) {
                return function() {
                    window.webkit.messageHandlers.Android.postMessage({
                        method: String(name),
                        args: Array.prototype.slice.call(arguments)
                    });
                };
            }
        });
        """
        configuration.userContentController.addUserScript(
            WKUserScript(source: bridgeScript, injectionTime: .atDocumentStart, forMainFrameOnly: true)
        )

        webView = WKWebView(frame: .zero, configuration: configuration)
        super.init(nibName: nil, bundle: nil)
        self.title = title

        configuration.userContentController.add(WeakScriptHandler(self), name: "Android")
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        webView.configuration.userContentController.removeScriptMessageHandler(forName: "Android")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white

        webView.navigationDelegate = self
        webView.uiDelegate = self
        // 상태 표시줄과 홈 표시줄 자리는 페이지가 직접 비워 둔다
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        webView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(webView)

        NSLayoutConstraint.activate([
            webView.topAnchor.constraint(equalTo: fullScreen ? view.topAnchor : view.safeAreaLayoutGuide.topAnchor),
            webView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            webView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: view.trailingAnchor)
        ])
    }

    /// 화면 파일을 띄운다. placeholder가 있으면 그 자리에 자료를 넣는다.
    func loadPage(replacing placeholder: String? = nil, with value: String = "") {
        var html = WebScreenViewController.html(page)
        if let placeholder = placeholder {
            html = html.replacingOccurrences(of: placeholder, with: value)
        }
        // 지도 서버(OpenStreetMap)가 요구하는 Referer가 나가도록 https 주소를 기준으로 연다
        webView.loadHTMLString(html, baseURL: URL(string: "https://nowhere.app/"))
    }

    /// 스타일, 스크립트, 글꼴을 모두 넣은 한 장짜리 HTML (Android UiPage.html 대응).
    /// 화면 파일은 두 앱이 app/src/main/assets/ui를 같이 쓴다.
    static func html(_ page: String) -> String {
        let folder = Bundle.main.bundleURL.appendingPathComponent("ui", isDirectory: true)
        func read(_ name: String) -> String {
            return (try? String(contentsOf: folder.appendingPathComponent(name), encoding: .utf8)) ?? ""
        }
        func inline(_ html: String, _ pattern: String, _ make: (String) -> String) -> String {
            guard let regex = try? NSRegularExpression(pattern: pattern) else { return html }
            let result = NSMutableString(string: html)
            let matches = regex.matches(in: html, range: NSRange(location: 0, length: result.length))
            for match in matches.reversed() {
                let name = (html as NSString).substring(with: match.range(at: 1))
                result.replaceCharacters(in: match.range, with: make(name))
            }
            return result as String
        }

        let font = (try? Data(contentsOf: folder.appendingPathComponent("font.woff2")))?.base64EncodedString() ?? ""
        var html = read(page)
        html = inline(html, "<link rel=\"stylesheet\" href=\"([^\"]+)\">") { name in
            let css = read(name).replacingOccurrences(of: "url(font.woff2)",
                                                      with: "url(data:font/woff2;base64,\(font))")
            return "<style>\(css)</style>"
        }
        return inline(html, "<script src=\"([^\"]+)\"></script>") { "<script>\(read($0))</script>" }
    }

    /// Android webView.evaluateJavascript(...) 대응
    func evaluate(_ script: String) {
        webView.evaluateJavaScript(script, completionHandler: nil)
    }

    // MARK: - WKNavigationDelegate

    // 지도 저작권 표시 같은 바깥 링크는 브라우저로 연다
    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if navigationAction.navigationType == .linkActivated, let url = navigationAction.request.url {
            UIApplication.shared.open(url)
            decisionHandler(.cancel)
        } else {
            decisionHandler(.allow)
        }
    }

    // MARK: - WKUIDelegate (페이지의 alert() 표시)

    func webView(_ webView: WKWebView,
                 runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping () -> Void) {
        let alert = UIAlertController(title: nil, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "확인", style: .default) { _ in completionHandler() })
        present(alert, animated: true)
    }

    fileprivate func handleBridgeMessage(_ body: Any) {
        guard let dict = body as? [String: Any],
              let method = dict["method"] as? String else { return }
        let args = dict["args"] as? [Any] ?? []
        onBridgeCall?(method, args)
    }
}

/// WKUserContentController가 뷰 컨트롤러를 강하게 잡아 메모리가 새지 않도록 한다.
private final class WeakScriptHandler: NSObject, WKScriptMessageHandler {
    weak var target: WebScreenViewController?

    init(_ target: WebScreenViewController) {
        self.target = target
    }

    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage) {
        target?.handleBridgeMessage(message.body)
    }
}
