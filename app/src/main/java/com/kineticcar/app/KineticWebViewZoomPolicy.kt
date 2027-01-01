package com.kineticcar.app

import android.webkit.WebView

/**
 * Keeps the native Android app at a fixed viewport scale.
 * Scrolling and normal touch interactions remain enabled.
 */
internal object KineticWebViewZoomPolicy {
    fun disableZoom(webView: WebView) {
        webView.settings.apply {
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
    }
}
