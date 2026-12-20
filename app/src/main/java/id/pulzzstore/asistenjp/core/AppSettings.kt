package id.pulzzstore.asistenjp.core

import android.content.Context

data class SettingsData(
    val minCycleSec: Int = 10,          // Poin 1.a: total cek -> JP minimal 10 detik
    val defaultCooldownSec: Int = 10,   // Poin 1.b: default cooldown nomor sama
    val globalGapSec: Int = 10,         // Jarak aman antar 2 JP berbeda
    val stepDelayMs: Long = 600L,       // Jeda klik lambat anti-error
    val uiTimeoutMs: Long = 4500L,      // Timeout tunggu elemen layar WA
    val errorBackoffSec: Int = 30,      // Skip sementara saat UI macet
    val autoBreakEnabled: Boolean = true,
    val activeWindowMin: Int = 10,
    val breakDurationMin: Int = 3,
    val loopQueue: Boolean = true,
    val multiSelectMedia: Boolean = false,
    val dedupContentHash: Boolean = false,
    val useWaBusiness: Boolean = false,
    val forwardToCustomTarget: Boolean = false,
    val customTargetName: String = "",
    val includeKeywordsRaw: String = "",
    val excludeKeywordsRaw: String = "",
    val lastRecordedTemplate: String = ""
) {
    val targetPackage: String
        get() = if (useWaBusiness) "com.whatsapp.w4b" else "com.whatsapp"

    val includeKeywords: List<String>
        get() = includeKeywordsRaw.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }

    val excludeKeywords: List<String>
        get() = excludeKeywordsRaw.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
}

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("asisten_jp_settings", Context.MODE_PRIVATE)

    fun load(): SettingsData {
        return SettingsData(
            minCycleSec = prefs.getInt("min_cycle_sec", 10).coerceIn(1, 3600),
            defaultCooldownSec = prefs.getInt("default_cd_sec", 10).coerceIn(0, 86400),
            globalGapSec = prefs.getInt("global_gap_sec", 10).coerceIn(0, 3600),
            stepDelayMs = prefs.getLong("step_delay_ms", 600L).coerceIn(250L, 5000L),
            uiTimeoutMs = prefs.getLong("ui_timeout_ms", 4500L).coerceIn(1500L, 15000L),
            errorBackoffSec = prefs.getInt("error_backoff_sec", 30).coerceIn(5, 600),
            autoBreakEnabled = prefs.getBoolean("auto_break_enabled", true),
            activeWindowMin = prefs.getInt("active_window_min", 10).coerceIn(1, 120),
            breakDurationMin = prefs.getInt("break_duration_min", 3).coerceIn(1, 60),
            loopQueue = prefs.getBoolean("loop_queue", true),
            multiSelectMedia = prefs.getBoolean("multi_select_media", false),
            dedupContentHash = prefs.getBoolean("dedup_content_hash", false),
            useWaBusiness = prefs.getBoolean("use_wa_business", false),
            forwardToCustomTarget = prefs.getBoolean("forward_to_custom", false),
            customTargetName = prefs.getString("custom_target_name", "") ?: "",
            includeKeywordsRaw = prefs.getString("include_keywords", "") ?: "",
            excludeKeywordsRaw = prefs.getString("exclude_keywords", "") ?: "",
            lastRecordedTemplate = prefs.getString("last_recorded_template", "") ?: ""
        )
    }

    fun save(data: SettingsData) {
        prefs.edit()
            .putInt("min_cycle_sec", data.minCycleSec.coerceIn(1, 3600))
            .putInt("default_cd_sec", data.defaultCooldownSec.coerceIn(0, 86400))
            .putInt("global_gap_sec", data.globalGapSec.coerceIn(0, 3600))
            .putLong("step_delay_ms", data.stepDelayMs.coerceIn(250L, 5000L))
            .putLong("ui_timeout_ms", data.uiTimeoutMs.coerceIn(1500L, 15000L))
            .putInt("error_backoff_sec", data.errorBackoffSec.coerceIn(5, 600))
            .putBoolean("auto_break_enabled", data.autoBreakEnabled)
            .putInt("active_window_min", data.activeWindowMin.coerceIn(1, 120))
            .putInt("break_duration_min", data.breakDurationMin.coerceIn(1, 60))
            .putBoolean("loop_queue", data.loopQueue)
            .putBoolean("multi_select_media", data.multiSelectMedia)
            .putBoolean("dedup_content_hash", data.dedupContentHash)
            .putBoolean("use_wa_business", data.useWaBusiness)
            .putBoolean("forward_to_custom", data.forwardToCustomTarget)
            .putString("custom_target_name", data.customTargetName.trim())
            .putString("include_keywords", data.includeKeywordsRaw.trim())
            .putString("exclude_keywords", data.excludeKeywordsRaw.trim())
            .putString("last_recorded_template", data.lastRecordedTemplate)
            .apply()
    }

    fun saveLastTemplate(template: String) {
        prefs.edit().putString("last_recorded_template", template).apply()
    }
}
