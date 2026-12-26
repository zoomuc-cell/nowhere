# NOWHERE iOS

안드로이드 앱(`app/`)과 똑같이 동작하는 아이폰용 앱입니다.

## 구조

화면은 안드로이드와 아이폰이 `app/src/main/assets/ui/`를 같이 씁니다. Xcode 프로젝트에는 이 폴더가 `ui`라는 폴더 참조로 들어 있어, 빌드할 때 앱에 그대로 담깁니다.
화면이 부르는 `Android.함수이름()`은 `WebScreenViewController`가 받아 iOS 코드로 연결합니다.

| 안드로이드 | iOS |
| --- | --- |
| `MainActivity` (지도·사진·기록·설정 화면, 위치 추적, 사진 촬영) | `Screens/MainViewController.swift` |
| `ReportActivity` (보고서, PDF) | `Screens/ReportViewController.swift` |
| `UiPage` (화면 파일 읽기) | `Core/WebScreenViewController.swift` |
| `UiData`, `PhotoImages` (화면에 넘기는 자료, 사진 줄이기) | `Core/UiData.swift` |
| `PhotoShare` (사진 보내기) | `Core/PhotoSharing.swift` |
| `MovementDetector` (자이로, 가속도, 기압) | `Core/MovementDetector.swift` (CoreMotion) |
| `DirectionSensor` (방위각) | `Core/DirectionSensor.swift` (CoreLocation 나침반) |
| `MovementDatabase`, `PhotoDatabase` (SharedPreferences) | `Core/Records.swift` (앱 전용 폴더의 JSON 파일) |
| Fused Location | CoreLocation |
| 인쇄로 PDF 저장 | A4 PDF 생성 후 공유 창 (파일에 저장, 인쇄, 보내기) |
| `billing/` (Google Play 구독, `PaywallActivity`, `ProGate`) | `Billing/ProStore.swift`, `Billing/PaywallViewController.swift` (StoreKit 2) |

## 빌드

Mac에서 Xcode 15 이상으로 `ios/NOWHERE.xcodeproj`를 열고 실행합니다.
실제 아이폰에 설치하려면 Xcode의 Signing & Capabilities에서 본인 Apple 계정(Team)을 선택해야 합니다.
TestFlight나 App Store 배포에는 Apple Developer Program 가입이 필요합니다.

GitHub에 올리면 `.github/workflows/ios.yml`이 Mac에서 시뮬레이터용으로 자동 빌드해 컴파일 오류를 확인합니다.

## Pro 구독 (App Store)

안드로이드와 같이 시간순 기록, 보고서, 기록 지우기는 Pro 전용입니다. 나머지 기능은 무료입니다.
결제는 StoreKit 2로 기기에서 바로 확인하며 서버는 쓰지 않습니다. 구독 확인이 안 되는 상황(오프라인 등)에서는 마지막 확인 뒤 7일까지 Pro를 유지합니다.

App Store Connect에서 할 일:

1. 앱 > 수익화 > 구독 에서 구독 그룹 `NOWHERE Pro` 생성
2. 그 그룹에 자동 갱신 구독 2개 생성: `nowhere_pro_monthly` (1개월), `nowhere_pro_yearly` (1년)
3. 각 상품에 가격, 한국어 표시 이름·설명, 심사용 스크린샷(결제 화면) 입력
4. 앱 정보 > 개인정보처리방침 URL: `https://zoomuc-cell.github.io/nowhere-privacy/`
5. 첫 버전 심사 제출 때 두 구독 상품도 함께 선택해 제출

결제 화면에는 심사 기준(3.1.2)에 맞게 가격·기간, 자동 갱신 안내, 구매 복원, 개인정보처리방침과 이용약관(Apple 표준 EULA) 링크가 있습니다.

### 심사 메모 예시 (App Review Information > Notes)

```
NOWHERE records the user's movement path and geotagged photos only on the device.
No account or login is required. Location is used only while the app is open.
Timeline, Report and deleting records by day are available with the NOWHERE Pro
auto-renewable subscription (monthly / yearly). Purchases can be tested with a
Sandbox account; "구매 복원" restores purchases.
```

## TestFlight 업로드

GitHub > Actions > iOS build > Run workflow 에서 **testflight**를 체크하고 실행하면 Release로 빌드해 App Store Connect에 올립니다.
빌드 번호는 실행할 때마다 자동으로 올라갑니다 (100 + 실행 번호).

처음 한 번 저장소 Settings > Secrets and variables > Actions 에 아래 4개를 넣어야 합니다.

| 이름 | 값 |
| --- | --- |
| `APPLE_TEAM_ID` | Apple Developer 계정의 Team ID (10자리) |
| `ASC_KEY_ID` | App Store Connect > 사용자 및 액세스 > 통합 > API 키의 키 ID (권한: 앱 관리) |
| `ASC_ISSUER_ID` | 같은 화면 위쪽의 Issuer ID |
| `ASC_KEY_P8` | 내려받은 `AuthKey_XXXX.p8` 파일 내용 전체 |

App Store Connect에 번들 ID `com.auratechnologies.nowhere`로 앱이 먼저 만들어져 있어야 업로드됩니다.

## Codemagic으로 TestFlight 올리기 (GitHub Actions 대신 쓸 때)

저장소 맨 위의 `codemagic.yaml`이 설정 파일입니다. 처음 한 번만 아래를 해 주세요.

1. App Store Connect > 사용자 및 액세스 > 통합 > App Store Connect API 에서 키를 만듭니다 (권한: 앱 관리). `.p8` 파일을 내려받고 Issuer ID와 키 ID를 적어 둡니다.
2. Codemagic > Settings(계정 설정) > Integrations > **Developer Portal** > Connect 를 누르고, API 키를 등록합니다(현재 등록된 이름: `N8CMWWQ693`. 이름을 바꾸면 `codemagic.yaml`의 `app_store_connect` 값도 같이 바꿔야 합니다). 넣을 것: Issuer ID, Key ID, `.p8` 파일을 올립니다.
3. 배포 인증서용 개인키를 Codemagic에 넣습니다. 빌드할 때 이 키로 배포 인증서, 번들 ID, 프로비저닝 프로파일을 자동으로 만들거나 찾아 씁니다.
   - WEEKLINE이나 HIKER-PRO에 이미 넣은 `CERTIFICATE_PRIVATE_KEY`가 있으면 **같은 값**을 쓰세요 (Apple 배포 인증서는 계정당 개수 제한이 있어 하나를 같이 쓰는 게 좋습니다).
   - 없으면 PC의 PowerShell(또는 Mac 터미널)에서 `ssh-keygen -t rsa -b 2048 -m PEM -f cert_key -q -N '""'` 를 실행하면 `cert_key` 파일이 생깁니다. 이 파일 내용 전체(`-----BEGIN RSA PRIVATE KEY-----`부터 끝까지)가 값입니다.
   - Codemagic > Applications > nowhere > **Environment variables** 탭에서 Variable name `CERTIFICATE_PRIVATE_KEY`, Value에 키 내용, Group은 `nowhere_signing`, **Secret** 체크 후 Add.
4. App Store Connect에 번들 ID `com.auratechnologies.nowhere`로 앱을 먼저 만들어 둡니다.
5. (선택) App Store Connect > 앱 > 일반 > 앱 정보 > Apple ID(숫자 10자리)를 `codemagic.yaml`의 `vars:` 아래에 `APP_STORE_APPLE_ID: "1234567890"` 형태로 추가하면 TestFlight의 마지막 빌드 번호 + 1로 올립니다. 비워 두면 1000 + Codemagic 빌드 번호를 씁니다.
6. Codemagic 앱 화면에서 Check for configuration files 를 누르고, Start new build > 브랜치 `main`, 워크플로 `NOWHERE iOS TestFlight` 로 실행합니다.

GitHub Actions의 TestFlight 업로드(빌드 번호 100번대)와 Codemagic(1000번대)은 둘 중 하나만 쓰는 것을 권합니다.
