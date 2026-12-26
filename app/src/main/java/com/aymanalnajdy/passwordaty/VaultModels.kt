package com.aymanalnajdy.passwordaty

import android.content.Context
import org.json.JSONObject
import java.io.File

enum class ItemCategory(val code: String, val label: String) {
    LOGIN("login", "Account"),
    CARD("card", "Credit card"),
    BANK("bank", "Bank account");

    companion object {
        fun fromCode(code: String?): ItemCategory =
            entries.firstOrNull { it.code == code } ?: LOGIN
    }
}

data class VaultItem(
    val k: ItemCategory = ItemCategory.LOGIN,
    val n: String = "",
    val u: String = "",
    val p: String = "",
    val b: String = "",
    val h: String = "",
    val num: String = "",
    val mm: String = "",
    val yy: String = "",
    val cvv: String = "",
    val acc: String = "",
    val iban: String = "",
    val t: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("k", k.code)
        put("n", n)
        put("t", t)
        when (k) {
            ItemCategory.LOGIN -> {
                put("u", u)
                put("p", p)
            }
            ItemCategory.CARD -> {
                put("b", b)
                put("h", h)
                put("num", num)
                put("mm", mm)
                put("yy", yy)
                put("cvv", cvv)
            }
            ItemCategory.BANK -> {
                put("b", b)
                put("h", h)
                put("acc", acc)
                put("iban", iban)
            }
        }
    }

    companion object {
        fun fromJson(o: JSONObject): VaultItem = VaultItem(
            k = ItemCategory.fromCode(o.optString("k", "login")),
            n = o.optString("n", ""),
            u = o.optString("u", ""),
            p = o.optString("p", ""),
            b = o.optString("b", ""),
            h = o.optString("h", ""),
            num = o.optString("num", ""),
            mm = o.optString("mm", ""),
            yy = o.optString("yy", ""),
            cvv = o.optString("cvv", ""),
            acc = o.optString("acc", ""),
            iban = o.optString("iban", ""),
            t = o.optString("t", "")
        )
    }
}

fun normalizeDigits(s: String): String =
    buildString {
        for (ch in s) {
            when (ch) {
                in '٠'..'٩' -> append((ch - '٠') + '0'.code)
                in '0'..'9' -> append(ch)
            }
        }
    }

class VaultStore(context: Context) {
    private val prefs = context.getSharedPreferences("passwordaty_prefs", Context.MODE_PRIVATE)
    private val vaultFile = File(context.filesDir, "vault.json")
    private val bioFile = File(context.filesDir, "bio_key.json")

    fun hasVault(): Boolean = vaultFile.exists() && vaultFile.length() > 0

    fun readVaultRaw(): String? = if (vaultFile.exists()) vaultFile.readText(Charsets.UTF_8) else null

    fun writeVaultRaw(json: String) {
        vaultFile.writeText(json, Charsets.UTF_8)
    }

    fun getHint(): String {
        val raw = readVaultRaw() ?: return ""
        return runCatching { JSONObject(raw).optString("hint", "") }.getOrDefault("")
    }

    fun hasRecovery(): Boolean {
        val raw = readVaultRaw() ?: return false
        return runCatching { JSONObject(raw).has("wr") }.getOrDefault(false)
    }

    fun eraseAll() {
        vaultFile.delete()
        bioFile.delete()
        CryptoEngine.deleteBiometricKey()
        prefs.edit().putBoolean("bio_enabled", false).apply()
    }

    var themeName: String
        get() = prefs.getString("theme", "Auto") ?: "Auto"
        set(value) = prefs.edit().putString("theme", value).apply()

    var autoLockMs: Long
        get() = prefs.getLong("auto_lock_ms", 120_000L)
        set(value) = prefs.edit().putLong("auto_lock_ms", value).apply()

    var autoClearClipboard: Boolean
        get() = prefs.getBoolean("auto_clear_clip", true)
        set(value) = prefs.edit().putBoolean("auto_clear_clip", value).apply()

    var defaultHolderName: String
        get() = prefs.getString("default_holder_name", "") ?: ""
        set(value) = prefs.edit().putString("default_holder_name", value.trim()).apply()

    var biometricEnabled: Boolean
        get() = prefs.getBoolean("bio_enabled", false) && bioFile.exists()
        set(value) = prefs.edit().putBoolean("bio_enabled", value).apply()

    fun saveBiometricKey(rawKey: ByteArray) {
        val enc = CryptoEngine.encryptForBiometric(rawKey)
        bioFile.writeText(enc, Charsets.UTF_8)
        biometricEnabled = true
    }

    fun loadBiometricKey(): ByteArray? {
        if (!bioFile.exists()) return null
        return runCatching { CryptoEngine.decryptFromBiometric(bioFile.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun clearBiometricKey() {
        bioFile.delete()
        CryptoEngine.deleteBiometricKey()
        biometricEnabled = false
    }
}
