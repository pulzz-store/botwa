package id.asistenjp.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ProductRule(
    val id: String,
    val nama: String,
    val minMatch: Int,
    val items: List<String>
)

data class AppConfig(
    val rules: List<ProductRule>,
    val variasiJp: List<String>,
    val maxScrolls: Int,
    val pauseBeforeSend: Boolean,
    val preferOutgoing: Boolean,
    val onlyOutgoing: Boolean,
    val includeAdjacentImage: Boolean,
    val autoSendTanya: Boolean,
    val targetWaMode: String // "auto", "wa", "w4b"
)

object ConfigStore {
    private const val PREF_NAME = "asisten_jp_native_prefs"
    private const val KEY_CONFIG = "config_json"
    private const val KEY_LOGS = "run_logs_json"
    private const val KEY_HISTORY = "jp_history_json"
    private const val MAX_LOGS = 80
    private const val MAX_HISTORY = 120

    private val lock = Any()

    fun defaultConfigJson(): JSONObject {
        val rules = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("id", "rule_serba_3k")
                    put("nama", "SERBA_3K")
                    put("minMatch", 5)
                    put(
                        "items",
                        JSONArray(
                            listOf(
                                "apk jasun",
                                "apk nokos",
                                "nonton film",
                                "qr no ktp",
                                "kamera ip | foto live",
                                "music no iklan",
                                "pixleb | pixellab",
                                "jasa bikin logo"
                            )
                        )
                    )
                }
            )
            put(
                JSONObject().apply {
                    put("id", "rule_suntik_sosmed")
                    put("nama", "SUNTIK_SOSMED")
                    put("minMatch", 4)
                    put(
                        "items",
                        JSONArray(
                            listOf(
                                "suntik ig | suntik instagram",
                                "tt | tiktok | tik tok",
                                "saluran wa",
                                "sosmed lainnya"
                            )
                        )
                    )
                }
            )
        }

        return JSONObject().apply {
            put("rules", rules)
            put("variasiJp", JSONArray(listOf("Jp", "jp", "P jp", "Jp kak", "Izin jp")))
            put("maxScrolls", 8)
            put("pauseBeforeSend", true)
            put("preferOutgoing", true)
            put("onlyOutgoing", false)
            put("includeAdjacentImage", true)
            put("autoSendTanya", true)
            put("targetWaMode", "auto")
        }
    }

    fun getConfigJsonString(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CONFIG, null)
        if (raw.isNullOrBlank()) {
            val def = defaultConfigJson().toString()
            prefs.edit().putString(KEY_CONFIG, def).apply()
            return def
        }
        return raw
    }

    fun saveConfigJsonString(context: Context, jsonStr: String): Boolean {
        return try {
            val obj = JSONObject(jsonStr)
            if (!obj.has("rules")) {
                obj.put("rules", defaultConfigJson().getJSONArray("rules"))
            }
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_CONFIG, obj.toString()).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun loadConfig(context: Context): AppConfig {
        val obj = try {
            JSONObject(getConfigJsonString(context))
        } catch (_: Exception) {
            defaultConfigJson()
        }

        val rulesArr = obj.optJSONArray("rules") ?: defaultConfigJson().getJSONArray("rules")
        val rules = mutableListOf<ProductRule>()
        for (i in 0 until rulesArr.length()) {
            val r = rulesArr.optJSONObject(i) ?: continue
            val nama = r.optString("nama", "").trim()
            val itemsArr = r.optJSONArray("items") ?: continue
            val items = mutableListOf<String>()
            for (j in 0 until itemsArr.length()) {
                val it = itemsArr.optString(j, "").trim()
                if (it.isNotEmpty()) items.add(it)
            }
            if (nama.isNotEmpty() && items.isNotEmpty()) {
                val minMatch = r.optInt("minMatch", 1).coerceIn(1, items.size)
                rules.add(ProductRule(r.optString("id", "rule_$i"), nama, minMatch, items))
            }
        }

        val varArr = obj.optJSONArray("variasiJp")
        val variasi = mutableListOf<String>()
        if (varArr != null) {
            for (i in 0 until varArr.length()) {
                val v = varArr.optString(i, "").trim()
                if (v.isNotEmpty()) variasi.add(v)
            }
        }
        if (variasi.isEmpty()) variasi.add("Jp")

        return AppConfig(
            rules = rules,
            variasiJp = variasi,
            maxScrolls = obj.optInt("maxScrolls", 8).coerceIn(1, 25),
            pauseBeforeSend = obj.optBoolean("pauseBeforeSend", true),
            preferOutgoing = obj.optBoolean("preferOutgoing", true),
            onlyOutgoing = obj.optBoolean("onlyOutgoing", false),
            includeAdjacentImage = obj.optBoolean("includeAdjacentImage", true),
            autoSendTanya = obj.optBoolean("autoSendTanya", true),
            targetWaMode = obj.optString("targetWaMode", "auto")
        )
    }

    private fun nowWib(): String {
        val sdf = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        return sdf.format(Date())
    }

    private fun todayWibIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        return sdf.format(Date())
    }

    fun addLog(context: Context, message: String) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(prefs.getString(KEY_LOGS, "[]"))
            } catch (_: Exception) {
                JSONArray()
            }
            val next = JSONArray()
            next.put(
                JSONObject().apply {
                    put("time", nowWib())
                    put("msg", message)
                }
            )
            val limit = minOf(arr.length(), MAX_LOGS - 1)
            for (i in 0 until limit) {
                next.put(arr.get(i))
            }
            prefs.edit().putString(KEY_LOGS, next.toString()).apply()
        }
    }

    fun getLogsJson(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LOGS, "[]") ?: "[]"
    }

    fun clearLogs(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_LOGS, "[]").apply()
        }
    }

    fun addHistory(context: Context, target: String, action: String, produk: String, status: String) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(prefs.getString(KEY_HISTORY, "[]"))
            } catch (_: Exception) {
                JSONArray()
            }
            val next = JSONArray()
            next.put(
                JSONObject().apply {
                    put("date", todayWibIso())
                    put("time", nowWib())
                    put("target", target)
                    put("action", action)
                    put("produk", produk)
                    put("status", status)
                }
            )
            val limit = minOf(arr.length(), MAX_HISTORY - 1)
            for (i in 0 until limit) {
                next.put(arr.get(i))
            }
            prefs.edit().putString(KEY_HISTORY, next.toString()).apply()
        }
    }

    fun getHistoryJson(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_HISTORY, "[]") ?: "[]"
    }

    fun clearHistory(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_HISTORY, "[]").apply()
        }
    }
}
