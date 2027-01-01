package com.kineticcar.app

import android.webkit.WebView
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KineticWebViewZoomPolicyTest {
    @Test
    fun disablesPinchAndBuiltInZoomWithoutDisablingWebView() {
        val webView = WebView(RuntimeEnvironment.getApplication())

        KineticWebViewZoomPolicy.disableZoom(webView)

        assertFalse(webView.settings.supportZoom())
        assertFalse(webView.settings.builtInZoomControls)
        assertFalse(webView.settings.displayZoomControls)

        webView.destroy()
    }

    @Suppress("DEPRECATION")
    @Test
    fun fileUrlCrossOriginPermissionsRemainDisabledByPlatformDefault() {
        val webView = WebView(RuntimeEnvironment.getApplication())

        assertFalse(webView.settings.allowFileAccessFromFileURLs)
        assertFalse(webView.settings.allowUniversalAccessFromFileURLs)

        webView.destroy()
    }
}
