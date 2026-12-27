package com.kineticcar.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private val session = DiagnosticSessionController()
    private var webView: WebView? = null
    private val trustedHost = "appassets.androidplatform.net"
    private val trustedPrefix = "https://$trustedHost/assets/kinetic/"
    private val supabaseHost = "mqueluipemntapgerbpg.supabase.co"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openKineticUi()
    }

    private fun openKineticUi() {
        val fallback = TextView(this).apply {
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
                val uri = request.url
                if (uri.scheme == "https" && uri.host == trustedHost) {
                    return loader.shouldInterceptRequest(uri)
                }
                if (uri.scheme == "https" && uri.host == supabaseHost) return null
                return WebResourceResponse(
                    "text/plain", "UTF-8", 403, "Blocked by Kinetic WebView policy",
                    mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(ByteArray(0))
                )
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url
                return !(uri.scheme == "https" && uri.host == trustedHost &&
                    uri.path.orEmpty().startsWith("/assets/kinetic/"))
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                if (request.isForMainFrame) setContentView(fallback)
            }
        }

        // The bridge is read-only. Navigation is locked to the app-owned asset origin.
        view.addJavascriptInterface(KineticWebBridge { session.state }, KineticWebBridge.BRIDGE_NAME)
        setContentView(view)
        view.loadUrl(trustedPrefix + "index.html")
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
