import UIKit

/// 사진 보내기 (Android PhotoShare.kt 대응)
enum PhotoSharing {

    static func share(from controller: UIViewController, records: [PhotoRecord], includeInfo: Bool, sourceView: UIView) {
        var items: [Any] = records
            .map { $0.photoFileURL }
            .filter { FileManager.default.fileExists(atPath: $0.path) }

        guard !items.isEmpty else {
            Toast.show("보낼 사진 파일을 찾을 수 없어요.", .long)
            return
        }
        if includeInfo {
            items.append(infoText(records))
        }

        let activity = UIActivityViewController(activityItems: items, applicationActivities: nil)
        activity.popoverPresentationController?.sourceView = sourceView
        activity.popoverPresentationController?.sourceRect = sourceView.bounds
        controller.present(activity, animated: true)
    }

    static func infoText(_ records: [PhotoRecord]) -> String {
        let store = PhotoCategoryStore.shared
        let sorted = records.sorted { $0.timestamp < $1.timestamp }
        let parts = sorted.enumerated().map { index, record -> String in
            let lat = Format.fixed(record.latitude, 6)
            let lng = Format.fixed(record.longitude, 6)
            let category = store.category(of: record.id) ?? PhotoCategoryStore.unassigned
            let head = records.count > 1 ? "[\(index + 1)] " : ""
            return "\(head)촬영시각: \(Format.date(record.timestamp, "yyyy년 MM월 dd일 HH:mm"))\n"
                + "분류: \(category)\n"
                + "위치: \(lat), \(lng) (±\(Format.int(record.locationAccuracy))m)\n"
                + "지도: https://maps.google.com/?q=\(lat),\(lng)"
        }
        return parts.joined(separator: "\n\n") + "\n\nNOWHERE로 기록한 사진입니다."
    }
}
