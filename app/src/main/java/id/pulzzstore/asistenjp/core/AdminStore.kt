package id.pulzzstore.asistenjp.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AdminStore(context: Context) {
    private val prefs = context.getSharedPreferences("asisten_jp_admins", Context.MODE_PRIVATE)
    private val listeners = mutableSetOf<() -> Unit>()

    @Synchronized
    fun getAll(): List<AdminEntry> {
        val raw = prefs.getString("admins_json", "[]") ?: "[]"
        val out = mutableListOf<AdminEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val num = AdminEntry.normalizeNumber(obj.optString("number", ""))
                if (num.length < 8) continue
                val hasCustom = obj.has("customCooldownSec") && !obj.isNull("customCooldownSec")
                out.add(
                    AdminEntry(
                        number = num,
                        name = obj.optString("name", ""),
                        customCooldownSec = if (hasCustom) obj.optInt("customCooldownSec") else null,
                        enabled = obj.optBoolean("enabled", true),
                        totalJp = obj.optInt("totalJp", 0),
                        lastJpAt = obj.optLong("lastJpAt", 0L),
                        lastCheckedAt = obj.optLong("lastCheckedAt", 0L),
                        lastContentHash = obj.optString("lastContentHash", ""),
                        recordedTemplate = obj.optString("recordedTemplate", "")
                    )
                )
            }
        } catch (_: Exception) {
            // abaikan JSON rusak
        }
        return out
    }

    @Synchronized
    fun saveAll(list: List<AdminEntry>) {
        val arr = JSONArray()
        for (item in list) {
            val obj = JSONObject()
            obj.put("number", item.number)
            obj.put("name", item.name)
            if (item.customCooldownSec != null) {
                obj.put("customCooldownSec", item.customCooldownSec)
            } else {
                obj.put("customCooldownSec", JSONObject.NULL)
            }
            obj.put("enabled", item.enabled)
            obj.put("totalJp", item.totalJp)
            obj.put("lastJpAt", item.lastJpAt)
            obj.put("lastCheckedAt", item.lastCheckedAt)
            obj.put("lastContentHash", item.lastContentHash)
            obj.put("recordedTemplate", item.recordedTemplate)
            arr.put(obj)
        }
        prefs.edit().putString("admins_json", arr.toString()).apply()
        notifyChanged()
    }

    @Synchronized
    fun addOrUpdate(rawNumber: String, name: String, customCooldownSec: Int?): AdminEntry? {
        val num = AdminEntry.normalizeNumber(rawNumber)
        if (num.length < 8) return null
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == num }
        val entry = if (idx >= 0) {
            val old = list[idx]
            val updated = old.copy(
                name = if (name.isNotBlank()) name.trim() else old.name,
                customCooldownSec = customCooldownSec ?: old.customCooldownSec
            )
            list[idx] = updated
            updated
        } else {
            val created = AdminEntry(
                number = num,
                name = name.trim(),
                customCooldownSec = customCooldownSec,
                enabled = true
            )
            list.add(created)
            created
        }
        saveAll(list)
        return entry
    }

    @Synchronized
    fun bulkImport(rawText: String): Int {
        val lines = rawText.lines()
        val list = getAll().toMutableList()
        var added = 0
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split("|", ";", ",").map { it.trim() }
            val num = AdminEntry.normalizeNumber(parts[0])
            if (num.length < 8) continue
            val name = if (parts.size >= 2) parts[1] else ""
            val cd = if (parts.size >= 3) parts[2].toIntOrNull()?.coerceAtLeast(0) else null
            val idx = list.indexOfFirst { it.number == num }
            if (idx >= 0) {
                val old = list[idx]
                list[idx] = old.copy(
                    name = if (name.isNotBlank()) name else old.name,
                    customCooldownSec = cd ?: old.customCooldownSec
                )
            } else {
                list.add(AdminEntry(number = num, name = name, customCooldownSec = cd, enabled = true))
            }
            added++
        }
        if (added > 0) saveAll(list)
        return added
    }

    @Synchronized
    fun setEnabled(number: String, enabled: Boolean) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == number }
        if (idx >= 0) {
            list[idx] = list[idx].copy(enabled = enabled)
            saveAll(list)
        }
    }

    @Synchronized
    fun setCustomCooldown(number: String, cooldownSec: Int?) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == number }
        if (idx >= 0) {
            list[idx] = list[idx].copy(customCooldownSec = cooldownSec?.coerceAtLeast(0))
            saveAll(list)
        }
    }

    @Synchronized
    fun markChecked(number: String, nowMs: Long = System.currentTimeMillis()) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == number }
        if (idx >= 0) {
            list[idx] = list[idx].copy(lastCheckedAt = nowMs)
            saveAll(list)
        }
    }

    @Synchronized
    fun recordJpSuccess(number: String, contentHash: String, nowMs: Long = System.currentTimeMillis()) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == number }
        if (idx >= 0) {
            val old = list[idx]
            list[idx] = old.copy(
                totalJp = old.totalJp + 1,
                lastJpAt = nowMs,
                lastContentHash = contentHash
            )
            saveAll(list)
        }
    }

    @Synchronized
    fun saveTemplateForMatchingAdmin(headerTitle: String, templateSnippet: String): String? {
        val normTitle = headerTitle.trim().lowercase()
        val digitsTitle = AdminEntry.normalizeNumber(headerTitle)
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { entry ->
            (entry.name.isNotBlank() && normTitle.contains(entry.name.lowercase())) ||
                (digitsTitle.length >= 8 && entry.number.endsWith(digitsTitle.takeLast(8)))
        }
        if (idx >= 0) {
            list[idx] = list[idx].copy(recordedTemplate = templateSnippet)
            saveAll(list)
            return list[idx].displayLabel()
        }
        return null
    }

    @Synchronized
    fun resetStats(number: String) {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.number == number }
        if (idx >= 0) {
            list[idx] = list[idx].copy(lastJpAt = 0L, lastContentHash = "")
            saveAll(list)
        }
    }

    @Synchronized
    fun delete(number: String) {
        val list = getAll().filterNot { it.number == number }
        saveAll(list)
    }

    @Synchronized
    fun totalJpCount(): Int = getAll().sumOf { it.totalJp }

    @Synchronized
    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    @Synchronized
    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged() {
        listeners.forEach { it() }
    }
}
