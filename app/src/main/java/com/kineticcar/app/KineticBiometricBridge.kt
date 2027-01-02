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

    private enum class PromptAction { ENROLL, AUTHENTICATE }

    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val executor = ContextCompat.getMainExecutor(activity)
    private var pendingAction: PromptAction? = null
    private var pendingEnrollmentSecret: ByteArray? = null
    private var activePrompt: BiometricPrompt? = null
    @Volatile private var closed = false
    @Volatile private var arabic = true

    fun close() {
        closed = true
        try { activePrompt?.cancelAuthentication() } catch (_: Exception) { }
        finishOperation()
    }

    @JavascriptInterface
    fun getStatus(): String {
        val result = BiometricManager.from(activity)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        val keyAvailable = isKeystoreKeyUsable()
        val credentialStored = hasStoredCredential()
        val configured = credentialStored && keyAvailable
        return JSONObject()
            .put("available", result == BiometricManager.BIOMETRIC_SUCCESS)
            .put("enabled", configured)
            .put("canAuthenticate", result)
            .put("keyAvailable", keyAvailable)
            .put("credentialStored", credentialStored)
            .put("credentialInvalidated", credentialStored && !keyAvailable)
            .toString()
    }

    @JavascriptInterface
    fun enroll(secret: String, language: String) {
        arabic = language.trim().equals("ar", ignoreCase = true)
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
        if (!beginOperation(PromptAction.ENROLL)) {
            callback("onNativeBiometricEnrolled", false, "busy")
            return
        }
        try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            pendingEnrollmentSecret = secret.toByteArray(Charsets.UTF_8)
            val prompt = createPrompt(PromptAction.ENROLL)
            activePrompt = prompt
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(if (arabic) "تفعيل الدخول بالبصمة" else "Enable biometric unlock")
                    .setSubtitle(if (arabic) "أكد هويتك لحفظ اعتماد فتح الخزنة بأمان." else "Confirm your identity to securely save the vault unlock credential.")
                    .setNegativeButtonText(if (arabic) "إلغاء" else "Cancel")
                    .build(),
                BiometricPrompt.CryptoObject(cipher)
            )
        } catch (_: Exception) {
            finishOperation()
            callback("onNativeBiometricEnrolled", false, "enrollment-error")
        }
    }

    @JavascriptInterface
    fun authenticate(language: String) {
        arabic = language.trim().equals("ar", ignoreCase = true)
        activity.runOnUiThread { authenticateOnMain() }
    }

    private fun authenticateOnMain() {
        if (!hasStoredCredential()) {
            callback("onNativeBiometricUnlocked", false, "not-enrolled")
            return
        }
        if (!isStrongBiometricAvailable()) {
            callback("onNativeBiometricUnlocked", false, "biometric-unavailable")
            return
        }
        if (!beginOperation(PromptAction.AUTHENTICATE)) {
            callback("onNativeBiometricUnlocked", false, "busy")
            return
        }
        try {
            val key = getExistingKey()
            val ivText = prefs.getString("iv", null)
                ?: throw IllegalStateException("Missing biometric IV")
            val encryptedText = prefs.getString("ciphertext", null)
                ?: throw IllegalStateException("Missing biometric ciphertext")
            val iv = Base64.decode(ivText, Base64.NO_WRAP)
            val encrypted = Base64.decode(encryptedText, Base64.NO_WRAP)
            if (iv.size != 12 || encrypted.isEmpty()) {
                throw IllegalStateException("Invalid biometric credential")
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val prompt = createPrompt(PromptAction.AUTHENTICATE)
            activePrompt = prompt
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(if (arabic) "فتح خزنة Kinetic Car" else "Unlock Kinetic Car Vault")
                    .setSubtitle(if (arabic) "استخدم البصمة للمتابعة." else "Use your fingerprint to continue.")
                    .setNegativeButtonText(if (arabic) "استخدام كلمة المرور" else "Use password")
                    .build(),
                BiometricPrompt.CryptoObject(cipher)
            )
        } catch (_: Exception) {
            finishOperation()
            clearEnrollment()
            callback("onNativeBiometricUnlocked", false, "credential-invalidated")
        }
    }

    /**
     * The web layer calls this only after the vault password/recovery key has
     * been verified. It removes the biometric shortcut, never the encrypted vault.
     */
    @JavascriptInterface
    fun disable() {
        activity.runOnUiThread {
            activePrompt?.cancelAuthentication()
            finishOperation()
            clearEnrollment()
            callback("onNativeBiometricDisabled", true, "disabled")
        }
    }

    private fun beginOperation(action: PromptAction): Boolean {
        if (pendingAction != null) return false
        pendingAction = action
        return true
    }

    private fun finishOperation() {
        pendingEnrollmentSecret?.fill(0)
        pendingEnrollmentSecret = null
        pendingAction = null
        activePrompt = null
    }

    private fun createPrompt(action: PromptAction): BiometricPrompt {
        return BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                when (action) {
                    PromptAction.ENROLL -> completeEnrollment(result)
                    PromptAction.AUTHENTICATE -> completeAuthentication(result)
                }
                finishOperation()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                finishOperation()
                val callbackName = if (action == PromptAction.ENROLL) {
                    "onNativeBiometricEnrolled"
                } else {
                    "onNativeBiometricUnlocked"
                }
                callback(callbackName, false, errorCode.toString())
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // A non-matching biometric is not terminal; keep the system prompt open.
            }
        })
    }

    private fun completeEnrollment(result: BiometricPrompt.AuthenticationResult) {
        val secret = pendingEnrollmentSecret
        try {
            if (secret == null || secret.isEmpty()) {
                throw IllegalStateException("Missing pending vault credential")
            }
            val cipher = result.cryptoObject?.cipher
                ?: throw IllegalStateException("Missing authorized cipher")
            val encrypted = cipher.doFinal(secret)
            val iv = cipher.iv ?: throw IllegalStateException("Missing IV")
            val persisted = prefs.edit()
                .putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit()
            if (!persisted) throw IllegalStateException("Could not persist biometric credential")
            callback("onNativeBiometricEnrolled", true, "enabled")
        } catch (_: Exception) {
            clearEnrollment()
            callback("onNativeBiometricEnrolled", false, "encryption-error")
        } finally {
            secret?.fill(0)
        }
    }

    private fun completeAuthentication(result: BiometricPrompt.AuthenticationResult) {
        try {
            val cipher = result.cryptoObject?.cipher
                ?: throw IllegalStateException("Missing authorized cipher")
            val encryptedText = prefs.getString("ciphertext", null)
                ?: throw IllegalStateException("Missing biometric ciphertext")
            val encrypted = Base64.decode(encryptedText, Base64.NO_WRAP)
            val secret = cipher.doFinal(encrypted).toString(Charsets.UTF_8)
            if (secret.isBlank()) throw IllegalStateException("Empty vault credential")
            callback("onNativeBiometricUnlocked", true, secret)
        } catch (_: Exception) {
            clearEnrollment()
            callback("onNativeBiometricUnlocked", false, "decrypt-error")
        }
    }

    private fun isStrongBiometricAvailable(): Boolean =
        BiometricManager.from(activity).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        ) == BiometricManager.BIOMETRIC_SUCCESS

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
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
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

    private fun hasStoredCredential(): Boolean {
        val iv = prefs.getString("iv", null)
        val ciphertext = prefs.getString("ciphertext", null)
        return !iv.isNullOrBlank() && !ciphertext.isNullOrBlank()
    }

    private fun hasKeystoreKey(): Boolean = try {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        store.containsAlias(KEY_ALIAS)
    } catch (_: Exception) {
        false
    }

    private fun isKeystoreKeyUsable(): Boolean {
        if (!hasKeystoreKey()) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getExistingKey())
            true
        } catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun clearEnrollment() {
        prefs.edit().clear().commit()
        try {
            KeyStore.getInstance(KEYSTORE).apply { load(null); deleteEntry(KEY_ALIAS) }
        } catch (_: Exception) {
            // The vault password remains the recovery path if Android Keystore is unavailable.
        }
        pendingEnrollmentSecret?.fill(0)
        pendingEnrollmentSecret = null
    }

    private fun callback(name: String, success: Boolean, value: String) {
        // The bridge may be closed after this callback is queued but before the
        // WebView processes it. Check lifecycle state again on the WebView thread.
        if (closed || activity.isFinishing || activity.isDestroyed) return
        val payload = JSONObject.quote(value)
        webView.post {
            if (closed || activity.isFinishing || activity.isDestroyed) {
                return@post
            }
            try {
                webView.evaluateJavascript(
                    "window.$name && window.$name($success, $payload)",
                    null
                )
            } catch (_: RuntimeException) {
                // A teardown race must not crash the Activity.
            }
        }
    }
}