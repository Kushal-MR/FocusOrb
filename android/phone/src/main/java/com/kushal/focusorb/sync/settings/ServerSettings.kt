package com.kushal.focusorb.sync.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Credentials(val url: String, val token: String, val revision: String)

// Some keyboards add a space after each dot, even in a field meant for addresses.
internal fun cleanServerAddress(input: String) = input.filterNot { it.isWhitespace() }.trimEnd('/')

internal fun serverAddress(input: String, debug: Boolean): URI {
    val uri = URI(cleanServerAddress(input))
    require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null &&
        uri.path.isNullOrEmpty() && (uri.scheme == "https" ||
            (debug && uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1"))))
    return uri
}

class ServerSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("sync_credentials", Context.MODE_PRIVATE)
    val url: String get() = prefs.getString("url", "").orEmpty()
    val revision: String get() = prefs.getString("revision", "").orEmpty()

    private fun key(): SecretKey {
        val alias = "focusorb.device"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private val debug get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private fun address(input: String) = serverAddress(input, debug)
    internal fun acceptsAddress(input: String): Boolean = runCatching { address(input) }.isSuccess

    fun save(input: String, token: String) = synchronized(lock) {
        val uri = address(input)
        require(token.isNotBlank() && token.all { it.code in 33..126 })
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray())
        check(prefs.edit().putString("url", uri.toString())
            .putString("token", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("revision", UUID.randomUUID().toString()).commit())
    }

    fun load(): Credentials? = synchronized(lock) {
        val data = prefs.getString("token", null) ?: return@synchronized null
        // A release APK may be installed over a debug APK on this phone.
        val server = runCatching { address(url) }.getOrNull() ?: return@synchronized null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = Base64.decode(prefs.getString("iv", null), Base64.DEFAULT)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        val token = try { cipher.doFinal(Base64.decode(data, Base64.DEFAULT)) } catch (_: AEADBadTagException) {
            // The key is gone, for example after a phone-cloning tool copied only the settings.
            // The token can never be read again, so ask for a new one instead of failing silently.
            prefs.edit().remove("token").remove("iv").remove("revision").commit()
            return@synchronized null
        }
        Credentials(server.toString(), String(token, Charsets.UTF_8), revision)
    }

    private companion object { val lock = Any() }
}
