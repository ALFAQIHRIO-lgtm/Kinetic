package com.kineticcar.app

import java.net.URI
import java.util.Locale

/**
 * Explicit URL policy for the privileged WebView.
 *
 * Only the app-owned asset origin may navigate. The configured Supabase
 * origin may serve network API resources, but never executable page content.
 */
internal object KineticWebViewPolicy {
    private const val APP_ASSET_HOST = "appassets.androidplatform.net"
    private const val APP_ASSET_PATH = "/assets/kinetic/"
    private const val SUPABASE_HOST = "mqueluipemntapgerbpg.supabase.co"

    fun isAllowedNavigation(rawUrl: String): Boolean = isTrustedAppAsset(rawUrl)

    fun isTrustedAppAsset(rawUrl: String): Boolean {
        val uri = parse(rawUrl) ?: return false
        return uri.scheme?.equals("https", ignoreCase = true) == true &&
            uri.host?.equals(APP_ASSET_HOST, ignoreCase = true) == true &&
            hasSafeAuthority(uri) &&
            uri.rawUserInfo == null &&
            uri.path.orEmpty().startsWith(APP_ASSET_PATH)
    }

    fun isAllowedRemoteResource(rawUrl: String): Boolean {
        val uri = parse(rawUrl) ?: return false
        return uri.scheme?.equals("https", ignoreCase = true) == true &&
            uri.host?.equals(SUPABASE_HOST, ignoreCase = true) == true &&
            hasSafeAuthority(uri) &&
            uri.rawUserInfo == null
    }

    private fun hasSafeAuthority(uri: URI): Boolean = uri.port == -1 || uri.port == 443

    private fun parse(rawUrl: String): URI? = try {
        URI(rawUrl)
    } catch (_: Exception) {
        null
    }
}
