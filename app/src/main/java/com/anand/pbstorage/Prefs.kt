package com.anand.pbstorage

import android.content.Context
import android.content.SharedPreferences

/** App settings and small bits of state (stored privately on the phone). */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("pb", Context.MODE_PRIVATE)

    private fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    private fun put(k: String, v: Any?) = sp.edit().apply {
        when (v) {
            null -> remove(k)
            is String -> putString(k, v)
            is Int -> putInt(k, v)
            is Long -> putLong(k, v)
            is Boolean -> putBoolean(k, v)
            is Set<*> -> putStringSet(k, v.map { it.toString() }.toSet())
        }
    }.apply()

    // Telegram app key: built in (GitHub secret) or typed on the sign-in screen.
    var apiId: Int
        get() = sp.getInt("apiId", BuildConfig.TG_API_ID.toIntOrNull() ?: 0)
        set(v) = put("apiId", v)
    var apiHash: String
        get() = str("apiHash", BuildConfig.TG_API_HASH)
        set(v) = put("apiHash", v)
    val hasApiKey get() = apiId > 0 && apiHash.length >= 16

    // Storage channel and index
    var mainChatId: Long
        get() = sp.getLong("mainChatId", 0L)
        set(v) = put("mainChatId", v)
    var mainChannelTitle: String
        get() = str("mainChannelTitle")
        set(v) = put("mainChannelTitle", v)
    /** Server message id of the last index backup we saw/wrote (same meaning as lastBackupMsgId on the PC). */
    var lastBackupMsgId: Long
        get() = sp.getLong("lastBackupMsgId", 0L)
        set(v) = put("lastBackupMsgId", v)
    var lastIndexSaveAt: Long
        get() = sp.getLong("lastIndexSaveAt", 0L)
        set(v) = put("lastIndexSaveAt", v)

    // General
    var language: String            // "en" | "pt" | "" (follow the phone)
        get() = str("language", "en")
        set(v) = put("language", v)
    var cameraBackup: Boolean
        get() = sp.getBoolean("cameraBackup", false)
        set(v) = put("cameraBackup", v)
    var cameraBackupSince: Long
        get() = sp.getLong("cameraBackupSince", 0L)
        set(v) = put("cameraBackupSince", v)
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifiOnly", true)
        set(v) = put("wifiOnly", v)
    var showThumbnails: Boolean
        get() = sp.getBoolean("thumbs", true)
        set(v) = put("thumbs", v)
    var autoSync: Boolean
        get() = sp.getBoolean("autoSync", true)
        set(v) = put("autoSync", v)

    // Storage & downloads
    var maxCacheGb: Int
        get() = sp.getInt("maxCacheGb", 10)
        set(v) = put("maxCacheGb", v.coerceIn(1, 500))
    var parallelDownloads: Int
        get() = sp.getInt("parallel", 4)
        set(v) = put("parallel", v.coerceIn(1, 8))
    /** Folder tree chosen with "Change" (content://… tree uri); empty = Download/Anand_PB_Storage. */
    var downloadTreeUri: String
        get() = str("downloadTree")
        set(v) = put("downloadTree", v)
    var keepStructure: Boolean
        get() = sp.getBoolean("keepStructure", true)
        set(v) = put("keepStructure", v)
    var notifyDone: Boolean
        get() = sp.getBoolean("notifyDone", true)
        set(v) = put("notifyDone", v)

    /** Paths kept offline on this phone. */
    var offlinePaths: Set<String>
        get() = sp.getStringSet("offline", emptySet()) ?: emptySet()
        set(v) = put("offline", v)

    fun clearAccount() {
        sp.edit().remove("mainChatId").remove("mainChannelTitle").remove("lastBackupMsgId").remove("offline").apply()
    }
}
