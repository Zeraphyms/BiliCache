package com.bilicache.app.data.api

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BiliCookieStore(context: Context) {
    private val prefs = context.getSharedPreferences("bili_cookies_prefs", Context.MODE_PRIVATE)
    private val lock = Any()

    private val _isLoggedIn = MutableStateFlow(hasSessData())
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    private fun hasSessData(): Boolean {
        return !prefs.getString("SESSDATA", null).isNullOrBlank()
    }

    fun getAll(): Map<String, String> = synchronized(lock) {
        prefs.all.mapNotNull { (k, v) ->
            val s = v as? String
            if (!s.isNullOrBlank()) k to s else null
        }.toMap()
    }

    fun getCookieHeader(): String {
        return getAll().entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun get(name: String): String? = synchronized(lock) {
        prefs.getString(name, null)
    }

    fun put(name: String, value: String) = synchronized(lock) {
        if (name.isBlank() || value.isBlank()) return
        prefs.edit().putString(name.trim(), value.trim()).apply()
        _isLoggedIn.value = hasSessData()
    }

    fun putAll(cookies: Map<String, String>) = synchronized(lock) {
        val editor = prefs.edit()
        for ((k, v) in cookies) {
            if (k.isNotBlank() && v.isNotBlank()) {
                editor.putString(k.trim(), v.trim())
            }
        }
        editor.apply()
        _isLoggedIn.value = hasSessData()
    }

    fun importRawCookieString(raw: String): Boolean {
        val parsed = parseCookieString(raw)
        if (parsed.isEmpty()) return false
        putAll(parsed)
        return parsed.containsKey("SESSDATA")
    }

    fun clearLoginCookies() = synchronized(lock) {
        prefs.edit()
            .remove("SESSDATA")
            .remove("bili_jct")
            .remove("DedeUserID")
            .remove("DedeUserID__ckMd5")
            .remove("sid")
            .apply()
        _isLoggedIn.value = false
    }

    /**
     * Clears device/browser risk-control fingerprint cookies (e.g. buvid3/buvid4/b_nut)
     * while keeping user login cookies (SESSDATA, bili_jct, DedeUserID) and offline media intact.
     */
    fun clearDeviceFingerprintCookies() = synchronized(lock) {
        prefs.edit()
            .remove("buvid3")
            .remove("buvid4")
            .remove("b_nut")
            .remove("b_lsid")
            .remove("buvid_fp")
            .remove("buvid_fp_plain")
            .remove("_uuid")
            .remove("b_timer")
            .remove("rpdid")
            .remove("fingerprint")
            .remove("CURRENT_FNVAL")
            .remove("CURRENT_QUALITY")
            .apply()
        _isLoggedIn.value = hasSessData()
    }

    companion object {
        fun parseCookieString(raw: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            raw.split(';', '\n').forEach { part ->
                val trimmed = part.trim()
                val idx = trimmed.indexOf('=')
                if (idx > 0) {
                    val key = trimmed.substring(0, idx).trim()
                    val value = trimmed.substring(idx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty() &&
                        !key.equals("Path", ignoreCase = true) &&
                        !key.equals("Domain", ignoreCase = true) &&
                        !key.equals("Expires", ignoreCase = true) &&
                        !key.equals("Max-Age", ignoreCase = true)
                    ) {
                        map[key] = value
                    }
                }
            }
            return map
        }
    }
}
