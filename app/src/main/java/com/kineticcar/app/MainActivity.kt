package com.kineticcar.app

import android.annotation.SuppressLint
import androidx.fragment.app.FragmentActivity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import com.google.firebase.messaging.FirebaseMessaging
import android.graphics.Color
import android.graphics.Rect
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.os.Build
import android.window.OnBackInvokedCallback
import android.view.View
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import android.widget.TextView
import org.json.JSONObject
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

private class EdgeSwipeWebView(
    context: Context,
    private val onBackGesture: () -> Unit
) : WebView(context) {
    private val edgeWidth = 28f * resources.displayMetrics.density
    private val swipeThreshold = 84f * resources.displayMetrics.density
    private var startX = 0f
    private var startY = 0f
    private var trackingEdge = false
    private var gestureHandled = false

    init {
        // Android's predictive system-back gesture can consume touches at the
        // screen edge before WebView receives them. Reserve the same narrow
        // edge strips for the app gesture so Reports/Services can navigate
        // back without the Activity being finished by Android.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                val edge = edgeWidth.toInt().coerceAtLeast(1)
                val h = view.height
                val w = view.width
                if (w > 0 && h > 0) {
                    systemGestureExclusionRects = listOf(
                        Rect(0, 0, edge, h),
                        Rect(w - edge, 0, w, h)
                    )
                }
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                trackingEdge = startX <= edgeWidth || startX >= width - edgeWidth
                gestureHandled = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureHandled) return true
                if (trackingEdge) {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    val inwardSwipe = (startX <= edgeWidth && dx > 0f) ||
                        (startX >= width - edgeWidth && dx < 0f)
                    if (inwardSwipe && kotlin.math.abs(dx) >= swipeThreshold &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f
                    ) {
                        gestureHandled = true
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        onBackGesture()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gestureHandled) {
                    gestureHandled = false
                    trackingEdge = false
                    return true
                }
                trackingEdge = false
            }
        }
        return super.dispatchTouchEvent(event)
    }
}

class MainActivity : FragmentActivity() {
    private val session = DiagnosticSessionController()
    private var webView: WebView? = null
    private var nativeBridge: KineticWebBridge? = null
    private var biometricBridge: KineticBiometricBridge? = null
    private var pendingFileChooser: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequestCode = 7402
    private val backupSaveRequestCode = 7403
    private val backupOpenRequestCode = 7404
    private var systemBackCallback: OnBackInvokedCallback? = null
    private var pendingBackupContent: String? = null
    private var pendingBackupFilePath: String? = null
    private val backupIoExecutor = Executors.newSingleThreadExecutor()
    private var pendingNotificationRoute: String? = null
    private var pendingNotificationId: String? = null

    private val vaultLockHandler = Handler(Looper.getMainLooper())
    private var backgroundedAt = 0L
    private val lockVaultRunnable = Runnable {
        if (!isFinishing) {
            webView?.evaluateJavascript(
                "window.kcLockVaultFromNative && window.kcLockVaultFromNative()", null
            )
        }
    }
    private val notificationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            webView?.post {
                when (intent?.action) {
                    KineticFirebaseMessagingService.ACTION_FCM_TOKEN_CHANGED -> {
                        webView?.evaluateJavascript(
                            "window.onNativeFcmTokenChanged && window.onNativeFcmTokenChanged()", null
                        )
                    }
                    else -> webView?.evaluateJavascript(
                        "window.onNativeNotificationsChanged && window.onNativeNotificationsChanged()", null
                    )
                }
            }
        }
    }
    private lateinit var fallback: TextView
    private val trustedHost = "appassets.androidplatform.net"
    private val trustedPrefix = "https://$trustedHost/assets/kinetic/"

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // API 33+ uses RECEIVER_NOT_EXPORTED; older releases do not expose receiver flags.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingBackupFilePath = savedInstanceState?.getString(STATE_PENDING_BACKUP_FILE_PATH)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ensureNotificationChannel()
        pendingNotificationRoute = intent?.getStringExtra("kinetic_notification_route")
        pendingNotificationId = intent?.getStringExtra("kinetic_notification_id")
        val notificationFilter = IntentFilter(KineticNotificationStore.ACTION).apply {
            addAction(KineticFirebaseMessagingService.ACTION_FCM_TOKEN_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(notificationReceiver, notificationFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(notificationReceiver, notificationFilter)
        }
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            getSharedPreferences("kinetic_fcm", MODE_PRIVATE).edit()
                .putString("fcm_token", token)
                .putLong("fcm_token_updated_at", System.currentTimeMillis())
                .remove("fcm_token_error").apply()
            sendBroadcast(
                Intent(KineticFirebaseMessagingService.ACTION_FCM_TOKEN_CHANGED)
                    .setPackage(packageName)
            )
        }
        if (Build.VERSION.SDK_INT >= 33) {
            systemBackCallback = OnBackInvokedCallback { dispatchSystemBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                systemBackCallback!!
            )
        }
        openKineticUi()
    }

    @Deprecated("Android runtime permission result callback")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == KineticWebBridge.REQUEST_NOTIFICATION_PERMISSION) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            notificationPermissionPrefs().edit().putBoolean(KEY_LAST_PERMISSION_GRANTED, granted).apply()
            notifyWebNotificationPermission(granted)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            val channel = android.app.NotificationChannel(
                KineticWebBridge.NOTIFICATION_CHANNEL_ID,
                "Kinetic Car",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "تنبيهات الصيانة والحساب من Kinetic Car"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun openKineticUi() {
        fallback = TextView(this).apply {
            text = "تعذر تحميل واجهة Kinetic محلياً. أعد تشغيل التطبيق أو تحقق من سلامة ملفات التطبيق."
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(7, 27, 34))
            setPadding(32, 48, 32, 32)
            textDirection = View.TEXT_DIRECTION_RTL
        }
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        val view = EdgeSwipeWebView(this) { dispatchEdgeBack() }
        webView = view
        view.setBackgroundColor(Color.rgb(7, 27, 34))
        KineticWebViewZoomPolicy.disableZoom(view)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            // Packaged files are served through WebViewAssetLoader. Android keeps both
            // deprecated file-URL cross-origin permissions disabled by default on API 16+.
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                pendingFileChooser?.onReceiveValue(null)
                pendingFileChooser = filePathCallback
                return try {
                    val intent = fileChooserParams.createIntent()
                    startActivityForResult(intent, fileChooserRequestCode)
                    true
                } catch (_: Exception) {
                    pendingFileChooser?.onReceiveValue(null)
                    pendingFileChooser = null
                    false
                }
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url.toString()
                if (KineticWebViewPolicy.isTrustedAppAsset(url)) {
                    return loader.shouldInterceptRequest(request.url)
                }
                if (KineticWebViewPolicy.isAllowedRemoteResource(url)) return null
                return WebResourceResponse(
                    "text/plain", "UTF-8", 403, "Blocked by Kinetic WebView policy",
                    mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(ByteArray(0))
                )
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = !KineticWebViewPolicy.isAllowedNavigation(request.url.toString())

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                dispatchPendingNotificationRoute()
                handleNotificationPermissionOnPageReady()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                if (request.isForMainFrame) showFallback(view)
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                showFallback(view)
                return true
            }
        }

        // Install before the first trusted document executes; all other navigation is denied.
        nativeBridge = KineticWebBridge(
            this, session,
            { filename, content -> requestBackupSave(filename, content) },
            { requestBackupOpen() },
            onDiagnosticResult = { requestId, result ->
                webView?.post {
                    webView?.evaluateJavascript(
                        "window.onNativeDiagnosticResult && window.onNativeDiagnosticResult(" +
                            JSONObject.quote(requestId) + "," + JSONObject.quote(result) + ")", null
                    )
                }
            },
            onClearCodesConfirmation = { approved ->
                webView?.post {
                    webView?.evaluateJavascript(
                        "window.onNativeClearCodesConfirmation && window.onNativeClearCodesConfirmation($approved)", null
                    )
                }
            }
        )
        view.addJavascriptInterface(nativeBridge!!, KineticWebBridge.BRIDGE_NAME)
        biometricBridge = KineticBiometricBridge(this, view)
        view.addJavascriptInterface(biometricBridge!!, KineticBiometricBridge.BRIDGE_NAME)
        setContentView(view)
        view.loadUrl(trustedPrefix + "index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingNotificationRoute = intent.getStringExtra("kinetic_notification_route")
        pendingNotificationId = intent.getStringExtra("kinetic_notification_id")
        dispatchPendingNotificationRoute()
    }

    private fun dispatchPendingNotificationRoute() {
        val route = pendingNotificationRoute ?: return
        val view = webView ?: return
        if (view.progress < 100) return
        pendingNotificationRoute = null
        val notificationId = pendingNotificationId
        // Only messages already stored by our own service may appear in the inbox.
        if (notificationId != null) KineticNotificationStore.markRead(this, notificationId)
        pendingNotificationId = null
        if (route != "home" && route != "notifications") return
        view.post {
            view.evaluateJavascript(
                "window.onNativeNotificationOpened && window.onNativeNotificationOpened(" + JSONObject.quote(route) + ")", null
            )
        }
    }

    private fun dispatchEdgeBack() {
        // Keep this path separate from onBackPressed and the visible back button.
        val view = webView ?: return
        // Edge swipes use a dedicated web handler so Reports/Services can return
        // to Home without changing the hardware/visible back-button behavior.
        view.evaluateJavascript(
            "(function(){try{return window.__kineticHandleEdgeBack ? window.__kineticHandleEdgeBack() : false;}catch(e){return false;}})()"
        ) { handled ->
            if (handled != "true" && !isFinishing) dispatchSystemBack(allowFinish = false)
        }
    }

    private fun dispatchSystemBack(allowFinish: Boolean = true) {
        val view = webView ?: return
        // A WebView callback failure is never permission to terminate the Activity.
        // The page explicitly returns HOME only when its actual home screen is active.
        view.evaluateJavascript(
            "(function(){try{if(window.__kineticHandleSystemBack){var r=window.__kineticHandleSystemBack();if(r===true)return true;if(r==='HOME')return 'HOME';}return window.__kineticIsHome===true?'HOME':false;}catch(e){return false;}})()"
        ) { result ->
            if (isFinishing || result == "true") return@evaluateJavascript
            if (allowFinish && result == "\"HOME\"") {
                finish()
            } else {
                // A failed/missing page handler must return safely to the SPA root.
                view.evaluateJavascript(
                    "(function(){var home=document.querySelector('.kc-home-nav-item[data-main-section=home]');if(home){home.click();return true;}if(typeof window.home==='function'){window.home();return true;}return false;})()",
                    null
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingBackupContent?.let { content ->
            try {
                val file = File(cacheDir, "kinetic-pending-backup-${UUID.randomUUID()}.json")
                file.writeText(content, Charsets.UTF_8)
                pendingBackupFilePath = file.absolutePath
                pendingBackupContent = null
            } catch (_: Exception) {
                // Keep the in-memory copy for the current Activity if persistence fails.
            }
        }
        outState.putString(STATE_PENDING_BACKUP_FILE_PATH, pendingBackupFilePath)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33) dispatchSystemBack()
        else super.onBackPressed()
    }

    @Deprecated("Handled for Android WebView file chooser compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == backupSaveRequestCode) {
            val content = pendingBackupContent
            val backupPath = pendingBackupFilePath
            pendingBackupContent = null
            pendingBackupFilePath = null
            val destination = data?.data
            if (resultCode != RESULT_OK || destination == null || (content == null && backupPath == null)) {
                backupPath?.let { File(it).delete() }
                notifyBackupSaveResult(false)
                return
            }
            backupIoExecutor.execute {
                val success = try {
                    val backupContent = content ?: File(backupPath!!).readText(Charsets.UTF_8)
                    contentResolver.openOutputStream(destination, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(backupContent)
                    } ?: throw IllegalStateException("Unable to open destination")
                    true
                } catch (_: Exception) { false }
                backupPath?.let { File(it).delete() }
                runOnUiThread { notifyBackupSaveResult(success) }
            }
            return
        }
        if (requestCode == backupOpenRequestCode) {
            val source = data?.data
            if (resultCode != RESULT_OK || source == null) {
                notifyBackupOpenResult(null)
                return
            }
            backupIoExecutor.execute {
                val content = try {
                    contentResolver.openInputStream(source)?.use { input ->
                        // Enforce the limit while reading so a huge file cannot exhaust memory.
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (out.size() + count > 10 * 1024 * 1024) {
                                throw IllegalStateException("Backup exceeds 10 MB")
                            }
                            out.write(buffer, 0, count)
                        }
                        String(out.toByteArray(), Charsets.UTF_8)
                    } ?: throw IllegalStateException("Unable to read selected backup")
                } catch (_: Exception) { null }
                runOnUiThread { notifyBackupOpenResult(content) }
            }
            return
        }
        if (requestCode != fileChooserRequestCode) return
        val callback = pendingFileChooser ?: return
        pendingFileChooser = null
        val results = if (resultCode == RESULT_OK) {
            WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                ?: data?.data?.let { arrayOf(it) }
        } else null
        callback.onReceiveValue(results)
    }


    private fun requestBackupSave(filename: String, content: String): Boolean {
        if (pendingBackupContent != null || pendingBackupFilePath != null ||
            content.toByteArray(Charsets.UTF_8).size > 10 * 1024 * 1024
        ) return false
        pendingBackupContent = content
        return try {
            val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "kinetic-car-backup.json" }
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, safeName)
            }
            startActivityForResult(intent, backupSaveRequestCode)
            true
        } catch (_: Exception) {
            pendingBackupContent = null
            pendingBackupFilePath?.let { File(it).delete() }
            pendingBackupFilePath = null
            false
        }
    }

    private fun requestBackupOpen(): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            startActivityForResult(intent, backupOpenRequestCode)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun notifyBackupOpenResult(content: String?) {
        val view = webView ?: return
        val value = content?.let { JSONObject.quote(it) } ?: "null"
        view.post { view.evaluateJavascript("window.onNativeBackupOpened && window.onNativeBackupOpened($value)", null) }
    }

    private fun notifyBackupSaveResult(success: Boolean) {
        val view = webView ?: return
        view.post { view.evaluateJavascript("window.onNativeBackupSaved && window.onNativeBackupSaved(${success})", null) }
    }

    private fun showFallback(failedView: WebView) {
        pendingFileChooser?.onReceiveValue(null)
        pendingFileChooser = null
        if (webView !== failedView) return
        failedView.removeJavascriptInterface(KineticWebBridge.BRIDGE_NAME)
        failedView.removeJavascriptInterface(KineticBiometricBridge.BRIDGE_NAME)
        failedView.stopLoading()
        failedView.loadUrl("about:blank")
        failedView.removeAllViews()
        failedView.destroy()
        webView = null
        setContentView(fallback)
    }

    override fun onPause() {
        vaultLockHandler.removeCallbacks(lockVaultRunnable)
        backgroundedAt = android.os.SystemClock.elapsedRealtime()
        vaultLockHandler.postDelayed(lockVaultRunnable, 60_000L)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        vaultLockHandler.removeCallbacks(lockVaultRunnable)
        // Handler delays pause during deep sleep; elapsedRealtime does not.
        if (backgroundedAt > 0L &&
            android.os.SystemClock.elapsedRealtime() - backgroundedAt >= 60_000L) {
            lockVaultRunnable.run()
        }
        backgroundedAt = 0L
        // Detect permission changes made from Android App Info settings.
        if (webView?.progress == 100) syncNotificationPermissionFromSystem()
    }

    private fun notificationPermissionPrefs() =
        getSharedPreferences("kinetic_notification_permission", MODE_PRIVATE)

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun handleNotificationPermissionOnPageReady() {
        if (Build.VERSION.SDK_INT < 33) {
            syncNotificationPermissionFromSystem()
            return
        }
        if (hasNotificationPermission()) {
            syncNotificationPermissionFromSystem()
            return
        }
        @Suppress("DEPRECATION")
        val version = if (Build.VERSION.SDK_INT >= 28) packageManager.getPackageInfo(packageName, 0).longVersionCode
            else packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
        val prefs = notificationPermissionPrefs()
        if (prefs.getLong(KEY_PERMISSION_PROMPT_VERSION, -1L) == version) {
            prefs.edit().putBoolean(KEY_LAST_PERMISSION_GRANTED, false).apply()
            return
        }
        // Ask once on the first app launch for each installed app version.
        prefs.edit().putLong(KEY_PERMISSION_PROMPT_VERSION, version)
            .putBoolean(KEY_LAST_PERMISSION_GRANTED, false).apply()
        requestPermissions(
            arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
            KineticWebBridge.REQUEST_NOTIFICATION_PERMISSION
        )
    }

    private fun syncNotificationPermissionFromSystem() {
        val granted = hasNotificationPermission()
        val prefs = notificationPermissionPrefs()
        val wasGranted = prefs.getBoolean(KEY_LAST_PERMISSION_GRANTED, false)
        prefs.edit().putBoolean(KEY_LAST_PERMISSION_GRANTED, granted).apply()
        if (granted && !wasGranted) notifyWebNotificationPermission(true)
    }

    private fun notifyWebNotificationPermission(granted: Boolean) {
        webView?.post {
            webView?.evaluateJavascript(
                "window.onNativeNotificationPermissionChanged && window.onNativeNotificationPermissionChanged($granted)",
                null
            )
        }
    }

    companion object {
        private const val STATE_PENDING_BACKUP_FILE_PATH = "pending_backup_file_path"
        private const val KEY_PERMISSION_PROMPT_VERSION = "prompted_app_version"
        private const val KEY_LAST_PERMISSION_GRANTED = "last_permission_granted"
    }

    override fun onDestroy() {
        vaultLockHandler.removeCallbacks(lockVaultRunnable)
        try { unregisterReceiver(notificationReceiver) } catch (_: Exception) { }
        pendingFileChooser?.onReceiveValue(null)
        pendingFileChooser = null
        nativeBridge?.close()
        nativeBridge = null
        biometricBridge?.close()
        webView?.removeJavascriptInterface(KineticBiometricBridge.BRIDGE_NAME)
        biometricBridge = null
        webView?.apply {
            removeJavascriptInterface(KineticWebBridge.BRIDGE_NAME)
            stopLoading()
            loadUrl("about:blank")
            removeAllViews()
            destroy()
        }
        webView = null
        backupIoExecutor.shutdown()
        super.onDestroy()
    }
}
