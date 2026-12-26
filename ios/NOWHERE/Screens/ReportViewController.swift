import UIKit
import WebKit

/// Android ReportActivity.kt 대응: 기록 보고서 화면(ui/report.html)과 PDF 저장.
final class ReportViewController: WebScreenViewController {

    /// 보고서에 넣는 사진의 긴 변 최대 크기(px). Android REPORT_PHOTO_MAX_SIDE와 같다.
    private static let photoMaxSide = 1280

    private let movements: [MovementRecord]
    private let photos: [PhotoRecord]
    private let spinner = UIActivityIndicatorView(style: .large)

    /// day: "2026-12-24" 또는 "all". 기록이 없으면 nil.
    static func make(day: String) -> UIViewController? {
        var movements = MovementDatabase.shared.getAllRecords()
        var photos = PhotoDatabase.shared.getAll()
        if let range = UiData.dayRange(day) {
            movements = movements.filter { range.contains($0.timestamp) }
            photos = photos.filter { range.contains($0.timestamp) }
        }
        if movements.isEmpty && photos.isEmpty {
            Toast.show("보고서로 만들 기록이 없어요.", .long)
            return nil
        }
        return ReportViewController(movements: movements, photos: photos)
    }

    private init(movements: [MovementRecord], photos: [PhotoRecord]) {
        self.movements = movements
        self.photos = photos
        super.init(title: "기록 보고서", page: "report.html", fullScreen: false)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        onBridgeCall = { [weak self] method, _ in
            if method == "savePdf" { self?.createPdf() }
        }

        spinner.translatesAutoresizingMaskIntoConstraints = false
        spinner.accessibilityLabel = "보고서를 만드는 중"
        view.addSubview(spinner)
        NSLayoutConstraint.activate([
            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: view.centerYAnchor)
        ])
        spinner.startAnimating()

        // 사진을 줄이는 데 시간이 걸리므로 화면을 막지 않고 뒤에서 만든다
        let movements = self.movements
        let photos = self.photos
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let photoData = photos.map { photo -> [String: Any] in
                var item = UiData.photo(photo)
                item["img"] = UiData.imageDataUrl(photo.photoFileURL, maxSide: ReportViewController.photoMaxSide,
                                                  quality: 0.85) as Any? ?? NSNull()
                return item
            }
            let data: [String: Any] = ["moves": movements.map { UiData.move($0) }, "photos": photoData]
            // 분류 이름에 "</script>"가 있어도 페이지가 깨지지 않게 한다
            let json = Format.json(data).replacingOccurrences(of: "</", with: "<\\/")
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.spinner.stopAnimating()
                self.loadPage(replacing: "/*REPORT_DATA*/null", with: json)
            }
        }
    }

    /// Android createPdfFromWebView 대응: A4 크기로 나눈 PDF를 만들고 저장·공유·인쇄 창을 연다.
    private func createPdf() {
        guard presentedViewController == nil else { return }

        let renderer = UIPrintPageRenderer()
        renderer.addPrintFormatter(webView.viewPrintFormatter(), startingAtPageAt: 0)

        // A4: 595.2 x 841.8 pt, 여백 약 10mm
        let paper = CGRect(x: 0, y: 0, width: 595.2, height: 841.8)
        let printable = paper.insetBy(dx: 28, dy: 28)
        renderer.setValue(NSValue(cgRect: paper), forKey: "paperRect")
        renderer.setValue(NSValue(cgRect: printable), forKey: "printableRect")

        let pdfData = NSMutableData()
        UIGraphicsBeginPDFContextToData(pdfData, paper, nil)
        renderer.prepare(forDrawingPages: NSRange(location: 0, length: renderer.numberOfPages))
        for page in 0..<renderer.numberOfPages {
            UIGraphicsBeginPDFPage()
            renderer.drawPage(at: page, in: UIGraphicsGetPDFContextBounds())
        }
        UIGraphicsEndPDFContext()

        let fileName = "NOWHERE_Record_Report_\(Format.date(Storage.nowMillis(), "yyyyMMdd_HHmmss")).pdf"
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(fileName)
        do {
            try pdfData.write(to: url, options: .atomic)
        } catch {
            Toast.show("PDF를 만들 수 없어요.", .long)
            return
        }

        let activity = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        activity.popoverPresentationController?.sourceView = webView
        present(activity, animated: true)
    }
}
