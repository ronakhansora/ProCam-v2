package com.procam.geotag

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import androidx.webkit.WebViewAssetLoader
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var fallbackLocationListener: LocationListener? = null
    private var latestLocation: Location? = null
    private var lastGeocodedKey: String = ""
    private var lastGeocodedAddress: String = ""
    private val geocodeExecutor = Executors.newSingleThreadExecutor()

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback
        fileUploadCallback = null
        if (callback == null) return@registerForActivityResult
        val data = result.data
        val uris = if (result.resultCode == RESULT_OK && data != null) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        pendingWebPermissionRequest?.let { req ->
            if (camGranted) req.grant(req.resources) else req.deny()
            pendingWebPermissionRequest = null
        }
        startNativeLocationUpdates()
        webView.evaluateJavascript("window.onNativePermissionsUpdated && window.onNativePermissionsUpdated();", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        val container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(webView)
        setContentView(container)

        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.addJavascriptInterface(ProCamBridge(), "ProCamAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                latestLocation?.let { pushLocationToWeb(it) }
                if (lastGeocodedAddress.isNotBlank()) {
                    pushAddressToWeb(lastGeocodedAddress)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val needsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    if (needsCamera && ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.CAMERA
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingWebPermissionRequest = request
                        requestAppPermissions()
                    } else {
                        request.grant(request.resources)
                    }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(fileChooserParams.createIntent())
                    true
                } catch (e: Exception) {
                    fileUploadCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){ return window.handleAndroidBack ? window.handleAndroidBack() : false; })()"
                ) { res ->
                    if (res != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        requestAppPermissions()
        webView.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")
    }

    override fun onResume() {
        super.onResume()
        startNativeLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        stopNativeLocationUpdates()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopNativeLocationUpdates()
        geocodeExecutor.shutdownNow()
    }

    private fun hasFineLocation(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAnyLocation(): Boolean {
        return hasFineLocation() || ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isLocationEnabled(): Boolean {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            true
        }
    }

    private fun handleNewLocation(loc: Location) {
        val prev = latestLocation
        // Prefer fresher or more accurate fixes
        if (prev != null) {
            val ageDeltaMs = loc.time - prev.time
            val isMuchWorse = loc.accuracy > prev.accuracy * 2.5f && ageDeltaMs < 15_000L
            if (isMuchWorse) return
        }
        latestLocation = loc
        pushLocationToWeb(loc)
        resolveNativeAddress(loc.latitude, loc.longitude)
    }

    @SuppressLint("MissingPermission")
    private fun startNativeLocationUpdates() {
        if (!hasAnyLocation()) return
        stopNativeLocationUpdates()

        // 1. Primary: Google Play Services High-Accuracy Fused GPS
        try {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                .setMinUpdateIntervalMillis(1000L)
                .setWaitForAccurateLocation(false)
                .build()

            val cb = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    handleNewLocation(loc)
                }
            }
            locationCallback = cb
            fusedLocationClient.requestLocationUpdates(request, cb, Looper.getMainLooper())
            requestSingleFreshFix()
        } catch (_: Exception) {
            // Fall through to Android LocationManager
        }

        // 2. Secondary: Direct Android GPS_PROVIDER listener for hardware satellite lock
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    handleNewLocation(loc)
                }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            fallbackLocationListener = listener
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 1f, listener, Looper.getMainLooper())
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 5f, listener, Looper.getMainLooper())
            }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestSingleFreshFix() {
        if (!hasAnyLocation()) return
        try {
            val cts = CancellationTokenSource()
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    if (loc != null) handleNewLocation(loc)
                }
        } catch (_: Exception) {
        }
    }

    private fun stopNativeLocationUpdates() {
        locationCallback?.let {
            try { fusedLocationClient.removeLocationUpdates(it) } catch (_: Exception) {}
        }
        locationCallback = null
        fallbackLocationListener?.let {
            try {
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                lm.removeUpdates(it)
            } catch (_: Exception) {}
        }
        fallbackLocationListener = null
    }

    private fun pushLocationToWeb(loc: Location) {
        val altStr = if (loc.hasAltitude() && !loc.altitude.isNaN()) loc.altitude.toString() else "null"
        val isPrecise = hasFineLocation()
        val js = "window.onNativeLocationUpdate && window.onNativeLocationUpdate(${loc.latitude}, ${loc.longitude}, ${loc.accuracy}, $altStr, $isPrecise);"
        runOnUiThread {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun pushAddressToWeb(address: String) {
        val safeJson = JSONObject.quote(address)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.onNativeAddressUpdate && window.onNativeAddressUpdate($safeJson);",
                null
            )
        }
    }

    private fun resolveNativeAddress(lat: Double, lon: Double) {
        val key = String.format(Locale.US, "%.5f,%.5f", lat, lon)
        if (key == lastGeocodedKey && lastGeocodedAddress.isNotBlank()) return
        lastGeocodedKey = key

        if (!Geocoder.isPresent()) return
        geocodeExecutor.execute {
            try {
                val geocoder = Geocoder(this, Locale.getDefault())
                @Suppress("DEPRECATION")
                val list = geocoder.getFromLocation(lat, lon, 1)
                if (!list.isNullOrEmpty()) {
                    val a = list[0]
                    val fullLine = a.getAddressLine(0)
                    val formatted = if (!fullLine.isNullOrBlank()) {
                        fullLine
                    } else {
                        listOfNotNull(
                            a.featureName,
                            a.subLocality,
                            a.locality,
                            a.adminArea,
                            a.postalCode
                        ).distinct().joinToString(", ")
                    }
                    if (formatted.isNotBlank()) {
                        lastGeocodedAddress = formatted
                        pushAddressToWeb(formatted)
                    }
                }
            } catch (_: Exception) {
                // WebView Nominatim fallback will handle address if native Geocoder is offline
            }
        }
    }

    private fun requestAppPermissions() {
        val perms = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (cleaned.lowercase(Locale.US).endsWith(".jpg") || cleaned.lowercase(Locale.US).endsWith(".jpeg")) {
            cleaned
        } else {
            "$cleaned.jpg"
        }
    }

    private fun writeStampedJpegToCache(
        base64Jpeg: String,
        fileName: String,
        lat: Double,
        lon: Double,
        alt: Double,
        hasGps: Boolean,
        dateTimeExif: String,
        areaText: String
    ): File {
        val pureBase64 = if (base64Jpeg.contains(",")) base64Jpeg.substringAfter(",") else base64Jpeg
        val bytes = Base64.decode(pureBase64, Base64.DEFAULT)

        val shareDir = File(cacheDir, "shared_photos").apply { mkdirs() }
        val safeName = sanitizeFileName(fileName)
        val outFile = File(shareDir, safeName)
        FileOutputStream(outFile).use { it.write(bytes) }

        try {
            val exif = ExifInterface(outFile.absolutePath)
            if (hasGps && !lat.isNaN() && !lon.isNaN()) {
                exif.setLatLong(lat, lon)
                if (!alt.isNaN()) {
                    exif.setAltitude(alt)
                }
                val nowUtc = Date()
                val utcDateFmt = SimpleDateFormat("yyyy:MM:dd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val utcTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, utcDateFmt.format(nowUtc))
                exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, utcTimeFmt.format(nowUtc))
            }
            if (dateTimeExif.isNotBlank()) {
                exif.setAttribute(ExifInterface.TAG_DATETIME, dateTimeExif)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateTimeExif)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, dateTimeExif)
            }
            if (areaText.isNotBlank()) {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, areaText)
            }
            exif.setAttribute(ExifInterface.TAG_MAKE, "Pro Cam")
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Pro Cam Android v2.0")
            exif.saveAttributes()
        } catch (_: Exception) {
        }
        return outFile
    }

    inner class ProCamBridge {

        @JavascriptInterface
        fun isAndroidApp(): Boolean = true

        @JavascriptInterface
        fun requestPermissions() {
            runOnUiThread { requestAppPermissions() }
        }

        @JavascriptInterface
        fun openLocationSettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun openAppPermissionSettings() {
            runOnUiThread {
                try {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun requestFreshLocation() {
            runOnUiThread {
                startNativeLocationUpdates()
                requestSingleFreshFix()
            }
        }

        @JavascriptInterface
        fun getLocationStatus(): String {
            val obj = JSONObject()
            obj.put("hasFine", hasFineLocation())
            obj.put("hasAny", hasAnyLocation())
            obj.put("gpsEnabled", isLocationEnabled())
            return obj.toString()
        }

        @JavascriptInterface
        fun getNativeLocation(): String {
            val obj = JSONObject()
            val loc = latestLocation
            if (loc != null) {
                obj.put("ok", true)
                obj.put("lat", loc.latitude)
                obj.put("lon", loc.longitude)
                obj.put("accuracy", loc.accuracy.toDouble())
                if (loc.hasAltitude()) obj.put("altitude", loc.altitude)
                obj.put("isPrecise", hasFineLocation())
                obj.put("address", lastGeocodedAddress)
                obj.put("timestamp", loc.time)
            } else {
                obj.put("ok", false)
                obj.put("hasFine", hasFineLocation())
                obj.put("gpsEnabled", isLocationEnabled())
                obj.put("error", "waiting_for_fix")
            }
            return obj.toString()
        }

        @JavascriptInterface
        fun openInMaps(lat: Double, lon: Double) {
            runOnUiThread {
                try {
                    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(Pro%20Cam%20Location)")
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun savePhotoToGallery(
            base64Jpeg: String,
            fileName: String,
            lat: Double,
            lon: Double,
            alt: Double,
            hasGps: Boolean,
            dateTimeExif: String,
            areaText: String
        ): String {
            val res = JSONObject()
            try {
                val cachedFile = writeStampedJpegToCache(
                    base64Jpeg, fileName, lat, lon, alt, hasGps, dateTimeExif, areaText
                )
                val safeName = cachedFile.name

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ProCam")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore insert returned null")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        cachedFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    res.put("ok", true)
                    res.put("savedTo", "Pictures/ProCam/$safeName")
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "ProCam"
                    ).apply { mkdirs() }
                    val dest = File(dir, safeName)
                    cachedFile.copyTo(dest, overwrite = true)
                    MediaScannerConnection.scanFile(
                        this@MainActivity,
                        arrayOf(dest.absolutePath),
                        arrayOf("image/jpeg"),
                        null
                    )
                    res.put("ok", true)
                    res.put("savedTo", dest.absolutePath)
                }
            } catch (e: Exception) {
                res.put("ok", false)
                res.put("error", e.message ?: "Save failed")
            }
            return res.toString()
        }

        @JavascriptInterface
        fun shareToWhatsApp(
            base64Jpeg: String,
            fileName: String,
            caption: String,
            asDocument: Boolean,
            lat: Double,
            lon: Double,
            alt: Double,
            hasGps: Boolean,
            dateTimeExif: String,
            areaText: String
        ): Boolean {
            return try {
                val outFile = writeStampedJpegToCache(
                    base64Jpeg, fileName, lat, lon, alt, hasGps, dateTimeExif, areaText
                )
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    outFile
                )

                val mimeType = if (asDocument) "application/octet-stream" else "image/jpeg"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    if (caption.isNotBlank()) {
                        putExtra(Intent.EXTRA_TEXT, caption)
                    }
                    clipData = ClipData.newRawUri(outFile.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                val whatsappPkg = when {
                    packageManager.getLaunchIntentForPackage("com.whatsapp") != null -> "com.whatsapp"
                    packageManager.getLaunchIntentForPackage("com.whatsapp.w4b") != null -> "com.whatsapp.w4b"
                    else -> null
                }

                runOnUiThread {
                    if (whatsappPkg != null) {
                        intent.setPackage(whatsappPkg)
                        try {
                            startActivity(intent)
                        } catch (_: Exception) {
                            intent.setPackage(null)
                            startActivity(Intent.createChooser(intent, "Share Pro Cam Photo"))
                        }
                    } else {
                        startActivity(Intent.createChooser(intent, "Share Pro Cam Photo"))
                    }
                }
                true
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Share error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
                false
            }
        }
    }
}
