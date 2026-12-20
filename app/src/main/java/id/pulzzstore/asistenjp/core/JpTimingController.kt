package id.pulzzstore.asistenjp.core

import android.content.Context
import org.json.JSONObject
import kotlin.math.max

enum class CheckStatus {
    READY,
    ON_BREAK,
    NUMBER_COOLDOWN,
    ERROR_BACKOFF
}

data class CheckDecision(
    val allowed: Boolean,
    val status: CheckStatus,
    val waitMs: Long = 0L
)

class JpTimingController(context: Context) {
    private val prefs = context.getSharedPreferences("jp_timing_state", Context.MODE_PRIVATE)

    private val lastJpMap = mutableMapOf<String, Long>()
    private val customCooldownMap = mutableMapOf<String, Long>()
    private val failureUntilMap = mutableMapOf<String, Long>()

    private var lastGlobalJpAt = 0L
    private var sessionStartedAt = 0L
    private var breakUntilMs = 0L

    private var activeNumber: String? = null
    private var activeCheckStartedAt = 0L

    init {
        loadState()
    }

    @Synchronized
    fun onSessionStarted(nowMs: Long = System.currentTimeMillis()) {
        if (sessionStartedAt == 0L || nowMs < sessionStartedAt) {
            sessionStartedAt = nowMs
        }
    }

    @Synchronized
    fun onSessionStopped() {
        sessionStartedAt = 0L
        activeNumber = null
        activeCheckStartedAt = 0L
    }

    @Synchronized
    fun setCustomCooldownMs(rawNumber: String, cooldownMs: Long?) {
        val key = AdminEntry.normalizeNumber(rawNumber)
        if (cooldownMs == null) {
            customCooldownMap.remove(key)
        } else {
            customCooldownMap[key] = max(0L, cooldownMs)
        }
        saveState()
    }

    @Synchronized
    fun resetNumber(rawNumber: String) {
        val key = AdminEntry.normalizeNumber(rawNumber)
        lastJpMap.remove(key)
        failureUntilMap.remove(key)
        saveState()
    }

    @Synchronized
    fun beginCheck(
        rawNumber: String,
        settings: SettingsData,
        overrideCooldownSec: Int? = null,
        nowMs: Long = System.currentTimeMillis()
    ): CheckDecision {
        val key = AdminEntry.normalizeNumber(rawNumber)
        val activeWindowMs = settings.activeWindowMin * 60_000L
        val breakDurationMs = settings.breakDurationMin * 60_000L
        val errorBackoffMs = settings.errorBackoffSec * 1_000L

        // 1. Cek apakah sedang istirahat berkala
        val currentBreakWait = remainingBreakMs(settings, nowMs)
        if (currentBreakWait > 0L) {
            return CheckDecision(false, CheckStatus.ON_BREAK, currentBreakWait)
        }

        if (settings.autoBreakEnabled) {
            if (sessionStartedAt == 0L || nowMs < sessionStartedAt) {
                sessionStartedAt = nowMs
            } else if (nowMs - sessionStartedAt >= activeWindowMs) {
                breakUntilMs = nowMs + breakDurationMs
                sessionStartedAt = breakUntilMs
                saveState()
                return CheckDecision(false, CheckStatus.ON_BREAK, breakDurationMs)
            }
        }

        // 2. Cek apakah nomor sedang di-skip sementara karena timeout UI sebelumnya
        val errUntil = failureUntilMap[key] ?: 0L
        if (errUntil > nowMs && errUntil - nowMs <= max(errorBackoffMs * 4L, 600_000L)) {
            return CheckDecision(false, CheckStatus.ERROR_BACKOFF, errUntil - nowMs)
        } else if (errUntil != 0L) {
            failureUntilMap.remove(key)
        }

        // 3. Poin 1.b: Cek cooldown khusus nomor yang sama (default 10 detik)
        val defaultCdMs = settings.defaultCooldownSec * 1_000L
        val effectiveCdMs = when {
            overrideCooldownSec != null -> overrideCooldownSec * 1_000L
            customCooldownMap.containsKey(key) -> customCooldownMap[key] ?: defaultCdMs
            else -> defaultCdMs
        }
        val elapsed = elapsedSince(lastJpMap[key] ?: 0L, nowMs)
        if (elapsed < effectiveCdMs) {
            return CheckDecision(false, CheckStatus.NUMBER_COOLDOWN, effectiveCdMs - elapsed)
        }

        // Poin 1.a: Mulai hitung durasi total siklus dari saat cek dimulai
        activeNumber = key
        activeCheckStartedAt = nowMs
        return CheckDecision(true, CheckStatus.READY, 0L)
    }

    @Synchronized
    fun activeCycleStartMs(rawNumber: String): Long {
        val key = AdminEntry.normalizeNumber(rawNumber)
        return if (activeNumber == key && activeCheckStartedAt > 0L) activeCheckStartedAt else System.currentTimeMillis()
    }

    /** Dipanggil jika hasil cek menyatakan belum perlu JP (langsung skip tanpa menunggu 10 detik). */
    @Synchronized
    fun finishCheckSkip() {
        activeNumber = null
        activeCheckStartedAt = 0L
    }

    /**
     * Hitung sisa waktu tunggu sebelum JP dieksekusi:
     * ambil yang terlama antara sisa total siklus 10 dtk (1.a), jarak JP global, atau waktu istirahat.
     */
    @Synchronized
    fun remainingWaitBeforeJp(
        rawNumber: String,
        settings: SettingsData,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val key = AdminEntry.normalizeNumber(rawNumber)
        val minCycleMs = settings.minCycleSec * 1_000L
        val minGlobalGapMs = settings.globalGapSec * 1_000L
        val breakWait = remainingBreakMs(settings, nowMs)

        val cycleElapsed = if (activeNumber == key && activeCheckStartedAt > 0L) {
            elapsedSince(activeCheckStartedAt, nowMs)
        } else {
            Long.MAX_VALUE
        }
        val cycleWait = if (cycleElapsed == Long.MAX_VALUE) 0L else max(0L, minCycleMs - cycleElapsed)

        val gapElapsed = elapsedSince(lastGlobalJpAt, nowMs)
        val gapWait = if (gapElapsed == Long.MAX_VALUE) 0L else max(0L, minGlobalGapMs - gapElapsed)

        return maxOf(cycleWait, gapWait, breakWait)
    }

    @Synchronized
    fun markJpSuccess(rawNumber: String, nowMs: Long = System.currentTimeMillis()) {
        val key = AdminEntry.normalizeNumber(rawNumber)
        lastJpMap[key] = nowMs
        lastGlobalJpAt = nowMs
        failureUntilMap.remove(key)
        activeNumber = null
        activeCheckStartedAt = 0L
        saveState()
    }

    @Synchronized
    fun markFailure(rawNumber: String, settings: SettingsData, nowMs: Long = System.currentTimeMillis()) {
        val key = AdminEntry.normalizeNumber(rawNumber)
        failureUntilMap[key] = nowMs + settings.errorBackoffSec * 1_000L
        activeNumber = null
        activeCheckStartedAt = 0L
        saveState()
    }

    private fun remainingBreakMs(settings: SettingsData, nowMs: Long): Long {
        if (!settings.autoBreakEnabled || breakUntilMs == 0L) return 0L
        val maxBreakMs = settings.breakDurationMin * 60_000L
        val diff = breakUntilMs - nowMs
        if (diff <= 0L || diff > maxBreakMs) {
            breakUntilMs = 0L
            return 0L
        }
        return diff
    }

    private fun elapsedSince(pastMs: Long, nowMs: Long): Long {
        if (pastMs <= 0L || nowMs < pastMs) return Long.MAX_VALUE
        return nowMs - pastMs
    }

    private fun loadState() {
        lastGlobalJpAt = prefs.getLong("last_global_jp", 0L)
        breakUntilMs = prefs.getLong("break_until", 0L)
        readJsonMap(prefs.getString("last_jp_map", "{}"), lastJpMap)
        readJsonMap(prefs.getString("custom_cd_map", "{}"), customCooldownMap)
        readJsonMap(prefs.getString("failure_until_map", "{}"), failureUntilMap)
    }

    private fun saveState() {
        prefs.edit()
            .putLong("last_global_jp", lastGlobalJpAt)
            .putLong("break_until", breakUntilMs)
            .putString("last_jp_map", toJsonString(lastJpMap))
            .putString("custom_cd_map", toJsonString(customCooldownMap))
            .putString("failure_until_map", toJsonString(failureUntilMap))
            .apply()
    }

    private fun readJsonMap(raw: String?, target: MutableMap<String, Long>) {
        if (raw.isNullOrBlank()) return
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                target[k] = obj.optLong(k, 0L)
            }
        } catch (_: Exception) {
            // abaikan jika JSON lama rusak
        }
    }

    private fun toJsonString(map: Map<String, Long>): String {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return obj.toString()
    }
}
