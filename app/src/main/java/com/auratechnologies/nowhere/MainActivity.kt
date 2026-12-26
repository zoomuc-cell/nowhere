package com.auratechnologies.nowhere

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.android.billingclient.api.BillingResult
import com.auratechnologies.nowhere.billing.BillingManager
import com.auratechnologies.nowhere.billing.PaywallActivity
import com.auratechnologies.nowhere.billing.ProGate
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var movementDetector: MovementDetector
    private lateinit var movementDatabase: MovementDatabase
    private lateinit var photoDatabase: PhotoDatabase
    private lateinit var categoryStore: PhotoCategoryStore
    private lateinit var directionSensor: DirectionSensor
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback

    private var latestLocation: Location? = null
    private var pageReady = false
    private var tracking = false
    private var locationDenied = false
    private var sentAzimuth = -1000f

    // 사진을 줄이는 일은 화면을 막지 않게 따로 한다
    private val imageWorker = Executors.newFixedThreadPool(2)
    private var pendingPhotoFile: File? = null
    private var pendingPhotoUri: Uri? = null

    // 카메라에서 돌아온 직후 방향 센서가 새 값을 다시 보내기까지 기다리는 시간
    private val CAPTURE_SENSOR_SETTLE_MS = 600L
    private val captureHandler = Handler(Looper.getMainLooper())

    private val LOCATION_PERMISSION_REQUEST = 100

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            if (success) {
                // 사진을 찍고 돌아온 순간의 위치와 방향을 저장한다.
                // 카메라 앱이 떠 있는 동안에는 이 화면이 뒤로 가 있어서 센서 값이
                // 잠시 멈춰 있을 수 있으므로, 새 값이 들어오도록 아주 잠깐 기다린다.
                captureHandler.postDelayed(
                    { saveCapturedPhoto() },
                    CAPTURE_SENSOR_SETTLE_MS
                )
            } else {
                pendingPhotoFile?.delete()
                pendingPhotoFile = null
                pendingPhotoUri = null
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        movementDetector = MovementDetector(this)
        movementDatabase = MovementDatabase(this)
        photoDatabase = PhotoDatabase(this)
        directionSensor = DirectionSensor(this)

        categoryStore = PhotoCategoryStore(this)

        webView = UiPage.attach(this)
        webView.addJavascriptInterface(WebAppInterface(), "Android")
        UiPage.load(webView, UiPage.html(this, "index.html"))

        directionSensor.start()
        // 화면이 다시 만들어진 경우에는 권한을 또 묻지 않는다
        locationDenied = savedInstanceState != null && !hasLocationPermission()
        if (savedInstanceState == null) checkAndRequestPermissions() else startTracking()
    }

    override fun onResume() {
        super.onResume()
        // 휴대폰 설정에서 위치를 허용하고 돌아왔으면 바로 기록을 시작한다
        if (hasLocationPermission()) startTracking()
        captureHandler.removeCallbacks(headingTick)
        captureHandler.post(headingTick)
        BillingManager.get().addListener(proListener)
        sendState()
    }

    override fun onPause() {
        captureHandler.removeCallbacks(headingTick)
        BillingManager.get().removeListener(proListener)
        super.onPause()
    }

    private val proListener = object : BillingManager.Listener {
        override fun onProChanged(isPro: Boolean) = sendState()
        override fun onPurchasePending() {}
        override fun onPurchaseError(result: BillingResult) {}
    }

    private fun hasLocationPermission() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    // ---------- 화면(assets/ui/app.js)과 주고받기 ----------

    private fun js(script: String) {
        if (pageReady) webView.evaluateJavascript(script, null)
    }

    private fun toast(message: String) = js("NW.toast(${JSONObject.quote(message)});")

    private fun sendState() {
        val photos = JSONArray()
        photoDatabase.getAll().forEach { photos.put(UiData.photo(it, categoryStore)) }
        val state = JSONObject()
            .put("pro", BillingManager.get().isPro)
            .put("version", packageManager.getPackageInfo(packageName, 0).versionName)
            .put("permission", if (locationDenied) "denied" else "granted")
            .put("days", UiData.days(movementDatabase.getAllRecords(), photoDatabase.getAll()))
            .put("photos", photos)
            .put("categories", JSONArray(categoryStore.categories()))
        js("NW.onState($state);")
    }

    private fun sendLive(saved: MovementRecord?) {
        val location = latestLocation ?: return
        val live = JSONObject()
            .put("lat", location.latitude)
            .put("lng", location.longitude)
            .put("alt", location.altitude)
            .put("acc", location.accuracy.toDouble())
            .put("az", if (directionSensor.hasReading) directionSensor.azimuth.toDouble() else JSONObject.NULL)
            .put("mode", movementDetector.currentMode.name)
        js("NW.onLive($live,${saved?.let { UiData.move(it) }});")
    }

    /** 바라보는 방향이 눈에 띄게 바뀌었을 때만 지도에 알린다 */
    private val headingTick = object : Runnable {
        override fun run() {
            val azimuth = directionSensor.azimuth
            val turned = abs((azimuth - sentAzimuth + 540f) % 360f - 180f)
            if (directionSensor.hasReading && latestLocation != null && turned >= 3f) {
                sentAzimuth = azimuth
                js("NW.onHeading($azimuth);")
            }
            captureHandler.postDelayed(this, 250L)
        }
    }

    private fun strings(json: String): List<String> {
        val array = JSONArray(json)
        return (0 until array.length()).map { array.getString(it) }
    }

    /** 화면의 버튼이 부르는 함수들. 아이폰은 MainViewController.handleBridgeCall */
    inner class WebAppInterface {

        @JavascriptInterface
        fun ready() = runOnUiThread {
            pageReady = true
            sendState()
            sendLive(null)
        }

        @JavascriptInterface
        fun requestDay(day: String) = runOnUiThread {
            val range = UiData.dayRange(day)
            val records =
                if (range == null) movementDatabase.getRecentRecords(ALL_DAYS_LIMIT)
                else movementDatabase.getRecordsInRange(range.first, range.last)
            js("NW.onDay(${JSONObject.quote(day)},${UiData.moves(records)});")
        }

        @JavascriptInterface
        fun requestImage(id: String, size: String) = runOnUiThread {
            val uri = photoDatabase.getAll().find { it.id == id }?.photoUri
            val side = size.toIntOrNull() ?: 360
            if (!imageWorker.isShutdown) imageWorker.execute {
                val url = uri?.let { PhotoImages.dataUrl(this@MainActivity, it, side) }.orEmpty()
                runOnUiThread {
                    js("NW.onImage(${JSONObject.quote(id)},${JSONObject.quote(size)},'$url');")
                }
            }
        }

        @JavascriptInterface
        fun capture() = runOnUiThread { beginPhotoCapture() }

        @JavascriptInterface
        fun setCategory(ids: String, name: String) = runOnUiThread {
            categoryStore.setCategory(strings(ids), name.ifEmpty { null })
        }

        @JavascriptInterface
        fun addCategory(name: String) = runOnUiThread { categoryStore.add(name) }

        @JavascriptInterface
        fun renameCategory(oldName: String, newName: String) =
            runOnUiThread { categoryStore.rename(oldName, newName) }

        @JavascriptInterface
        fun removeCategory(name: String) = runOnUiThread { categoryStore.remove(name) }

        @JavascriptInterface
        fun sharePhotos(ids: String, content: String) = runOnUiThread {
            val wanted = strings(ids).toSet()
            PhotoShare.share(
                this@MainActivity,
                photoDatabase.getAll().filter { it.id in wanted },
                categoryStore,
                includeInfo = content == "info"
            )
        }

        @JavascriptInterface
        fun deleteDay(day: String) = runOnUiThread {
            val range = UiData.dayRange(day)
            if (range == null || !BillingManager.get().isPro) return@runOnUiThread
            movementDatabase.deleteRecords(movementDatabase.getRecordsInRange(range.first, range.last))
            photoDatabase.delete(photoDatabase.getInRange(range.first, range.last))
            sendState()
            js("NW.onDeleted(${JSONObject.quote(day)});")
        }

        @JavascriptInterface
        fun openReport(day: String) = runOnUiThread {
            ProGate.open(
                this@MainActivity,
                Intent(this@MainActivity, ReportActivity::class.java)
                    .putExtra(ReportActivity.EXTRA_DAY, day)
            )
            Unit
        }

        @JavascriptInterface
        fun openPaywall() = runOnUiThread {
            startActivity(Intent(this@MainActivity, PaywallActivity::class.java))
        }

        @JavascriptInterface
        fun manageSubscription() = runOnUiThread { ProGate.openSubscriptions(this@MainActivity) }

        @JavascriptInterface
        fun restorePurchase() = runOnUiThread {
            BillingManager.get().refresh { pro, verified ->
                toast(
                    when {
                        pro -> "구독을 불러왔어요"
                        verified -> "복원할 구독이 없어요"
                        else -> "Google Play에 연결할 수 없어요. 잠시 뒤 다시 해 주세요."
                    }
                )
            }
        }

        @JavascriptInterface
        fun openAppSettings() = runOnUiThread {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }

        @JavascriptInterface
        fun openLink(name: String) = runOnUiThread {
            val address = when (name) {
                "privacy" -> "https://zoomuc-cell.github.io/nowhere-privacy/"
                "contact" -> "mailto:admin@aura-technologies.co.kr"
                else -> return@runOnUiThread
            }
            UiPage.openLink(this@MainActivity, Uri.parse(address))
        }

        @JavascriptInterface
        fun copyText(text: String) = runOnUiThread {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("NOWHERE", text))
        }

        @JavascriptInterface
        fun setStatusBar(icons: String) =
            runOnUiThread { UiPage.darkBarIcons(this@MainActivity, icons != "light") }
    }

    private fun beginPhotoCapture() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_PERMISSION_REQUEST
            )
            return
        }

        if (!hasLocationPermission()) {
            js("NW.needPermission('location');")
            return
        }

        if (latestLocation == null) {
            toast("위치를 아직 찾는 중이에요. 잠시 뒤 다시 눌러 주세요.")
            return
        }

        if (!directionSensor.hasReading) {
            toast("방향 센서를 준비하고 있어요. 잠시 뒤 다시 눌러 주세요.")
            return
        }

        val photoDirectory = File(filesDir, "photos")
        if (!photoDirectory.exists()) {
            photoDirectory.mkdirs()
        }

        val photoFile = File(
            photoDirectory,
            "NOWHERE_${System.currentTimeMillis()}.jpg"
        )

        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )

        // 위치와 방향은 여기(버튼을 누른 순간)가 아니라
        // 사진을 찍고 돌아온 순간에 saveCapturedPhoto()에서 저장한다.
        pendingPhotoFile = photoFile
        pendingPhotoUri = uri

        cameraLauncher.launch(uri)
    }

    private fun saveCapturedPhoto() {
        val file = pendingPhotoFile
        val uri = pendingPhotoUri

        pendingPhotoFile = null
        pendingPhotoUri = null

        // 사진을 찍고 돌아온 지금 이 순간의 위치와 방향
        val captureLocation = latestLocation

        if (file == null || uri == null || captureLocation == null) {
            toast("위치를 알 수 없어 사진을 저장하지 못했어요. 다시 찍어 주세요.")
            return
        }

        val record = PhotoRecord(
            id = UUID.randomUUID().toString(),
            photoUri = uri.toString(),

            timestamp = System.currentTimeMillis(),

            latitude = captureLocation.latitude,
            longitude = captureLocation.longitude,
            altitude = captureLocation.altitude,

            locationAccuracy = captureLocation.accuracy,

            azimuth = directionSensor.azimuth,
            directionAccuracy = directionSensor.accuracy,

            transportMode = movementDetector.currentMode.name
        )

        photoDatabase.add(record)

        // 사진 파일 자체에도 촬영 위치·시각·방향을 EXIF로 기록
        PhotoExifWriter.write(file, record)

        // 화면에서 결과를 보여 주고 분류를 고르게 한다 (건너뛰면 "분류 안 됨")
        js("NW.onCaptured(${UiData.photo(record, categoryStore)});")

        Log.d(
            "NOWHERE",
            "사진 기록: ${record.latitude}, ${record.longitude}, " +
                    "방향=${record.azimuth}, 위치정확도=${record.locationAccuracy}, " +
                    "방향정확도=${record.directionAccuracy}"
        )

    }

    private fun checkAndRequestPermissions() {
        val permissionsNeeded = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsNeeded.add(Manifest.permission.ACTIVITY_RECOGNITION)
        }

        if (permissionsNeeded.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                this,
                permissionsNeeded.toTypedArray(),
                LOCATION_PERMISSION_REQUEST
            )
        } else {
            startTracking()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        when (requestCode) {
            LOCATION_PERMISSION_REQUEST -> {
                // 동작 인식은 꺼져 있어도 위치만 있으면 기록한다 (이동 상태는 GPS 속도로 짐작)
                locationDenied = !hasLocationPermission()
                if (locationDenied) js("NW.onPermission('denied');") else startTracking()
            }

            CAMERA_PERMISSION_REQUEST -> {
                if (grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                ) {
                    beginPhotoCapture()
                } else {
                    js("NW.needPermission('camera');")
                }
            }
        }
    }

    @SuppressLint("MissingPermission") // hasLocationPermission()으로 확인한다
    private fun startTracking() {
        if (tracking || !hasLocationPermission()) return
        tracking = true
        locationDenied = false

        movementDetector.startDetection { mode ->
            Log.d("NOWHERE", "이동 수단 감지: $mode")
        }

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // 방금 확보된 위치가 있으면 즉시 사용. 오래된 위치는 사진에 틀린 곳을 남기므로 쓰지 않는다.
        fusedLocationClient.lastLocation.addOnSuccessListener { location ->
            if (location == null || latestLocation != null) return@addOnSuccessListener
            val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
            if (age < 60_000_000_000L) {
                latestLocation = location
                sendLive(null)
            }
        }

        val locationRequest =
            LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                5000L
            )
                .setMinUpdateDistanceMeters(5f)
                .setMinUpdateIntervalMillis(2000L)
                .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return

                latestLocation = location

                movementDetector.updateSpeed(location)

                movementDatabase.addRecord(
                    location,
                    movementDetector.currentMode
                )

                sendLive(movementDatabase.getRecentRecords(1).firstOrNull())

                Log.d(
                    "NOWHERE",
                    "위치 기록: ${location.latitude}, ${location.longitude}, " +
                            "정확도=${location.accuracy}m, " +
                            "이동수단=${movementDetector.currentMode}, " +
                            "속도=${location.speed * 3.6f} km/h"
                )
            }
        }

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            locationCallback,
            mainLooper
        )

        Log.d("NOWHERE", "Fused Location 위치 추적 시작됨")
    }


override fun onDestroy() {
    captureHandler.removeCallbacksAndMessages(null)
    imageWorker.shutdownNow()
    pageReady = false
    directionSensor.stop()
    movementDetector.stopDetection()

    if (::fusedLocationClient.isInitialized &&
        ::locationCallback.isInitialized
    ) {
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    Log.d(
        "NOWHERE",
        "이동 기록=${movementDatabase.getTotalRecords()}, " +
                "사진 기록=${photoDatabase.getTotalRecords()}"
    )

    super.onDestroy()
}

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!pageReady) {
            finish()
            return
        }
        // 열린 창이나 사진부터 닫고, 지도까지 돌아왔으면 앱을 나간다
        webView.evaluateJavascript("NW.back()") { handled ->
            if (handled != "true") finish()
        }
    }

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 102

        /** "전체 기간" 지도에 그리는 최근 위치 수 */
        private const val ALL_DAYS_LIMIT = 1000
    }
}
