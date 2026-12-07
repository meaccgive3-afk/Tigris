package com.leslie.tvhome.cloud

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * salOS Cloud settings and the per-device token. The token is encrypted with an AES-GCM key that
 * lives in the Android Keystore, so the preference file alone is useless. No secret is shipped in
 * the APK: the token is issued after the owner approves this TV's pairing code.
 */
class CloudStore(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("salos_cloud", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** Owner choice: let SmartThings put the TV to sleep. Off by default. */
    var allowPowerOff: Boolean
        get() = sp.getBoolean("allow_power_off", false)
        set(v) = sp.edit().putBoolean("allow_power_off", v).apply()

    var serverUrl: String
        get() = sp.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER
        set(v) = sp.edit().putString("server", v).apply()

    var linkedToSmartThings: Boolean
        get() = sp.getBoolean("st_linked", false)
        set(v) = sp.edit().putBoolean("st_linked", v).apply()

    val deviceId: String get() = sp.getString("device_id", null) ?: DEFAULT_DEVICE_ID

    fun saveDeviceId(id: String) = sp.edit().putString("device_id", id.take(64)).apply()

    fun hasToken(): Boolean = sp.contains("token")

    fun token(): String? {
        val raw = sp.getString("token", null) ?: return null
        return runCatching {
            val b = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance(AES)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
            String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    fun saveToken(token: String) {
        val c = Cipher.getInstance(AES)
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.iv + c.doFinal(token.toByteArray(Charsets.UTF_8))
        sp.edit().putString("token", Base64.encodeToString(enc, Base64.NO_WRAP)).apply()
    }

    /** Unlink this TV: the next connection needs a new pairing. */
    fun clearToken() = sp.edit().remove("token").remove("st_linked").apply()

    var lastError: String?
        get() = sp.getString("last_error", null)
        set(v) = sp.edit().apply { if (v == null) remove("last_error") else putString("last_error", v) }.apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    companion object {
        const val DEFAULT_SERVER = "https://lingering-wood-93ce.kahef7412-518.workers.dev"
        const val DEFAULT_DEVICE_ID = "salos-tv"
        private const val ALIAS = "salos_cloud_device_token"
        private const val AES = "AES/GCM/NoPadding"
    }
}
