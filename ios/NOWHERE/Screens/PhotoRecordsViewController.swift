import UIKit
import ImageIO

/// Android PhotoRecordsActivity.kt 대응: 촬영 사진 목록, 크게 보기, 사진 보내기, 카테고리 정리.
final class PhotoRecordsViewController: UIViewController {

    private static let filterAll = "__all__"

    private let photoDatabase = PhotoDatabase.shared
    private let categoryStore = PhotoCategoryStore.shared

    // 현재 보고 있는 카테고리(전체 / 카테고리 이름 / 분류 안 됨)
    private var filter = PhotoRecordsViewController.filterAll

    // 여러 장 선택 모드
    private var selecting = false
    private var selectedIds = Set<String>()

    private let scrollView = UIScrollView()
    private let stack = UIStackView()
    private let selectionBar = UIStackView()
    private var selectionBarHeight: NSLayoutConstraint!

    private let accent = UIColor(red: 21 / 255, green: 101 / 255, blue: 192 / 255, alpha: 1)
    private let textColor = UIColor(red: 40 / 255, green: 45 / 255, blue: 50 / 255, alpha: 1)

    override func viewDidLoad() {
        super.viewDidLoad()
        title = "촬영 사진 기록"
        view.backgroundColor = UIColor(red: 245 / 255, green: 247 / 255, blue: 249 / 255, alpha: 1)

        scrollView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(scrollView)

        stack.axis = .vertical
        stack.spacing = 0
        stack.translatesAutoresizingMaskIntoConstraints = false
        scrollView.addSubview(stack)

        selectionBar.axis = .horizontal
        selectionBar.spacing = 10
        selectionBar.distribution = .fillEqually
        selectionBar.isLayoutMarginsRelativeArrangement = true
        selectionBar.layoutMargins = UIEdgeInsets(top: 8, left: 16, bottom: 8, right: 16)
        selectionBar.backgroundColor = .white
        selectionBar.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(selectionBar)
        selectionBarHeight = selectionBar.heightAnchor.constraint(equalToConstant: 0)

        NSLayoutConstraint.activate([
            scrollView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            scrollView.bottomAnchor.constraint(equalTo: selectionBar.topAnchor),
            scrollView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: view.trailingAnchor),

            selectionBar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            selectionBar.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            selectionBar.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
            selectionBarHeight,

            stack.topAnchor.constraint(equalTo: scrollView.contentLayoutGuide.topAnchor, constant: 16),
            stack.bottomAnchor.constraint(equalTo: scrollView.contentLayoutGuide.bottomAnchor, constant: -16),
            stack.leadingAnchor.constraint(equalTo: scrollView.frameLayoutGuide.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: scrollView.frameLayoutGuide.trailingAnchor, constant: -16)
        ])

        render()
    }

    /// 화면 전체를 현재 상태(필터·선택)에 맞게 다시 그린다.
    private func render() {
        stack.arrangedSubviews.forEach { $0.removeFromSuperview() }
        selectionBar.arrangedSubviews.forEach { $0.removeFromSuperview() }

        let allRecords = photoDatabase.getAll().sorted { $0.timestamp > $1.timestamp }
        let categories = categoryStore.categories()

        // 지워진 카테고리를 보고 있었다면 전체로 돌아간다
        if filter != Self.filterAll && filter != PhotoCategoryStore.unassigned && !categories.contains(filter) {
            filter = Self.filterAll
        }

        let records = allRecords.filter { matchesFilter($0) }
        selectedIds = selectedIds.intersection(Set(allRecords.map { $0.id }))

        let titleLabel = makeLabel("촬영 사진 기록", size: 26,
                                   color: UIColor(red: 25 / 255, green: 35 / 255, blue: 45 / 255, alpha: 1))
        stack.addArrangedSubview(titleLabel)
        stack.setCustomSpacing(4, after: titleLabel)

        let countText = filter == Self.filterAll
            ? "저장된 현장 사진 \(allRecords.count)장"
            : "'\(filter)' 사진 \(records.count)장 · 전체 \(allRecords.count)장"
        let countLabel = makeLabel(countText, size: 15, color: .darkGray)
        stack.addArrangedSubview(countLabel)
        stack.setCustomSpacing(12, after: countLabel)

        if !allRecords.isEmpty {
            let toolbar = makeToolbar(visibleRecords: records)
            stack.addArrangedSubview(toolbar)
            stack.setCustomSpacing(12, after: toolbar)

            let chips = makeFilterChips(allRecords: allRecords, categories: categories)
            stack.addArrangedSubview(chips)
            stack.setCustomSpacing(16, after: chips)
        }

        if allRecords.isEmpty {
            stack.addArrangedSubview(makeEmpty("아직 촬영된 사진이 없습니다.\n\n홈 화면에서 '현장 사진 촬영'을 선택해 사진을 기록해 주세요."))
        } else if records.isEmpty {
            stack.addArrangedSubview(makeEmpty("이 카테고리에는 아직 사진이 없습니다.\n\n사진 아래 '카테고리' 버튼으로 옮길 수 있습니다."))
        } else {
            for record in records {
                stack.addArrangedSubview(makeCard(record))
            }
        }

        if selecting {
            let chosen = allRecords.filter { selectedIds.contains($0.id) }
            selectionBar.addArrangedSubview(makeButton("\(chosen.count)장 보내기", primary: true) { [weak self] button in
                guard let self = self else { return }
                PhotoSharing.askAndShare(from: self, records: chosen, sourceView: button)
            })
            selectionBar.addArrangedSubview(makeButton("카테고리 옮기기", primary: false) { [weak self] button in
                guard let self = self else { return }
                if chosen.isEmpty {
                    Toast.show("옮길 사진을 선택해 주세요.", .short)
                    return
                }
                PhotoCategoryDialogs.pick(from: self, title: "\(chosen.count)장을 어느 카테고리로 옮길까요?",
                                          current: nil, allowSkip: false, sourceView: button) { category in
                    self.categoryStore.setCategory(chosen.map { $0.id }, category)
                    self.selecting = false
                    self.selectedIds.removeAll()
                    self.render()
                }
            })
            selectionBarHeight.constant = 64
        } else {
            selectionBarHeight.constant = 0
        }
    }

    private func matchesFilter(_ record: PhotoRecord) -> Bool {
        let category = categoryStore.category(of: record.id)
        switch filter {
        case Self.filterAll: return true
        case PhotoCategoryStore.unassigned: return category == nil
        default: return category == filter
        }
    }

    private func makeLabel(_ text: String, size: CGFloat, color: UIColor) -> UILabel {
        let label = UILabel()
        label.text = text
        label.font = .systemFont(ofSize: size)
        label.textColor = color
        label.numberOfLines = 0
        return label
    }

    private func makeEmpty(_ message: String) -> UIView {
        let empty = makeLabel(message, size: 17, color: .gray)
        empty.textAlignment = .center
        let wrapper = UIView()
        empty.translatesAutoresizingMaskIntoConstraints = false
        wrapper.addSubview(empty)
        NSLayoutConstraint.activate([
            empty.topAnchor.constraint(equalTo: wrapper.topAnchor, constant: 60),
            empty.bottomAnchor.constraint(equalTo: wrapper.bottomAnchor, constant: -60),
            empty.leadingAnchor.constraint(equalTo: wrapper.leadingAnchor, constant: 10),
            empty.trailingAnchor.constraint(equalTo: wrapper.trailingAnchor, constant: -10)
        ])
        return wrapper
    }

    private func makeButton(_ title: String, primary: Bool, action: @escaping (UIButton) -> Void) -> UIButton {
        let button = ClosureButton(type: .system)
        button.setTitle(title, for: .normal)
        button.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        button.layer.cornerRadius = 10
        if primary {
            button.backgroundColor = accent
            button.setTitleColor(.white, for: .normal)
        } else {
            button.backgroundColor = UIColor(red: 232 / 255, green: 236 / 255, blue: 240 / 255, alpha: 1)
            button.setTitleColor(textColor, for: .normal)
        }
        button.heightAnchor.constraint(greaterThanOrEqualToConstant: 44).isActive = true
        button.onTap = action
        return button
    }

    /// "여러 장 선택" / "카테고리 관리" 버튼 줄
    private func makeToolbar(visibleRecords: [PhotoRecord]) -> UIView {
        let row = UIStackView()
        row.axis = .horizontal
        row.spacing = 10
        row.distribution = .fillEqually

        if selecting {
            row.addArrangedSubview(makeButton("전체 선택", primary: false) { [weak self] _ in
                guard let self = self else { return }
                let ids = Set(visibleRecords.map { $0.id })
                if ids.isSubset(of: self.selectedIds) {
                    self.selectedIds.subtract(ids)
                } else {
                    self.selectedIds.formUnion(ids)
                }
                self.render()
            })
            row.addArrangedSubview(makeButton("선택 취소", primary: false) { [weak self] _ in
                self?.selecting = false
                self?.selectedIds.removeAll()
                self?.render()
            })
        } else {
            row.addArrangedSubview(makeButton("여러 장 선택", primary: false) { [weak self] _ in
                self?.selecting = true
                self?.selectedIds.removeAll()
                self?.render()
            })
            row.addArrangedSubview(makeButton("카테고리 관리", primary: false) { [weak self] button in
                guard let self = self else { return }
                PhotoCategoryDialogs.manage(from: self, sourceView: button) { [weak self] in self?.render() }
            })
        }
        return row
    }

    /// 전체 · 카테고리들 · 분류 안 됨 필터 버튼 (가로로 밀어서 보기)
    private func makeFilterChips(allRecords: [PhotoRecord], categories: [String]) -> UIView {
        var counts: [String?: Int] = [:]
        for record in allRecords {
            counts[categoryStore.category(of: record.id), default: 0] += 1
        }

        let chips = UIStackView()
        chips.axis = .horizontal
        chips.spacing = 8
        chips.translatesAutoresizingMaskIntoConstraints = false

        func addChip(_ label: String, key: String, count: Int) {
            let selected = filter == key
            let chip = ClosureButton(type: .system)
            chip.setTitle("\(label) \(count)", for: .normal)
            chip.titleLabel?.font = .systemFont(ofSize: 15, weight: selected ? .bold : .regular)
            chip.setTitleColor(selected ? .white : textColor, for: .normal)
            chip.backgroundColor = selected ? accent : .white
            chip.layer.cornerRadius = 17
            chip.layer.borderWidth = 1
            chip.layer.borderColor = (selected ? accent : UIColor(red: 205 / 255, green: 210 / 255, blue: 215 / 255, alpha: 1)).cgColor
            chip.contentEdgeInsets = UIEdgeInsets(top: 7, left: 16, bottom: 7, right: 16)
            chip.onTap = { [weak self] _ in
                self?.filter = key
                self?.render()
                self?.scrollView.setContentOffset(.zero, animated: false)
            }
            chips.addArrangedSubview(chip)
        }

        addChip("전체", key: Self.filterAll, count: allRecords.count)
        for category in categories {
            addChip(category, key: category, count: counts[category] ?? 0)
        }
        let unassigned = counts[String?.none] ?? 0
        if unassigned > 0 || filter == PhotoCategoryStore.unassigned {
            addChip(PhotoCategoryStore.unassigned, key: PhotoCategoryStore.unassigned, count: unassigned)
        }

        let scroller = UIScrollView()
        scroller.showsHorizontalScrollIndicator = false
        scroller.addSubview(chips)
        NSLayoutConstraint.activate([
            chips.topAnchor.constraint(equalTo: scroller.contentLayoutGuide.topAnchor),
            chips.bottomAnchor.constraint(equalTo: scroller.contentLayoutGuide.bottomAnchor),
            chips.leadingAnchor.constraint(equalTo: scroller.contentLayoutGuide.leadingAnchor),
            chips.trailingAnchor.constraint(equalTo: scroller.contentLayoutGuide.trailingAnchor),
            chips.heightAnchor.constraint(equalTo: scroller.frameLayoutGuide.heightAnchor),
            scroller.heightAnchor.constraint(equalToConstant: 36)
        ])
        return scroller
    }

    private func makeCard(_ record: PhotoRecord) -> UIView {
        let card = UIStackView()
        card.axis = .vertical
        card.spacing = 10
        card.backgroundColor = .white
        card.isLayoutMarginsRelativeArrangement = true
        card.layoutMargins = UIEdgeInsets(top: 10, left: 10, bottom: 10, right: 10)

        let isSelected = selectedIds.contains(record.id)

        let imageView = UIImageView(image: thumbnail(record.photoFileURL, maxPixel: 1000))
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        imageView.backgroundColor = .lightGray
        imageView.heightAnchor.constraint(equalToConstant: 260).isActive = true
        imageView.isUserInteractionEnabled = true
        imageView.alpha = (selecting && !isSelected) ? 0.55 : 1
        imageView.addGestureRecognizer(PhotoTapGesture(record: record, target: self, action: #selector(photoTapped(_:))))

        if selecting {
            let check = UIImageView(image: UIImage(systemName: isSelected ? "checkmark.circle.fill" : "circle"))
            check.tintColor = isSelected ? accent : .white
            check.backgroundColor = UIColor(white: 1, alpha: isSelected ? 0.9 : 0.35)
            check.layer.cornerRadius = 16
            check.translatesAutoresizingMaskIntoConstraints = false
            imageView.addSubview(check)
            NSLayoutConstraint.activate([
                check.topAnchor.constraint(equalTo: imageView.topAnchor, constant: 10),
                check.trailingAnchor.constraint(equalTo: imageView.trailingAnchor, constant: -10),
                check.widthAnchor.constraint(equalToConstant: 32),
                check.heightAnchor.constraint(equalToConstant: 32)
            ])
        }
        card.addArrangedSubview(imageView)

        let category = categoryStore.category(of: record.id)
        let badge = makeLabel("🏷  \(category ?? PhotoCategoryStore.unassigned)", size: 15,
                              color: category == nil ? .gray : accent)
        badge.font = .systemFont(ofSize: 15, weight: .bold)
        card.addArrangedSubview(badge)

        let information = """
        촬영시각  \(Format.date(record.timestamp, "yyyy년 MM월 dd일 HH:mm:ss"))

        위치
        위도  \(Format.fixed(record.latitude, 6))
        경도  \(Format.fixed(record.longitude, 6))
        고도  \(Format.fixed(record.altitude, 1)) m

        GPS 정확도  ±\(Format.int(record.locationAccuracy)) m

        촬영방향  \(Format.fixed(record.azimuth, 1))° · \(Direction.name(record.azimuth))
        방향센서 정확도  \(Direction.accuracyText(record.directionAccuracy))

        이동상태  \(record.transportMode)

        사진을 누르면 크게 볼 수 있습니다.
        """
        card.addArrangedSubview(makeLabel(information, size: 15, color: textColor))

        if !selecting {
            let actions = UIStackView()
            actions.axis = .horizontal
            actions.spacing = 10
            actions.distribution = .fillEqually
            actions.addArrangedSubview(makeButton("보내기", primary: true) { [weak self] button in
                guard let self = self else { return }
                PhotoSharing.askAndShare(from: self, records: [record], sourceView: button)
            })
            actions.addArrangedSubview(makeButton("카테고리", primary: false) { [weak self] button in
                guard let self = self else { return }
                PhotoCategoryDialogs.pick(from: self, title: "카테고리 선택",
                                          current: self.categoryStore.category(of: record.id),
                                          allowSkip: false, sourceView: button) { picked in
                    self.categoryStore.setCategory([record.id], picked)
                    self.render()
                }
            })
            card.addArrangedSubview(actions)
        }

        let container = UIStackView(arrangedSubviews: [card])
        container.axis = .vertical
        container.isLayoutMarginsRelativeArrangement = true
        container.layoutMargins = UIEdgeInsets(top: 0, left: 0, bottom: 20, right: 0)

        let divider = UIView()
        divider.backgroundColor = UIColor(red: 225 / 255, green: 228 / 255, blue: 232 / 255, alpha: 1)
        divider.heightAnchor.constraint(equalToConstant: 1.5).isActive = true
        container.addArrangedSubview(divider)
        container.setCustomSpacing(6, after: card)

        return container
    }

    /// 목록에는 줄인 이미지를 써서 사진이 많아도 메모리가 넘치지 않게 한다.
    private func thumbnail(_ url: URL, maxPixel: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }

    @objc private func photoTapped(_ sender: UITapGestureRecognizer) {
        guard let gesture = sender as? PhotoTapGesture else { return }
        if selecting {
            let id = gesture.record.id
            if selectedIds.contains(id) {
                selectedIds.remove(id)
            } else {
                selectedIds.insert(id)
            }
            let offset = scrollView.contentOffset
            render()
            view.layoutIfNeeded()
            scrollView.setContentOffset(offset, animated: false)
            return
        }
        let viewer = LargePhotoViewController(image: UIImage(contentsOfFile: gesture.record.photoFileURL.path))
        present(viewer, animated: true)
    }
}

/// 누르면 클로저를 실행하는 버튼.
final class ClosureButton: UIButton {
    var onTap: ((UIButton) -> Void)? {
        didSet {
            removeTarget(self, action: #selector(tapped), for: .touchUpInside)
            addTarget(self, action: #selector(tapped), for: .touchUpInside)
        }
    }

    @objc private func tapped() {
        onTap?(self)
    }
}

/// 사진 보내기: iPhone 기본 공유 창(카톡, 메시지, 메일, 파일 등). Android PhotoShare 대응.
enum PhotoSharing {

    /// "사진만 / 정보도 함께"를 고른 뒤 공유 창을 연다.
    static func askAndShare(from controller: UIViewController, records: [PhotoRecord], sourceView: UIView) {
        guard !records.isEmpty else {
            Toast.show("보낼 사진을 선택해 주세요.", .short)
            return
        }
        let alert = UIAlertController(
            title: records.count == 1 ? "사진 보내기" : "사진 \(records.count)장 보내기",
            message: "촬영시각, 위치 좌표, 지도 링크도 글로 함께 보낼까요?",
            preferredStyle: .alert
        )
        alert.addAction(UIAlertAction(title: "정보도 함께", style: .default) { _ in
            share(from: controller, records: records, includeInfo: true, sourceView: sourceView)
        })
        alert.addAction(UIAlertAction(title: "사진만", style: .default) { _ in
            share(from: controller, records: records, includeInfo: false, sourceView: sourceView)
        })
        alert.addAction(UIAlertAction(title: "취소", style: .cancel))
        controller.present(alert, animated: true)
    }

    static func share(from controller: UIViewController, records: [PhotoRecord], includeInfo: Bool, sourceView: UIView) {
        var items: [Any] = records
            .map { $0.photoFileURL }
            .filter { FileManager.default.fileExists(atPath: $0.path) }

        guard !items.isEmpty else {
            Toast.show("보낼 사진 파일을 찾을 수 없습니다.", .long)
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
                + "카테고리: \(category)\n"
                + "위치: \(lat), \(lng) (±\(Format.int(record.locationAccuracy))m)\n"
                + "지도: https://maps.google.com/?q=\(lat),\(lng)"
        }
        return parts.joined(separator: "\n\n") + "\n\nNOWHERE로 기록한 사진입니다."
    }
}

/// 카테고리 고르기 / 새로 만들기 / 관리 창. 사진 목록과 촬영 직후에 함께 쓴다. Android PhotoCategoryDialogs 대응.
enum PhotoCategoryDialogs {

    /// 카테고리 하나를 고르는 창. onPicked(nil)은 "분류 안 됨". allowSkip이면 "나중에" 버튼(촬영 직후).
    static func pick(from controller: UIViewController, title: String, current: String?,
                     allowSkip: Bool, sourceView: UIView?, onPicked: @escaping (String?) -> Void) {
        let store = PhotoCategoryStore.shared
        let sheet = UIAlertController(title: title, message: nil, preferredStyle: .actionSheet)

        for category in store.categories() {
            let mark = (!allowSkip && current == category) ? "✓ " : ""
            sheet.addAction(UIAlertAction(title: mark + category, style: .default) { _ in onPicked(category) })
        }
        let unassignedMark = (!allowSkip && current == nil) ? "✓ " : ""
        sheet.addAction(UIAlertAction(title: unassignedMark + PhotoCategoryStore.unassigned, style: .default) { _ in
            onPicked(nil)
        })
        sheet.addAction(UIAlertAction(title: "+ 새 카테고리 만들기", style: .default) { _ in
            askName(from: controller, title: "새 카테고리", initial: "", except: nil) { name in
                if let added = store.add(name) { onPicked(added) }
            }
        })
        sheet.addAction(UIAlertAction(title: allowSkip ? "나중에" : "취소", style: .cancel))
        present(sheet, from: controller, sourceView: sourceView)
    }

    /// 카테고리 추가·이름 바꾸기·지우기. 바뀌면 onChanged 호출.
    static func manage(from controller: UIViewController, sourceView: UIView?, onChanged: @escaping () -> Void) {
        let store = PhotoCategoryStore.shared
        let sheet = UIAlertController(title: "카테고리 관리", message: "바꿀 카테고리를 고르세요.", preferredStyle: .actionSheet)

        for category in store.categories() {
            sheet.addAction(UIAlertAction(title: category + "  ›", style: .default) { _ in
                editOne(from: controller, name: category, sourceView: sourceView, onChanged: onChanged)
            })
        }
        sheet.addAction(UIAlertAction(title: "+ 새 카테고리 만들기", style: .default) { _ in
            askName(from: controller, title: "새 카테고리", initial: "", except: nil) { name in
                if store.add(name) != nil { onChanged() }
                manage(from: controller, sourceView: sourceView, onChanged: onChanged)
            }
        })
        sheet.addAction(UIAlertAction(title: "닫기", style: .cancel))
        present(sheet, from: controller, sourceView: sourceView)
    }

    private static func editOne(from controller: UIViewController, name: String, sourceView: UIView?,
                                onChanged: @escaping () -> Void) {
        let store = PhotoCategoryStore.shared
        let sheet = UIAlertController(title: name, message: nil, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: "이름 바꾸기", style: .default) { _ in
            askName(from: controller, title: "이름 바꾸기", initial: name, except: name) { newName in
                if store.rename(name, to: newName) { onChanged() }
                manage(from: controller, sourceView: sourceView, onChanged: onChanged)
            }
        })
        sheet.addAction(UIAlertAction(title: "카테고리 지우기", style: .destructive) { _ in
            let confirm = UIAlertController(
                title: "'\(name)' 카테고리를 지울까요?",
                message: "사진은 지워지지 않고 '\(PhotoCategoryStore.unassigned)'으로 옮겨집니다.",
                preferredStyle: .alert
            )
            confirm.addAction(UIAlertAction(title: "취소", style: .cancel) { _ in
                manage(from: controller, sourceView: sourceView, onChanged: onChanged)
            })
            confirm.addAction(UIAlertAction(title: "지우기", style: .destructive) { _ in
                store.remove(name)
                onChanged()
                manage(from: controller, sourceView: sourceView, onChanged: onChanged)
            })
            controller.present(confirm, animated: true)
        })
        sheet.addAction(UIAlertAction(title: "뒤로", style: .cancel) { _ in
            manage(from: controller, sourceView: sourceView, onChanged: onChanged)
        })
        present(sheet, from: controller, sourceView: sourceView)
    }

    private static func askName(from controller: UIViewController, title: String, initial: String,
                                except: String?, onOk: @escaping (String) -> Void) {
        let alert = UIAlertController(title: title, message: nil, preferredStyle: .alert)
        alert.addTextField { field in
            field.text = initial
            field.placeholder = "예: 북한산, 1층 점검"
            field.clearButtonMode = .whileEditing
        }
        alert.addAction(UIAlertAction(title: "취소", style: .cancel))
        alert.addAction(UIAlertAction(title: "확인", style: .default) { _ in
            let text = alert.textFields?.first?.text ?? ""
            if PhotoCategoryStore.shared.cleanName(text, except: except) == nil {
                Toast.show("이름이 비었거나 이미 있는 카테고리입니다.", .long)
            } else {
                onOk(text)
            }
        })
        controller.present(alert, animated: true)
    }

    private static func present(_ sheet: UIAlertController, from controller: UIViewController, sourceView: UIView?) {
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = sourceView ?? controller.view
            popover.sourceRect = sourceView?.bounds
                ?? CGRect(x: controller.view.bounds.midX, y: controller.view.bounds.midY, width: 1, height: 1)
        }
        controller.present(sheet, animated: true)
    }
}

private final class PhotoTapGesture: UITapGestureRecognizer {
    let record: PhotoRecord

    init(record: PhotoRecord, target: Any?, action: Selector?) {
        self.record = record
        super.init(target: target, action: action)
    }
}

/// 검은 배경에 사진을 화면 크기에 맞춰 보여주고, 누르면 닫는다.
private final class LargePhotoViewController: UIViewController {
    private let image: UIImage?

    init(image: UIImage?) {
        self.image = image
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        modalTransitionStyle = .crossDissolve
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        let imageView = UIImageView(image: image)
        imageView.contentMode = .scaleAspectFit
        imageView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(imageView)
        NSLayoutConstraint.activate([
            imageView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            imageView.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
            imageView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            imageView.trailingAnchor.constraint(equalTo: view.trailingAnchor)
        ])

        view.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(close)))
    }

    override var prefersStatusBarHidden: Bool { true }

    @objc private func close() {
        dismiss(animated: true)
    }
}
