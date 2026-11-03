package com.smart2ye.anter

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progressBar: ProgressBar
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private lateinit var contactsBridge: ContactsBridge

    companion object {
        private const val DEFAULT_START_URL = "https://anter-1.onrender.com/"
        private val APP_VERSION: String = com.smart2ye.anter.BuildConfig.VERSION_NAME
    }

    private val fileChooserLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback ?: return@registerForActivityResult
            filePathCallback = null
            val data = result.data
            val uris: Array<Uri>? = when {
                result.resultCode != RESULT_OK -> null
                data?.clipData != null -> {
                    val count = data.clipData!!.itemCount
                    Array(count) { i -> data.clipData!!.getItemAt(i).uri }
                }
                data?.data != null -> arrayOf(data.data!!)
                else -> null
            }
            callback.onReceiveValue(uris)
        }

    private val permissionLauncher: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.any { !it }) {
                Toast.makeText(this, "بعض الصلاحيات مرفوضة — قد لا تعمل بعض الميزات.", Toast.LENGTH_SHORT).show()
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)

        setContentView(R.layout.activity_main)
        webView = findViewById(R.id.webView)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        progressBar = findViewById(R.id.progressBar)

        // نسخة واحدة من الجسر (كان الخطأ: نسختان)
        contactsBridge = ContactsBridge(this, webView)
        webView.addJavascriptInterface(contactsBridge, "AnterContacts")

        // جسر المشاركة الأصلية (Android Share Sheet)
        webView.addJavascriptInterface(ShareBridge(this), "AnterShare")

        // جسر تنزيل الصور إلى Download/ANTER/
        webView.addJavascriptInterface(DownloadBridge(this), "AnterDownload")

        // جسر التحكم في إشعارات الخلفية
        webView.addJavascriptInterface(NotificationBridge(this), "AnterNotifications")

        requestBasePermissions()
        configureWebView()

        swipeRefresh.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
        swipeRefresh.setColorSchemeColors(
            androidx.core.content.ContextCompat.getColor(this, R.color.anter_primary),
            androidx.core.content.ContextCompat.getColor(this, R.color.anter_cyan)
        )
        swipeRefresh.setProgressBackgroundColorSchemeColor(0xFFFFFFFF.toInt())
        swipeRefresh.setDistanceToTriggerSync(280)
        swipeRefresh.setOnRefreshListener {
            webView.reload()
            webView.postDelayed({ swipeRefresh.isRefreshing = false }, 5000)
        }

        val startUrl = intent?.data?.takeIf { it.host == "anter-1.onrender.com" }?.toString()
            ?: DEFAULT_START_URL
        webView.loadUrl(startUrl)
        if (NotificationBridge.isEnabled(this)) {
            startNotifService()
        }
        webView.postDelayed({ checkForUpdates() }, 3000)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    // تأكيد الخروج بدل الخروج الفوري
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("خروج")
                        .setMessage("هل تريد إغلاق ANTER؟")
                        .setPositiveButton("خروج") { _, _ ->
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            }
        })
    }

    private fun requestBasePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        needed += Manifest.permission.CAMERA
        needed += Manifest.permission.RECORD_AUDIO
        needed += Manifest.permission.MODIFY_AUDIO_SETTINGS
        permissionLauncher.launch(needed.toTypedArray())
    }

    private fun checkForUpdates() {
        Thread {
            try {
                val url = URL("https://api.github.com/repos/smart2ye/anter-webview-apk/releases/latest")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "ANTERApp/$APP_VERSION")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                if (conn.responseCode != 200) { conn.disconnect(); return@Thread }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val tag = JSONObject(body).optString("tag_name", "").trimStart('v', 'V')
                if (tag.isBlank()) return@Thread
                if (isNewer(tag, APP_VERSION)) {
                    runOnUiThread { showUpdateDialog(tag) }
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split('.').mapNotNull { it.toIntOrNull() }
        val l = local.split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    private fun showUpdateDialog(newVersion: String) {
        AlertDialog.Builder(this)
            .setTitle("تحديث متوفر")
            .setMessage("يتوفر إصدار جديد من ANTER ($newVersion).\n\nنوصي بالتحديث للحصول على آخر الميزات والتحسينات.")
            .setPositiveButton("تحميل") { _, _ ->
                try {
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://github.com/smart2ye/anter-webview-apk/releases/latest/download/ANTER_app.apk"
                    ))
                    startActivity(i)
                } catch (_: Exception) {}
            }
            .setNegativeButton("لاحقاً", null)
            .show()
    }

    private fun startNotifService() {
        try {
            val i = Intent(this, NotificationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(i)
            } else {
                startService(i)
            }
        } catch (_: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.takeIf { it.host == "anter-1.onrender.com" }?.let {
            webView.loadUrl(it.toString())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(false)
        settings.userAgentString = settings.userAgentString + " ANTERApp/$APP_VERSION"

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.isScrollbarFadingEnabled = true
        webView.overScrollMode = View.OVER_SCROLL_NEVER

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val scheme = url.scheme?.lowercase() ?: ""
                val host = url.host ?: return false

                // schemes خاصة — افتحها في التطبيق المناسب
                if (scheme == "mailto" || scheme == "tel" || scheme == "sms" ||
                    scheme == "whatsapp" || scheme == "intent" ||
                    scheme == "tg" || scheme == "market") {
                    return openExternal(url)
                }

                val savedHost = try {
                    Uri.parse(DEFAULT_START_URL).host
                } catch (_: Exception) { null }

                val allowed = host.endsWith("onrender.com") ||
                              (savedHost != null && host == savedHost) ||
                              host == "localhost" ||
                              host == "127.0.0.1" ||
                              host == "10.0.2.2"

                return if (allowed) {
                    false
                } else {
                    openExternal(url)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                progressBar.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    swipeRefresh.isRefreshing = false
                    Toast.makeText(
                        this@MainActivity,
                        "تعذر الاتصال. تحقق من الشبكة.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                // نرفض geolocation دائمًا (لا نحتاجه في ANTER)
                callback.invoke(origin, false, false)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(fileChooserParams.createIntent())
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }

        // تنزيل APK من صفحة الهبوط
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimeType)
                request.addRequestHeader("User-Agent", userAgent)
                request.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url))
                request.setDescription("جارٍ التنزيل...")
                val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
                request.setTitle(filename)
                request.allowScanningByMediaScanner()
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)

                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "بدأ التنزيل: $filename", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                // إن فشل التنزيل الداخلي، افتح المتصفح
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
            }
        }
    }

    private fun openExternal(url: Uri): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, url).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            true
        } catch (_: Exception) {
            Toast.makeText(this, "لا يوجد تطبيق يفتح هذا الرابط.", Toast.LENGTH_SHORT).show()
            true
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == ContactsBridge.PERMISSION_REQUEST_CODE) {
            val granted = grantResults.isNotEmpty() &&
                          grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            // نستخدم نفس النسخة (كان الخطأ: نسخة جديدة)
            contactsBridge.onPermissionResult(granted)
        }
    }

    override fun onPause() { super.onPause(); webView.onPause() }
    override fun onResume() { super.onResume(); webView.onResume() }
    override fun onDestroy() { super.onDestroy(); webView.destroy() }
}
