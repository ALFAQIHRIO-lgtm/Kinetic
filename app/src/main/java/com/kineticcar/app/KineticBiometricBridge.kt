package com.kineticcar.app

import androidx.fragment.app.FragmentActivity
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores only an AES-GCM encrypted vault password. The key is hardware-backed
 * where supported and requires strong biometric authentication for every use.
 */
class KineticBiometricBridge(
    private val activity: FragmentActivity,
    private val webView: WebView
) {
    companion object {
        const val BRIDGE_NAME = "KineticBiometric"
        private const val PREFS = "kinetic_biometric_v1"
        private const val KEY_ALIAS = "kinetic_vault_biometric_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEYSTORE = "AndroidKeyStore"
    }

    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val executor = ContextCompat.getMainExecutor(activity)

    @JavascriptInterface
    fun getStatus(): String {
        val manager = BiometricManager.from(activity)
        val available = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
        return JSONObject().put("available", available)
            .put("enabled", prefs.contains("iv") && prefs.contains("ciphertext"))
            .toString()
    }

    @JavascriptInterface
    fun enroll(secret: String) {
        activity.runOnUiThread { enrollOnMain(secret) }
    }

    private fun enrollOnMain(secret: String) {
        if (secret.isBlank() || secret.length > 256) {
            callback("onNativeBiometricEnrolled", false, "invalid-secret")
            return
        }
        if (!isStrongBiometricAvailable()) {
            callback("onNativeBiometricEnrolled", false, "biometric-unavailable")
            return
        }
        try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val prompt = prompt("تفعيل الدخول بالبصمة", "أكد هويتك لحفظ اعتماد فتح الخزنة بأمان.")
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("تفعيل الدخول بالبصمة")
                    .setSubtitle("أكد هويتك لحماية خزنة Kinetic Car")
                    .setNegativeButtonText("إلغاء")
                    .build(),
                BiometricPrompt.CryptoObject(cipher)
            )
            pendingEnrollmentSecret = secret
        } catch (_: Exception) {
            callback("onNativeBiometricEnrolled", false, "enrollment-error")
        }
    }

    @Volatile private var pendingEnrollmentSecret: String? = null

    @JavascriptInterface
    fun authenticate() {
        activity.runOnUiThread { authenticateOnMain() }
    }

    private fun authenticateOnMain() {
        if (!prefs.contains("iv") || !prefs.contains("ciphertext")) {
            callback("onNativeBiometricUnlocked", false, "not-enrolled")
            return
        }
        if (!isStrongBiometricAvailable()) {
            callback("onNativeBiometricUnlocked", false, "biometric-unavailable")
            return
        }
        try {
            val key = getExistingKey()
            val iv = Base64.decode(prefs.getString("iv", "")!!, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            prompt("فتح خزنة Kinetic Car", "استخدم البصمة للمتابعة.")
                .authenticate(
                    BiometricPrompt.PromptInfo.Builder()
                        .setTitle("فتح خزنة Kinetic Car")
                        .setSubtitle("التحقق البيومتري مطلوب")
                        .setNegativeButtonText("استخدام كلمة المرور")
                        .build(),
                    BiometricPrompt.CryptoObject(cipher)
                )
        } catch (_: Exception) {
            clearEnrollment()
            callback("onNativeBiometricUnlocked", false, "credential-invalidated")
        }
    }

    @JavascriptInterface
    fun disable() {
        clearEnrollment()
        callback("onNativeBiometricDisabled", true, "disabled")
    }

    private fun prompt(title: String, subtitle: String): BiometricPrompt {
        return BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                val cipher = result.cryptoObject?.cipher
                if (pendingEnrollmentSecret != null) {
                    val secret = pendingEnrollmentSecret
                    pendingEnrollmentSecret = null
                    try {
                        val encrypted = cipher?.doFinal(secret!!.toByteArray(Charsets.UTF_8))
                            ?: throw IllegalStateException("Missing authorized cipher")
                        val iv = cipher.iv ?: throw IllegalStateException("Missing IV")
                        prefs.edit()
                            .putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                            .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                            .apply()
                        callback("onNativeBiometricEnrolled", true, "enabled")
                    } catch (_: Exception) {
                        callback("onNativeBiometricEnrolled", false, "encryption-error")
                    }
                } else {
                    try {
                        val encrypted = Base64.decode(prefs.getString("ciphertext", "")!!, Base64.NO_WRAP)
                        val secret = cipher?.doFinal(encrypted)?.toString(Charsets.UTF_8)
                            ?: throw IllegalStateException("Missing authorized cipher")
                        callback("onNativeBiometricUnlocked", true, secret)
                    } catch (_: Exception) {
                        clearEnrollment()
                        callback("onNativeBiometricUnlocked", false, "decrypt-error")
                    }
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                pendingEnrollmentSecret = null
                callback("onNativeBiometricResult", false, errorCode.toString())
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Keep the system prompt open; no credential is released.
            }
        })
    }

    private fun isStrongBiometricAvailable(): Boolean =
        BiometricManager.from(activity).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }

    private fun getExistingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("Biometric key missing")
    }

    private fun clearEnrollment() {
        prefs.edit().clear().apply()
        try {
            KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(KEY_ALIAS) }
        } catch (_: Exception) { }
        pendingEnrollmentSecret = null
    }

    private fun callback(name: String, success: Boolean, value: String) {
        val payload = JSONObject.quote(value)
        webView.post {
            webView.evaluateJavascript(
                "window.$name && window.$name($success, $payload)",
                null
            )
        }
    }
}
