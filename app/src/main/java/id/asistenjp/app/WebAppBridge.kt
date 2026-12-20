package id.asistenjp.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

class WebAppBridge(private val activity: MainActivity) {

    @JavascriptInterface
    fun isNativeApp(): Boolean = true

    @JavascriptInterface
    fun getDeviceInfo(): String {
        return JSONObject().apply {
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("release", Build.VERSION.RELEASE)
        }.toString()
    }

    @JavascriptInterface
    fun getPermissionStatus(): String {
        val overlayOk = Settings.canDrawOverlays(activity)
        val a11yOk = isAccessibilityEnabled(activity)
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                activity,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val pm = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(activity.packageName) ?: false

        return JSONObject().apply {
            put("overlay", overlayOk)
            put("accessibility", a11yOk)
            put("notifications", notifOk)
            put("batteryIgnored", batteryOk)
            put("overlayActive", AppState.overlayActive)
            put("serviceConnected", AppState.getAccessibilityService() != null)
        }.toString()
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, JpAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(":").any { it.equals(expected, ignoreCase = true) }
    }

    @JavascriptInterface
    fun openOverlaySettings() {
        activity.runOnUiThread {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(intent)
        }
    }

    @JavascriptInterface
    fun openAccessibilitySettings() {
        activity.runOnUiThread {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    @JavascriptInterface
    fun requestNotificationPermission() {
        activity.runOnUiThread {
            activity.askNotificationPermission()
        }
    }

    @JavascriptInterface
    fun openBatterySettings() {
        activity.runOnUiThread {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${activity.packageName}")
                }
                activity.startActivity(intent)
            } catch (_: Exception) {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    @JavascriptInterface
    fun openAppInfoSettings() {
        activity.runOnUiThread {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            activity.startActivity(intent)
        }
    }

    @JavascriptInterface
    fun startOverlay(): Boolean {
        if (!Settings.canDrawOverlays(activity)) {
            openOverlaySettings()
            return false
        }
        val intent = Intent(activity, FloatingOverlayService::class.java)
        ContextCompat.startForegroundService(activity, intent)
        AppState.overlayActive = true
        return true
    }

    @JavascriptInterface
    fun stopOverlay(): Boolean {
        val intent = Intent(activity, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_STOP
        }
        activity.startService(intent)
        AppState.overlayActive = false
        return true
    }

    @JavascriptInterface
    fun openWhatsApp(mode: String): Boolean {
        val pm = activity.packageManager
        val order = when (mode) {
            "w4b" -> listOf("com.whatsapp.w4b", "com.whatsapp")
            "wa" -> listOf("com.whatsapp", "com.whatsapp.w4b")
            else -> listOf("com.whatsapp", "com.whatsapp.w4b")
        }
        for (pkg in order) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                activity.runOnUiThread { activity.startActivity(launch) }
                return true
            }
        }
        showToast("WhatsApp tidak ditemukan di HP ini.")
        return false
    }

    @JavascriptInterface
    fun openWhatsAppChat(phone: String, text: String) {
        val clean = phone.filter { it.isDigit() }.let {
            when {
                it.startsWith("0") -> "62" + it.substring(1)
                it.startsWith("8") -> "62$it"
                else -> it
            }
        }
        val enc = URLEncoder.encode(text, "UTF-8")
        val uri = Uri.parse("https://wa.me/$clean?text=$enc")
        activity.runOnUiThread {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: Exception) {
                showToast("Gagal membuka WhatsApp.")
            }
        }
    }

    @JavascriptInterface
    fun getConfig(): String = ConfigStore.getConfigJsonString(activity)

    @JavascriptInterface
    fun syncConfig(jsonStr: String): Boolean = ConfigStore.saveConfigJsonString(activity, jsonStr)

    @JavascriptInterface
    fun getLogs(): String {
        return JSONObject().apply {
            put("logs", org.json.JSONArray(ConfigStore.getLogsJson(activity)))
            put("history", org.json.JSONArray(ConfigStore.getHistoryJson(activity)))
        }.toString()
    }

    @JavascriptInterface
    fun clearLogs() {
        ConfigStore.clearLogs(activity)
    }

    @JavascriptInterface
    fun clearHistory() {
        ConfigStore.clearHistory(activity)
    }

    @JavascriptInterface
    fun copyToClipboard(text: String): Boolean {
        return try {
            val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cb?.setPrimaryClip(ClipData.newPlainText("asisten_jp", text))
            true
        } catch (_: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun exportJsonFile(filename: String, content: String): String {
        val safeName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return "ERROR: Gagal membuat file di Downloads"
                activity.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                "OK: Tersimpan di Downloads/$safeName"
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                val file = File(dir, safeName)
                file.writeText(content, Charsets.UTF_8)
                "OK: Tersimpan di Downloads/$safeName"
            }
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
    }

    @JavascriptInterface
    fun showToast(msg: String) {
        activity.runOnUiThread {
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
