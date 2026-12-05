package com.guochuang.fai.data.local

import android.content.Context

class PrefsManager(context: Context) {
    private val sp = context.getSharedPreferences("fai_prefs_v2", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString("server_url", "http://172.17.14.254:8080") ?: "http://172.17.14.254:8080"
        set(v) = sp.edit().putString("server_url", v.trimEnd('/')).apply()

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v).apply()

    var username: String
        get() = sp.getString("username", "") ?: ""
        set(v) = sp.edit().putString("username", v).apply()

    var displayName: String
        get() = sp.getString("display_name", "") ?: ""
        set(v) = sp.edit().putString("display_name", v).apply()

    var role: String
        get() = sp.getString("role", "operator") ?: "operator"
        set(v) = sp.edit().putString("role", v).apply()

    var lastProductionLine: String
        get() = sp.getString("last_line", "PACK一线") ?: "PACK一线"
        set(v) = sp.edit().putString("last_line", v).apply()

    var lastShift: String
        get() = sp.getString("last_shift", "白班") ?: "白班"
        set(v) = sp.edit().putString("last_shift", v).apply()

    fun isLoggedIn(): Boolean = token.isNotBlank() && username.isNotBlank()
    fun canManageTemplates(): Boolean = role == "admin" || role == "engineer"

    fun clearSession() {
        sp.edit().remove("token").remove("username").remove("display_name").remove("role").apply()
    }
}
