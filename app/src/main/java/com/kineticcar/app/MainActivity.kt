package com.kineticcar.app

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.Manifest
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import com.google.firebase.messaging.FirebaseMessaging
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private val session = DiagnosticSessionController()
    private var webView: WebView? = null
    private lateinit var fallback: TextView
    private val trustedHost = "appassets.androidplatform.net"
    private val trustedPrefix = "https://$trustedHost/assets/kinetic/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureNotificationChannel()
        refreshFcmRegistrationToken()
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
            webView?.post {
                webView?.evaluateJavascript(
                    "window.onNativeNotificationPermissionChanged && window.onNativeNotificationPermissionChanged($granted)",
                    null
                )
            }
        }
    }

    private fun refreshFcmRegistrationToken() {
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                KineticFirebaseMessagingService.persistToken(this, token)
                webView?.post {
                    webView?.evaluateJavascript(
                        "window.KCSupabase?.registerFcmToken?.()",
                        null
                    )
                }
            }
            .addOnFailureListener { error ->
                // FCM token retrieval can be retried by Firebase; never block app startup.
                android.util.Log.w("KineticFCM", "Unable to refresh registration token", error)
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
                description = "تنبيهات الصيانة والمركبات من Kinetic Car"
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
        val view = WebView(this)
        webView = view
        view.setBackgroundColor(Color.rgb(7, 27, 34))
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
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
                if (url.startsWith(trustedPrefix)) {
                    view.evaluateJavascript(
                        "window.KCSupabase?.registerFcmToken?.()",
                        null
                    )
                }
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
        view.addJavascriptInterface(KineticWebBridge(activity = this, sessionState = { session.state }), KineticWebBridge.BRIDGE_NAME)
        setContentView(view)
        view.loadUrl(trustedPrefix + "index.html")
    }

    private fun showFallback(failedView: WebView) {
        if (webView !== failedView) return
        failedView.removeJavascriptInterface(KineticWebBridge.BRIDGE_NAME)
        failedView.stopLoading()
        failedView.loadUrl("about:blank")
        failedView.removeAllViews()
        failedView.destroy()
        webView = null
        setContentView(fallback)
    }

    override fun onDestroy() {
        webView?.apply {
            removeJavascriptInterface(KineticWebBridge.BRIDGE_NAME)
            stopLoading()
            loadUrl("about:blank")
            removeAllViews()
            destroy()
        }
        webView = null
        super.onDestroy()
    }
}
