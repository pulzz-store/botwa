package id.pulzzstore.asistenjp.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import id.pulzzstore.asistenjp.R
import id.pulzzstore.asistenjp.core.AdminEntry
import id.pulzzstore.asistenjp.core.AdminStore
import id.pulzzstore.asistenjp.core.AppLogger
import id.pulzzstore.asistenjp.core.AppSettings
import id.pulzzstore.asistenjp.core.BotSnapshot
import id.pulzzstore.asistenjp.core.BotStateBus
import id.pulzzstore.asistenjp.core.JpTimingController
import id.pulzzstore.asistenjp.core.SettingsData
import id.pulzzstore.asistenjp.service.FloatingOverlayService
import id.pulzzstore.asistenjp.service.JpAccessibilityService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var settingsStore: AppSettings
    private lateinit var adminStore: AdminStore
    private lateinit var timingController: JpTimingController

    private lateinit var tvPermAccess: TextView
    private lateinit var tvRestrictedHint: TextView
    private lateinit var tvPermOverlay: TextView
    private lateinit var tvPermBattery: TextView
    private lateinit var tvLiveState: TextView
    private lateinit var tvLiveDetail: TextView
    private lateinit var tvLastTemplate: TextView
    private lateinit var tvQueueHeader: TextView
    private lateinit var tvEmptyAdmin: TextView
    private lateinit var adminListContainer: LinearLayout
    private lateinit var tvLogs: TextView

    private lateinit var etMinCycleSec: EditText
    private lateinit var etDefaultCdSec: EditText
    private lateinit var etGlobalGapSec: EditText
    private lateinit var etStepDelayMs: EditText
    private lateinit var etUiTimeoutMs: EditText
    private lateinit var etErrorBackoffSec: EditText

    private lateinit var swAutoBreak: SwitchCompat
    private lateinit var swLoopQueue: SwitchCompat
    private lateinit var swMultiSelect: SwitchCompat
    private lateinit var swDedupHash: SwitchCompat
    private lateinit var swUseWaBusiness: SwitchCompat

    private lateinit var rbTargetSame: RadioButton
    private lateinit var rbTargetCustom: RadioButton
    private lateinit var etCustomTargetName: EditText
    private lateinit var etIncludeKeywords: EditText
    private lateinit var etExcludeKeywords: EditText

    private lateinit var etAddNumber: EditText
    private lateinit var etAddName: EditText
    private lateinit var etAddCd: EditText

    private val shortTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val stateListener: (BotSnapshot) -> Unit = { snap ->
        tvLiveState.text = "Status: ${snap.statusText} | Total JP: ${snap.totalJp}"
        tvLiveDetail.text = snap.detailText
        val s = settingsStore.load()
        if (s.lastRecordedTemplate.isNotBlank()) {
            tvLastTemplate.text = s.lastRecordedTemplate
        }
    }

    private val logListener: (String) -> Unit = { text ->
        tvLogs.text = text
    }

    private val adminListener: () -> Unit = {
        runOnUiThread { renderAdmins() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settingsStore = AppSettings(this)
        adminStore = AdminStore(this)
        timingController = JpTimingController(this)

        bindViews()
        loadSettingsIntoUi()
        bindClicks()
        renderAdmins()
        requestNotifPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionIndicators()
        BotStateBus.addListener(stateListener)
        AppLogger.addListener(logListener)
        adminStore.addListener(adminListener)
        renderAdmins()
    }

    override fun onPause() {
        BotStateBus.removeListener(stateListener)
        AppLogger.removeListener(logListener)
        adminStore.removeListener(adminListener)
        super.onPause()
    }

    private fun bindViews() {
        tvPermAccess = findViewById(R.id.tvPermAccess)
        tvRestrictedHint = findViewById(R.id.tvRestrictedHint)
        tvPermOverlay = findViewById(R.id.tvPermOverlay)
        tvPermBattery = findViewById(R.id.tvPermBattery)
        tvLiveState = findViewById(R.id.tvLiveState)
        tvLiveDetail = findViewById(R.id.tvLiveDetail)
        tvLastTemplate = findViewById(R.id.tvLastTemplate)
        tvQueueHeader = findViewById(R.id.tvQueueHeader)
        tvEmptyAdmin = findViewById(R.id.tvEmptyAdmin)
        adminListContainer = findViewById(R.id.adminListContainer)
        tvLogs = findViewById(R.id.tvLogs)

        etMinCycleSec = findViewById(R.id.etMinCycleSec)
        etDefaultCdSec = findViewById(R.id.etDefaultCdSec)
        etGlobalGapSec = findViewById(R.id.etGlobalGapSec)
        etStepDelayMs = findViewById(R.id.etStepDelayMs)
        etUiTimeoutMs = findViewById(R.id.etUiTimeoutMs)
        etErrorBackoffSec = findViewById(R.id.etErrorBackoffSec)

        swAutoBreak = findViewById(R.id.swAutoBreak)
        swLoopQueue = findViewById(R.id.swLoopQueue)
        swMultiSelect = findViewById(R.id.swMultiSelect)
        swDedupHash = findViewById(R.id.swDedupHash)
        swUseWaBusiness = findViewById(R.id.swUseWaBusiness)

        rbTargetSame = findViewById(R.id.rbTargetSame)
        rbTargetCustom = findViewById(R.id.rbTargetCustom)
        etCustomTargetName = findViewById(R.id.etCustomTargetName)
        etIncludeKeywords = findViewById(R.id.etIncludeKeywords)
        etExcludeKeywords = findViewById(R.id.etExcludeKeywords)

        etAddNumber = findViewById(R.id.etAddNumber)
        etAddName = findViewById(R.id.etAddName)
        etAddCd = findViewById(R.id.etAddCd)
    }

    private fun loadSettingsIntoUi() {
        val s = settingsStore.load()
        etMinCycleSec.setText(s.minCycleSec.toString())
        etDefaultCdSec.setText(s.defaultCooldownSec.toString())
        etGlobalGapSec.setText(s.globalGapSec.toString())
        etStepDelayMs.setText(s.stepDelayMs.toString())
        etUiTimeoutMs.setText(s.uiTimeoutMs.toString())
        etErrorBackoffSec.setText(s.errorBackoffSec.toString())

        swAutoBreak.isChecked = s.autoBreakEnabled
        swLoopQueue.isChecked = s.loopQueue
        swMultiSelect.isChecked = s.multiSelectMedia
        swDedupHash.isChecked = s.dedupContentHash
        swUseWaBusiness.isChecked = s.useWaBusiness

        if (s.forwardToCustomTarget) {
            rbTargetCustom.isChecked = true
        } else {
            rbTargetSame.isChecked = true
        }
        etCustomTargetName.setText(s.customTargetName)
        etIncludeKeywords.setText(s.includeKeywordsRaw)
        etExcludeKeywords.setText(s.excludeKeywordsRaw)

        if (s.lastRecordedTemplate.isNotBlank()) {
            tvLastTemplate.text = s.lastRecordedTemplate
        }
    }

    private fun bindClicks() {
        findViewById<Button>(R.id.btnPermAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnPermOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnPermBattery).setOnClickListener {
            try {
                val intent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnShowOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Izinkan Overlay Melayang terlebih dahulu.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveSettingsFromUi(silent = true)
            FloatingOverlayService.start(this)
            AppLogger.log("Overlay melayang ditampilkan.")
        }

        findViewById<Button>(R.id.btnHideOverlay).setOnClickListener {
            FloatingOverlayService.stop(this)
            AppLogger.log("Overlay melayang ditutup.")
        }

        findViewById<Button>(R.id.btnStartQueue).setOnClickListener {
            saveSettingsFromUi(silent = true)
            val svc = JpAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Aktifkan Aksesibilitas Asisten JP dulu!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Settings.canDrawOverlays(this) && !BotStateBus.current.isOverlayShowing) {
                FloatingOverlayService.start(this)
            }
            svc.startQueue()
        }

        findViewById<Button>(R.id.btnStopQueue).setOnClickListener {
            JpAccessibilityService.instance?.stopQueue("Dihentikan dari aplikasi")
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            saveSettingsFromUi(silent = false)
        }

        findViewById<Button>(R.id.btnAddAdmin).setOnClickListener {
            val rawNum = etAddNumber.text.toString()
            val name = etAddName.text.toString()
            val cd = etAddCd.text.toString().trim().toIntOrNull()?.coerceAtLeast(0)
            val added = adminStore.addOrUpdate(rawNum, name, cd)
            if (added == null) {
                Toast.makeText(this, "Nomor tidak valid (minimal 8 digit).", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            timingController.setCustomCooldownMs(added.number, cd?.let { it * 1000L })
            etAddNumber.text?.clear()
            etAddName.text?.clear()
            etAddCd.text?.clear()
            AppLogger.log("Admin ditambahkan: ${added.displayLabel()}")
        }

        findViewById<Button>(R.id.btnBulkImport).setOnClickListener {
            showBulkImportDialog()
        }

        findViewById<Button>(R.id.btnCopyLog).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Asisten JP Logs", AppLogger.snapshot()))
            Toast.makeText(this, "Log disalin.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            AppLogger.clear()
        }
    }

    private fun saveSettingsFromUi(silent: Boolean) {
        val current = settingsStore.load()
        val updated = SettingsData(
            minCycleSec = etMinCycleSec.text.toString().toIntOrNull() ?: 10,
            defaultCooldownSec = etDefaultCdSec.text.toString().toIntOrNull() ?: 10,
            globalGapSec = etGlobalGapSec.text.toString().toIntOrNull() ?: 10,
            stepDelayMs = etStepDelayMs.text.toString().toLongOrNull() ?: 600L,
            uiTimeoutMs = etUiTimeoutMs.text.toString().toLongOrNull() ?: 4500L,
            errorBackoffSec = etErrorBackoffSec.text.toString().toIntOrNull() ?: 30,
            autoBreakEnabled = swAutoBreak.isChecked,
            activeWindowMin = 10,
            breakDurationMin = 3,
            loopQueue = swLoopQueue.isChecked,
            multiSelectMedia = swMultiSelect.isChecked,
            dedupContentHash = swDedupHash.isChecked,
            useWaBusiness = swUseWaBusiness.isChecked,
            forwardToCustomTarget = rbTargetCustom.isChecked,
            customTargetName = etCustomTargetName.text.toString().trim(),
            includeKeywordsRaw = etIncludeKeywords.text.toString().trim(),
            excludeKeywordsRaw = etExcludeKeywords.text.toString().trim(),
            lastRecordedTemplate = current.lastRecordedTemplate
        )
        settingsStore.save(updated)
        if (!silent) {
            Toast.makeText(this, "Pengaturan disimpan.", Toast.LENGTH_SHORT).show()
            AppLogger.log("Pengaturan disimpan (siklus=${updated.minCycleSec}d, CD=${updated.defaultCooldownSec}d, klik=${updated.stepDelayMs}ms).")
        }
    }

    private fun showBulkImportDialog() {
        val input = EditText(this).apply {
            hint = "6281234567890|Admin A|15\n085612345678|Admin B|30"
            minLines = 5
            maxLines = 10
            setBackgroundResource(R.drawable.bg_input)
            setPadding(24, 24, 24, 24)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            textSize = 13f
        }
        AlertDialog.Builder(this)
            .setTitle("Impor Massal Nomor Admin")
            .setMessage("Satu baris per nomor. Format opsional:\nnomor|nama|cooldown_detik")
            .setView(input)
            .setPositiveButton("Impor") { _, _ ->
                val count = adminStore.bulkImport(input.text.toString())
                Toast.makeText(this, "$count nomor berhasil diimpor.", Toast.LENGTH_SHORT).show()
                AppLogger.log("Impor massal selesai: $count nomor.")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showEditCooldownDialog(entry: AdminEntry) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Kosongkan = ikut default (${settingsStore.load().defaultCooldownSec}d)"
            setText(entry.customCooldownSec?.toString() ?: "")
            setPadding(28, 24, 28, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("Cooldown: ${entry.displayLabel()}")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val raw = input.text.toString().trim()
                val cd = if (raw.isEmpty()) null else raw.toIntOrNull()?.coerceAtLeast(0)
                adminStore.setCustomCooldown(entry.number, cd)
                timingController.setCustomCooldownMs(entry.number, cd?.let { it * 1000L })
                AppLogger.log("Cooldown ${entry.displayLabel()} -> ${cd?.let { "${it}d" } ?: "default"}.")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun renderAdmins() {
        val list = adminStore.getAll()
        val defaultCd = settingsStore.load().defaultCooldownSec
        tvQueueHeader.text = "DAFTAR NOMOR ADMIN (${list.size})"
        tvEmptyAdmin.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        adminListContainer.removeAllViews()

        val inflater = LayoutInflater.from(this)
        for (entry in list) {
            val row = inflater.inflate(R.layout.item_admin, adminListContainer, false)
            val tvTitle = row.findViewById<TextView>(R.id.tvAdminTitle)
            val tvNumber = row.findViewById<TextView>(R.id.tvAdminNumber)
            val tvMeta = row.findViewById<TextView>(R.id.tvAdminMeta)
            val tvTemplate = row.findViewById<TextView>(R.id.tvAdminTemplate)
            val swEnabled = row.findViewById<SwitchCompat>(R.id.swAdminEnabled)
            val btnEdit = row.findViewById<Button>(R.id.btnAdminEdit)
            val btnReset = row.findViewById<Button>(R.id.btnAdminReset)
            val btnDelete = row.findViewById<Button>(R.id.btnAdminDelete)

            tvTitle.text = entry.name.ifBlank { "Tanpa Nama" }
            tvNumber.text = entry.number
            val cdLabel = entry.customCooldownSec?.let { "${it}d (kustom)" } ?: "${defaultCd}d (default)"
            val lastLabel = if (entry.lastJpAt > 0L) shortTimeFmt.format(Date(entry.lastJpAt)) else "Belum pernah"
            tvMeta.text = "CD: $cdLabel | Sukses: ${entry.totalJp} | Terakhir: $lastLabel"

            if (entry.recordedTemplate.isNotBlank()) {
                tvTemplate.visibility = View.VISIBLE
                tvTemplate.text = "Format: ${entry.recordedTemplate}"
            } else {
                tvTemplate.visibility = View.GONE
            }

            swEnabled.isChecked = entry.enabled
            swEnabled.setOnCheckedChangeListener { _, checked ->
                adminStore.setEnabled(entry.number, checked)
            }
            btnEdit.setOnClickListener { showEditCooldownDialog(entry) }
            btnReset.setOnClickListener {
                adminStore.resetStats(entry.number)
                timingController.resetNumber(entry.number)
                Toast.makeText(this, "Cooldown direset.", Toast.LENGTH_SHORT).show()
                AppLogger.log("Reset CD untuk ${entry.displayLabel()}.")
            }
            btnDelete.setOnClickListener {
                adminStore.delete(entry.number)
                timingController.resetNumber(entry.number)
                AppLogger.log("Admin dihapus: ${entry.displayLabel()}.")
            }

            adminListContainer.addView(row)
        }
    }

    private fun refreshPermissionIndicators() {
        val accOn = isAccessibilityEnabled()
        tvPermAccess.text = if (accOn) "Aksesibilitas: AKTIF" else "Aksesibilitas: NONAKTIF"
        tvPermAccess.setTextColor(
            ContextCompat.getColor(this, if (accOn) R.color.ok_text else R.color.err_text)
        )
        tvRestrictedHint.visibility = if (accOn) View.GONE else View.VISIBLE

        val ovOn = Settings.canDrawOverlays(this)
        tvPermOverlay.text = if (ovOn) "Overlay Melayang: AKTIF" else "Overlay Melayang: NONAKTIF"
        tvPermOverlay.setTextColor(
            ContextCompat.getColor(this, if (ovOn) R.color.ok_text else R.color.err_text)
        )

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        tvPermBattery.text = if (batOk) {
            "Hemat Baterai: Dikecualikan (aman)"
        } else {
            "Hemat Baterai: Belum dikecualikan"
        }
        tvPermBattery.setTextColor(
            ContextCompat.getColor(this, if (batOk) R.color.ok_text else R.color.text_secondary)
        )
    }

    private fun isAccessibilityEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val list = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
        for (info in list) {
            if (info.resolveInfo?.serviceInfo?.packageName == packageName) return true
        }
        return false
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    201
                )
            }
        }
    }
}
