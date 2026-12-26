package com.aymanalnajdy.passwordaty

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VaultMeta(
    val wp: JSONObject,
    val wr: JSONObject,
    val hint: String
)

data class OpenedVault(
    val rawKey: ByteArray,
    val items: List<VaultItem>,
    val meta: VaultMeta
)

object CryptoEngine {
    private const val ITERATIONS = 600_000
    private const val KEYSTORE_ALIAS = "passwordaty_bio_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private val rng = SecureRandom()

    fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    fun unb64(str: String): ByteArray = Base64.decode(str, Base64.DEFAULT)

    fun rnd(len: Int): ByteArray = ByteArray(len).also { rng.nextBytes(it) }

    fun cleanKey(k: String): String = k.uppercase().replace(Regex("[^A-Z0-9]"), "")

    fun newRecoveryKey(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val raw = rnd(24)
        val sb = StringBuilder()
        for (i in raw.indices) {
            if (i > 0 && i % 4 == 0) sb.append('-')
            sb.append(alphabet[raw[i].toInt() and 31])
        }
        return sb.toString()
    }

    fun generatePassword(len: Int): String {
        val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789!@#$%&*?"
        val out = StringBuilder(len)
        val limit = 256 - (256 % chars.length)
        val buf = ByteArray(1)
        while (out.length < len) {
            rng.nextBytes(buf)
            val v = buf[0].toInt() and 0xFF
            if (v < limit) out.append(chars[v % chars.length])
        }
        return out.toString()
    }

    private fun deriveKey(secret: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun aesEncrypt(key: SecretKey, plain: ByteArray): JSONObject {
        val iv = rnd(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain)
        return JSONObject()
            .put("iv", b64(iv))
            .put("data", b64(ct))
    }

    private fun aesDecrypt(key: SecretKey, obj: JSONObject): ByteArray {
        val iv = unb64(obj.getString("iv"))
        val ct = unb64(obj.getString("data"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    fun wrapKey(secret: String, rawVaultKey: ByteArray): JSONObject {
        val salt = rnd(16)
        val dk = deriveKey(secret, salt)
        val sealed = aesEncrypt(dk, rawVaultKey)
        sealed.put("s", b64(salt))
        return sealed
    }

    fun createVaultJson(password: String, recoveryKey: String, hint: String, items: List<VaultItem> = emptyList()): Pair<String, OpenedVault> {
        val raw = rnd(32)
        val wp = wrapKey(password, raw)
        val wr = wrapKey(cleanKey(recoveryKey), raw)
        val meta = VaultMeta(wp, wr, hint)
        val json = sealVault(raw, meta, items)
        return json to OpenedVault(raw, items, meta)
    }

    fun sealVault(rawKey: ByteArray, meta: VaultMeta, items: List<VaultItem>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        val keySpec = SecretKeySpec(rawKey, "AES")
        val sealed = aesEncrypt(keySpec, arr.toString().toByteArray(Charsets.UTF_8))
        sealed.put("wp", meta.wp)
        sealed.put("wr", meta.wr)
        sealed.put("hint", meta.hint)
        return sealed.toString()
    }

    fun openVault(jsonStr: String, secret: String, useRecovery: Boolean): OpenedVault {
        val obj = JSONObject(jsonStr)
        val wObj = if (useRecovery) obj.getJSONObject("wr") else obj.getJSONObject("wp")
        val salt = unb64(wObj.getString("s"))
        val normalized = if (useRecovery) cleanKey(secret) else secret
        val dk = deriveKey(normalized, salt)
        val rawKey = aesDecrypt(dk, wObj)
        val keySpec = SecretKeySpec(rawKey, "AES")
        val listBytes = aesDecrypt(keySpec, obj)
        val arr = JSONArray(String(listBytes, Charsets.UTF_8))
        val items = mutableListOf<VaultItem>()
        for (i in 0 until arr.length()) {
            items.add(VaultItem.fromJson(arr.getJSONObject(i)))
        }
        val meta = VaultMeta(
            wp = obj.getJSONObject("wp"),
            wr = obj.getJSONObject("wr"),
            hint = obj.optString("hint", "")
        )
        return OpenedVault(rawKey, items, meta)
    }

    fun openVaultWithRawKey(jsonStr: String, rawKey: ByteArray): OpenedVault {
        val obj = JSONObject(jsonStr)
        val keySpec = SecretKeySpec(rawKey, "AES")
        val listBytes = aesDecrypt(keySpec, obj)
        val arr = JSONArray(String(listBytes, Charsets.UTF_8))
        val items = mutableListOf<VaultItem>()
        for (i in 0 until arr.length()) {
            items.add(VaultItem.fromJson(arr.getJSONObject(i)))
        }
        val meta = VaultMeta(
            wp = obj.getJSONObject("wp"),
            wr = obj.getJSONObject("wr"),
            hint = obj.optString("hint", "")
        )
        return OpenedVault(rawKey, items, meta)
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null)
        if (existing is SecretKey) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    fun encryptForBiometric(rawVaultKey: ByteArray): String {
        val ksKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, ksKey)
        val ct = cipher.doFinal(rawVaultKey)
        val iv = cipher.iv
        return JSONObject()
            .put("iv", b64(iv))
            .put("data", b64(ct))
            .toString()
    }

    fun decryptFromBiometric(encoded: String): ByteArray {
        val obj = JSONObject(encoded)
        val ksKey = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, ksKey, GCMParameterSpec(128, unb64(obj.getString("iv"))))
        return cipher.doFinal(unb64(obj.getString("data")))
    }

    fun deleteBiometricKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(KEYSTORE_ALIAS)) ks.deleteEntry(KEYSTORE_ALIAS)
        }
    }
}
