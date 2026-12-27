package com.kineticcar.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticWebViewPolicyTest {
    @Test
    fun permitsOnlyTheAppOwnedAssetOriginForNavigation() {
        assertTrue(KineticWebViewPolicy.isAllowedNavigation(
            "https://appassets.androidplatform.net/assets/kinetic/index.html"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedNavigation(
            "https://mqueluipemntapgerbpg.supabase.co/auth/v1/authorize"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedNavigation("https://example.com/"))
        assertFalse(KineticWebViewPolicy.isAllowedNavigation(
            "https://appassets.androidplatform.net.evil.example/assets/kinetic/index.html"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedNavigation(
            "https://appassets.androidplatform.net:8443/assets/kinetic/index.html"
        ))
    }

    @Test
    fun allowsSupabaseOnlyAsHttpsResourceOrigin() {
        assertTrue(KineticWebViewPolicy.isAllowedRemoteResource(
            "https://mqueluipemntapgerbpg.supabase.co/auth/v1/token"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedRemoteResource(
            "http://mqueluipemntapgerbpg.supabase.co/auth/v1/token"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedRemoteResource(
            "https://mqueluipemntapgerbpg.supabase.co.evil.example/"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedRemoteResource(
            "https://user@mqueluipemntapgerbpg.supabase.co/"
        ))
        assertFalse(KineticWebViewPolicy.isAllowedRemoteResource(
            "https://mqueluipemntapgerbpg.supabase.co:8443/"
        ))
    }

    @Test
    fun rejectsMalformedAndUntrustedUrls() {
        assertFalse(KineticWebViewPolicy.isTrustedAppAsset("not a url"))
        assertFalse(KineticWebViewPolicy.isAllowedRemoteResource("javascript:alert(1)"))
        assertFalse(KineticWebViewPolicy.isAllowedNavigation("file:///etc/passwd"))
    }
}
