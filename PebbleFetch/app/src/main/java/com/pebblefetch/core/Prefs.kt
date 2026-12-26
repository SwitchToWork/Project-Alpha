package com.pebblefetch.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The three settings that decide how the app looks, as one value.
 *
 * They are a single flow rather than three getters because Compose only redraws what it can observe:
 * a plain `SharedPreferences` getter changes without telling anyone, which is exactly how a palette
 * picker ends up doing nothing. One snapshot, one recomposition, no doubt.
 */
data class Look(
    val palette: String,
    val mode: String,
    val accent: String,
)

/**
 * The settings store, shared by the app and the download service.
 *
 * Every write bumps [version], a counter the screens collect: Compose then redraws the page that
 * asked, without each setting needing its own flow or the store needing to know who is looking.
 */
object Prefs {
    private lateinit var sp: SharedPreferences

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _look = MutableStateFlow(Look("sage", "system", "palette"))
    val look: StateFlow<Look> = _look

    private const val NAME = "pebblefetch"

    fun init(context: Context) {
        if (!::sp.isInitialized) {
            sp = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            _look.value = Look(palette, themeMode, accent)
        }
    }

    private fun bump() {
        _version.value = _version.value + 1
    }

    /* ------------------------------------------------------------------ look */

    var palette: String
        get() = sp.getString("palette", "sage") ?: "sage"
        set(value) {
            sp.edit().putString("palette", value).apply()
            _look.value = _look.value.copy(palette = value)
            bump()
        }

    var themeMode: String
        get() = sp.getString("theme", "system") ?: "system"
        set(value) {
            sp.edit().putString("theme", value).apply()
            _look.value = _look.value.copy(mode = value)
            bump()
        }

    var accent: String
        get() = sp.getString("accent", "palette") ?: "palette"
        set(value) {
            sp.edit().putString("accent", value).apply()
            _look.value = _look.value.copy(accent = value)
            bump()
        }

    /* --------------------------------------------------------------- fetching */

    /** Take a link from the clipboard the moment the app comes to the front. */
    var clipboardWatch: Boolean
        get() = sp.getBoolean("clipboard_watch", true)
        set(value) {
            sp.edit().putBoolean("clipboard_watch", value).apply()
            bump()
        }

    /** Drop ad, tracker and analytics links the scanner finds on a page. */
    var blockTrackers: Boolean
        get() = sp.getBoolean("block_trackers", true)
        set(value) {
            sp.edit().putBoolean("block_trackers", value).apply()
            bump()
        }

    /** Only download on an unmetered network. */
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", false)
        set(value) {
            sp.edit().putBoolean("wifi_only", value).apply()
            bump()
        }

    /** How many files may download at once. */
    var maxConcurrent: Int
        get() = sp.getInt("concurrent", 2).coerceIn(1, 4)
        set(value) {
            sp.edit().putInt("concurrent", value.coerceIn(1, 4)).apply()
            bump()
        }

    /** How many connections one file is split across. 1 is a plain single-stream download. */
    var connections: Int
        get() = sp.getInt("connections", 4).coerceIn(1, 16)
        set(value) {
            sp.edit().putInt("connections", value.coerceIn(1, 16)).apply()
            bump()
        }

    /** A ceiling on how fast a download may run, in KB/s. 0 means no ceiling. */
    var speedLimitKb: Int
        get() = sp.getInt("speed_limit_kb", 0).coerceAtLeast(0)
        set(value) {
            sp.edit().putInt("speed_limit_kb", value.coerceAtLeast(0)).apply()
            bump()
        }

    /** Only download between [scheduleStart] and [scheduleEnd], in minutes from midnight. */
    var scheduleEnabled: Boolean
        get() = sp.getBoolean("schedule_enabled", false)
        set(value) {
            sp.edit().putBoolean("schedule_enabled", value).apply()
            bump()
        }

    var scheduleStart: Int
        get() = sp.getInt("schedule_start", 0).coerceIn(0, 1439)
        set(value) {
            sp.edit().putInt("schedule_start", value.coerceIn(0, 1439)).apply()
            bump()
        }

    var scheduleEnd: Int
        get() = sp.getInt("schedule_end", 1439).coerceIn(0, 1439)
        set(value) {
            sp.edit().putInt("schedule_end", value.coerceIn(0, 1439)).apply()
            bump()
        }

    /** Block ad and tracker requests in the browser tab. */
    var browserBlockAds: Boolean
        get() = sp.getBoolean("browser_block", true)
        set(value) {
            sp.edit().putBoolean("browser_block", value).apply()
            bump()
        }

    /** Hide the empty boxes and overlays an advert leaves behind, once its script is blocked. */
    var browserHidePlaceholders: Boolean
        get() = sp.getBoolean("browser_cosmetic", true)
        set(value) {
            sp.edit().putBoolean("browser_cosmetic", value).apply()
            bump()
        }

    /** Unpack a finished .zip into a folder of the same name, next to the archive. */
    var autoExtract: Boolean
        get() = sp.getBoolean("auto_extract", true)
        set(value) {
            sp.edit().putBoolean("auto_extract", value).apply()
            bump()
        }

    /** The User-Agent the scanner and the downloader send. Blank means the built-in one. */
    var userAgent: String
        get() = sp.getString("user_agent", "") ?: ""
        set(value) {
            sp.edit().putString("user_agent", value).apply()
            bump()
        }
}
