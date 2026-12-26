import UIKit
import CoreLocation
import AVFoundation
import StoreKit
import WebKit

/// Android MainActivity.kt 대응: 지도, 사진, 기록, 설정 화면(ui/index.html)과 위치 추적, 방향 센서, 사진 촬영.
final class MainViewController: WebScreenViewController,
                                CLLocationManagerDelegate,
                                UIImagePickerControllerDelegate,
                                UINavigationControllerDelegate {

    private let movementDetector = MovementDetector()
    private let movementDatabase = MovementDatabase.shared
    private let photoDatabase = PhotoDatabase.shared
    private let directionSensor = DirectionSensor()
    private let locationManager = CLLocationManager()

    private var latestLocation: CLLocation?
    private var isTracking = false
    private var pageReady = false
    private var lightStatusBar = false
    private var headingTimer: Timer?
    private var sentAzimuth = -1000.0

    /// 사진을 줄이는 일은 화면을 막지 않게 따로 한다
    private let imageQueue = DispatchQueue(label: "nowhere.images", qos: .userInitiated)

    /// "전체 기간" 지도에 그리는 최근 위치 수 (Android ALL_DAYS_LIMIT와 같다)
    private static let allDaysLimit = 1000

    // 촬영 중인지 표시 (Android pendingPhotoFile 대응).
    // 위치와 방향은 버튼을 누른 순간이 아니라 사진을 찍고 돌아온 순간에 저장한다.
    private var isCapturingPhoto = false

    init() {
        super.init(title: "NOWHERE", page: "index.html", fullScreen: true)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // 화면 안의 목록이 따로 움직이므로 페이지 전체는 움직이지 않게 한다
        webView.scrollView.isScrollEnabled = false

        onBridgeCall = { [weak self] method, args in
            self?.handleBridgeCall(method, args.map { $0 as? String ?? "" })
        }
        loadPage()

        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(sendState), name: .proStatusChanged, object: nil)
        center.addObserver(self, selector: #selector(sendState),
                           name: UIApplication.didBecomeActiveNotification, object: nil)
        center.addObserver(self, selector: #selector(keyboardDidHide),
                           name: UIResponder.keyboardDidHideNotification, object: nil)

        locationManager.delegate = self
        locationManager.desiredAccuracy = kCLLocationAccuracyBest
        locationManager.distanceFilter = 5 // setMinUpdateDistanceMeters(5f)
        locationManager.activityType = .other

        directionSensor.start()
        checkAndRequestPermissions()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: animated)
        sendState()

        headingTimer?.invalidate()
        headingTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            self?.sendHeading()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        navigationController?.setNavigationBarHidden(false, animated: animated)
        headingTimer?.invalidate()
        headingTimer = nil
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return lightStatusBar ? .lightContent : .darkContent
    }

    /// 글자판이 밀어 올린 화면을 제자리로 돌린다
    @objc private func keyboardDidHide() {
        webView.scrollView.setContentOffset(.zero, animated: false)
    }

    /// 메모리가 부족해 iOS가 화면을 비웠으면 다시 연다
    @objc(webViewWebContentProcessDidTerminate:)
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        pageReady = false
        loadPage()
    }

    // MARK: - 화면(ui/app.js)과 주고받기

    private func js(_ script: String) {
        if pageReady { evaluate(script) }
    }

    private func toast(_ message: String) {
        js("NW.toast(\(UiData.quote(message)));")
    }

    private var locationDenied: Bool {
        let status = locationManager.authorizationStatus
        return status == .denied || status == .restricted
    }

    @objc private func sendState() {
        // 구독 알림은 다른 스레드에서 올 수 있다
        guard Thread.isMainThread else {
            DispatchQueue.main.async { [weak self] in self?.sendState() }
            return
        }
        guard pageReady else { return }
        let photos = photoDatabase.getAll()
        let state: [String: Any] = [
            "pro": ProStore.shared.isPro,
            "version": Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "",
            "permission": locationDenied ? "denied" : "granted",
            "days": UiData.days(movements: movementDatabase.getAllRecords(), photos: photos),
            "photos": photos.map { UiData.photo($0) },
            "categories": PhotoCategoryStore.shared.categories()
        ]
        js("NW.onState(\(Format.json(state)));")
    }

    private func sendLive(_ saved: MovementRecord?) {
        guard let location = latestLocation else { return }
        let live: [String: Any] = [
            "lat": location.coordinate.latitude,
            "lng": location.coordinate.longitude,
            "alt": location.altitude,
            "acc": location.horizontalAccuracy,
            "az": directionSensor.hasReading ? directionSensor.azimuth as Any : NSNull(),
            "mode": movementDetector.currentMode.rawValue
        ]
        let row = saved.map { Format.json(UiData.move($0)) } ?? "null"
        js("NW.onLive(\(Format.json(live)),\(row));")
    }

    /// 바라보는 방향이 눈에 띄게 바뀌었을 때만 지도에 알린다
    private func sendHeading() {
        guard directionSensor.hasReading, latestLocation != nil else { return }
        let azimuth = directionSensor.azimuth
        let turned = abs((azimuth - sentAzimuth + 540).truncatingRemainder(dividingBy: 360) - 180)
        guard turned >= 3 else { return }
        sentAzimuth = azimuth
        js("NW.onHeading(\(azimuth));")
    }

    private func strings(_ json: String) -> [String] {
        return (try? JSONDecoder().decode([String].self, from: Data(json.utf8))) ?? []
    }

    /// 화면의 버튼이 부르는 함수들 (Android WebAppInterface 대응)
    private func handleBridgeCall(_ method: String, _ args: [String]) {
        let first = args.first ?? ""
        let second = args.count > 1 ? args[1] : ""

        switch method {
        case "ready":
            pageReady = true
            sendState()
            sendLive(nil)
        case "requestDay":
            let records: [MovementRecord]
            if let range = UiData.dayRange(first) {
                records = movementDatabase.getRecordsInRange(startTime: range.lowerBound, endTime: range.upperBound)
            } else {
                records = movementDatabase.getRecentRecords(MainViewController.allDaysLimit)
            }
            js("NW.onDay(\(UiData.quote(first)),\(Format.json(records.map { UiData.move($0) })));")
        case "requestImage":
            sendImage(id: first, size: second)
        case "capture":
            beginPhotoCapture()
        case "setCategory":
            PhotoCategoryStore.shared.setCategory(strings(first), second.isEmpty ? nil : second)
        case "addCategory":
            PhotoCategoryStore.shared.add(first)
        case "renameCategory":
            PhotoCategoryStore.shared.rename(first, to: second)
        case "removeCategory":
            PhotoCategoryStore.shared.remove(first)
        case "sharePhotos":
            let wanted = Set(strings(first))
            PhotoSharing.share(from: self, records: photoDatabase.getAll().filter { wanted.contains($0.id) },
                               includeInfo: second == "info", sourceView: webView)
        case "deleteDay":
            deleteDay(first)
        // Pro 전용 화면 (Android ProGate.open 대응): 미구독이면 결제 화면을 먼저 연다.
        case "openReport":
            ProGate.open(from: navigationController) { ReportViewController.make(day: first) }
        case "openPaywall":
            ProGate.open(from: navigationController) { nil }
        case "restorePurchase":
            restorePurchase()
        case "manageSubscription":
            manageSubscription()
        case "openAppSettings":
            if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
        case "openLink":
            openLink(first)
        case "copyText":
            UIPasteboard.general.string = first
        case "setStatusBar":
            lightStatusBar = first == "light"
            setNeedsStatusBarAppearanceUpdate()
        default:
            break
        }
    }

    private func sendImage(id: String, size: String) {
        let url = photoDatabase.getAll().first { $0.id == id }?.photoFileURL
        imageQueue.async { [weak self] in
            let image = url.flatMap { UiData.imageDataUrl($0, maxSide: Int(size) ?? 360) } ?? ""
            DispatchQueue.main.async {
                self?.js("NW.onImage(\(UiData.quote(id)),\(UiData.quote(size)),'\(image)');")
            }
        }
    }

    private func deleteDay(_ day: String) {
        guard ProStore.shared.isPro, let range = UiData.dayRange(day) else { return }
        movementDatabase.deleteRecords(
            movementDatabase.getRecordsInRange(startTime: range.lowerBound, endTime: range.upperBound))
        photoDatabase.delete(photoDatabase.getInRange(startTime: range.lowerBound, endTime: range.upperBound))
        sendState()
        js("NW.onDeleted(\(UiData.quote(day)));")
    }

    private func restorePurchase() {
        Task { @MainActor in
            switch await ProStore.shared.restore() {
            case .some(true): toast("구독을 불러왔어요")
            case .some(false): toast("복원할 구독이 없어요")
            case .none: toast("App Store에 연결할 수 없어요. 잠시 뒤 다시 해 주세요.")
            }
        }
    }

    private func manageSubscription() {
        guard let scene = view.window?.windowScene else { return }
        Task { @MainActor in
            do {
                try await AppStore.showManageSubscriptions(in: scene)
            } catch {
                toast("구독 관리 화면을 열 수 없어요")
            }
            await ProStore.shared.refresh()
        }
    }

    private func openLink(_ name: String) {
        let url: URL?
        switch name {
        case "privacy": url = ProConstants.privacyPolicyURL
        case "contact": url = URL(string: "mailto:admin@aura-technologies.co.kr")
        default: url = nil
        }
        guard let target = url else { return }
        UIApplication.shared.open(target) { [weak self] opened in
            if !opened { self?.toast("열 수 있는 앱이 없어요") }
        }
    }

    // MARK: - 현장 사진 촬영

    private func beginPhotoCapture() {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            toast("이 기기에서는 카메라를 쓸 수 없어요.")
            return
        }

        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            break
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted {
                        self?.beginPhotoCapture()
                    } else {
                        self?.js("NW.needPermission('camera');")
                    }
                }
            }
            return
        default:
            js("NW.needPermission('camera');")
            return
        }

        guard !locationDenied else {
            js("NW.needPermission('location');")
            return
        }

        guard latestLocation != nil else {
            toast("위치를 아직 찾는 중이에요. 잠시 뒤 다시 눌러 주세요.")
            return
        }

        guard directionSensor.hasReading else {
            toast("방향 센서를 준비하고 있어요. 잠시 뒤 다시 눌러 주세요.")
            return
        }

        isCapturingPhoto = true

        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.cameraCaptureMode = .photo
        picker.delegate = self
        present(picker, animated: true)
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        isCapturingPhoto = false
    }

    func imagePickerController(_ picker: UIImagePickerController,
                               didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        // 사진을 찍고 돌아온 바로 이 순간의 위치와 방향을 먼저 기록한다.
        // (카메라는 앱 안에서 열리므로 촬영하는 동안에도 센서 값이 계속 갱신된다.)
        let now = Storage.nowMillis()
        let captureLocation = latestLocation
        let captureAzimuth = directionSensor.azimuth
        let captureDirectionAccuracy = directionSensor.accuracy
        let captureTransportMode = movementDetector.currentMode.rawValue

        picker.dismiss(animated: true)

        let wasCapturing = isCapturingPhoto
        isCapturingPhoto = false

        guard wasCapturing,
              let location = captureLocation,
              let image = info[.originalImage] as? UIImage,
              let data = image.jpegData(compressionQuality: 0.9) else {
            toast("사진을 저장하지 못했어요. 다시 찍어 주세요.")
            return
        }

        let fileName = "NOWHERE_\(now).jpg"
        let relativePath = "photos/\(fileName)"
        do {
            try data.write(to: Storage.photoDirectory.appendingPathComponent(fileName), options: .atomic)
        } catch {
            toast("사진을 저장하지 못했어요. 다시 찍어 주세요.")
            return
        }

        let record = PhotoRecord(
            id: UUID().uuidString.lowercased(),
            photoUri: relativePath,
            timestamp: now,
            latitude: location.coordinate.latitude,
            longitude: location.coordinate.longitude,
            altitude: location.altitude,
            locationAccuracy: location.horizontalAccuracy,
            azimuth: captureAzimuth,
            directionAccuracy: captureDirectionAccuracy,
            transportMode: captureTransportMode
        )
        photoDatabase.add(record)

        // 사진 파일 자체에도 촬영 위치·시각·방향을 EXIF로 기록
        PhotoExif.write(to: record.photoFileURL, record: record)

        // 화면에서 결과를 보여 주고 분류를 고르게 한다 (건너뛰면 "분류 안 됨")
        js("NW.onCaptured(\(Format.json(UiData.photo(record))));")
    }

    // MARK: - 위치 권한 및 추적

    private func checkAndRequestPermissions() {
        switch locationManager.authorizationStatus {
        case .notDetermined:
            locationManager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            startTracking()
        default:
            break
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            startTracking()
        case .denied, .restricted:
            js("NW.onPermission('denied');")
        default:
            break
        }
    }

    private func startTracking() {
        guard !isTracking else { return }
        isTracking = true

        movementDetector.startDetection { mode in
            NSLog("NOWHERE 이동 수단 감지: %@", mode.rawValue)
        }

        js("NW.onPermission('granted');")

        // 방금 확보된 위치가 있으면 즉시 사용. 오래된 위치는 사진에 틀린 곳을 남기므로 쓰지 않는다.
        if let location = locationManager.location, location.horizontalAccuracy >= 0,
           location.timestamp.timeIntervalSinceNow > -60 {
            latestLocation = location
            sendLive(nil)
        }

        locationManager.startUpdatingLocation()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last, location.horizontalAccuracy >= 0 else { return }

        latestLocation = location
        movementDetector.updateSpeed(location)
        movementDatabase.addRecord(location: location, mode: movementDetector.currentMode)

        sendLive(movementDatabase.getRecentRecords(1).first)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        NSLog("NOWHERE 위치 오류: %@", error.localizedDescription)
    }
}
