import UIKit
import ImageIO

/// 화면(app/src/main/assets/ui)에 넘기는 자료를 만든다. Android UiData.kt, PhotoImages.kt와 같은 모양이다.
enum UiData {

    /// 기록 날짜는 휴대폰의 달력 설정과 관계없이 서기로 적는다
    private static let calendar = Calendar(identifier: .gregorian)

    /// 날짜("2026-12-24")의 첫 시각과 마지막 시각(ms). "all"이거나 잘못된 값이면 nil.
    static func dayRange(_ day: String) -> ClosedRange<Int64>? {
        let parts = day.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3,
              let start = calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2])),
              let end = calendar.date(byAdding: .day, value: 1, to: start) else { return nil }
        return Int64(start.timeIntervalSince1970 * 1000)...(Int64(end.timeIntervalSince1970 * 1000) - 1)
    }

    /// 날짜별 위치 기록 수(m)와 사진 수(p)
    static func days(movements: [MovementRecord], photos: [PhotoRecord]) -> [String: [String: Int]] {
        var result: [String: [String: Int]] = [:]
        func count(_ times: [Int64], _ key: String) {
            // 기록이 시간순이라 날짜가 바뀔 때만 달력을 계산한다
            var range: ClosedRange<Int64>?
            var day = ""
            for time in times {
                if range?.contains(time) != true {
                    day = dayOf(time)
                    range = dayRange(day)
                }
                result[day, default: ["m": 0, "p": 0]][key, default: 0] += 1
            }
        }
        count(movements.map { $0.timestamp }, "m")
        count(photos.map { $0.timestamp }, "p")
        return result
    }

    private static func dayOf(_ time: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(time) / 1000)
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    static func move(_ record: MovementRecord) -> [Any] {
        return [record.timestamp, record.latitude, record.longitude, record.transportMode, record.accuracy]
    }

    static func photo(_ record: PhotoRecord) -> [String: Any] {
        return [
            "id": record.id,
            "time": record.timestamp,
            "lat": record.latitude,
            "lng": record.longitude,
            "alt": record.altitude,
            "acc": record.locationAccuracy,
            "az": record.azimuth,
            "dacc": record.directionAccuracy,
            "mode": record.transportMode,
            "cat": PhotoCategoryStore.shared.category(of: record.id) as Any? ?? NSNull()
        ]
    }

    /// 자바스크립트에 넣을 문자열 (따옴표 포함)
    static func quote(_ text: String) -> String {
        return Format.json([text]) + "[0]"
    }

    /// 사진을 긴 변이 maxSide 이하가 되게 줄여 data URL로 만든다. 읽을 수 없으면 nil.
    /// 원본을 그대로 쓰면 사진이 많을 때 메모리가 부족해 앱이 꺼진다.
    static func imageDataUrl(_ url: URL, maxSide: Int, quality: CGFloat = 0.82) -> String? {
        return autoreleasepool {
            guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: maxSide
            ]
            guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
                  let data = UIImage(cgImage: image).jpegData(compressionQuality: quality) else { return nil }
            return "data:image/jpeg;base64," + data.base64EncodedString()
        }
    }
}
