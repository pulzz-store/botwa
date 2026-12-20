package id.pulzzstore.asistenjp.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import id.pulzzstore.asistenjp.core.AdminEntry
import id.pulzzstore.asistenjp.core.AdminStore
import id.pulzzstore.asistenjp.core.AppLogger
import id.pulzzstore.asistenjp.core.AppSettings
import id.pulzzstore.asistenjp.core.BotStateBus
import id.pulzzstore.asistenjp.core.CheckStatus
import id.pulzzstore.asistenjp.core.JpTimingController
import id.pulzzstore.asistenjp.core.SettingsData
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max

class JpAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var settingsStore: AppSettings
    private lateinit var adminStore: AdminStore
    private lateinit var timer: JpTimingController

    @Volatile
    private var running = false

    @Volatile
    private var runToken = 0

    private var queueSnapshot: List<AdminEntry> = emptyList()
    private var queueIndex = 0
    private var currentAdmin: AdminEntry? = null
    private var activeSettings: SettingsData = SettingsData()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        settingsStore = AppSettings(this)
        adminStore = AdminStore(this)
        timer = JpTimingController(this)
        BotStateBus.update(
            running = false,
            statusText = "Siap",
            detailText = "Layanan Aksesibilitas aktif.",
            totalJp = adminStore.totalJpCount()
        )
        AppLogger.log("Layanan Aksesibilitas Asisten JP tersambung.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // State machine digerakkan aktif oleh Handler agar ritme waktu akurat & anti-loop liar.
    }

    override fun onInterrupt() {
        stopQueue("Layanan Aksesibilitas diinterupsi sistem")
    }

    override fun onDestroy() {
        stopQueue("Layanan Aksesibilitas dimatikan")
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun toggleQueueFromOverlay() {
        if (running) {
            stopQueue("Dijeda lewat tombol [Pause]")
        } else {
            startQueue()
        }
    }

    fun startQueue() {
        activeSettings = settingsStore.load()
        queueSnapshot = adminStore.getAll().filter { it.enabled }
        if (queueSnapshot.isEmpty()) {
            Toast.makeText(this, "Daftar nomor aktif kosong!", Toast.LENGTH_SHORT).show()
            AppLogger.log("Antrean kosong. Tambahkan nomor di Asisten JP lalu aktifkan.")
            BotStateBus.update(running = false, statusText = "Kosong", detailText = "Belum ada nomor aktif.")
            return
        }

        val token = ++runToken
        running = true
        queueIndex = 0
        mainHandler.removeCallbacksAndMessages(null)
        timer.onSessionStarted()

        AppLogger.log(
            "Mulai Auto JP: ${queueSnapshot.size} nomor | siklus=${activeSettings.minCycleSec}d " +
                "| CD=${activeSettings.defaultCooldownSec}d | jeda klik=${activeSettings.stepDelayMs}ms"
        )
        BotStateBus.update(
            running = true,
            statusText = "Mulai...",
            detailText = "Antrean ${queueSnapshot.size} nomor",
            totalJp = adminStore.totalJpCount()
        )
        processCurrentSlot(token)
    }

    fun stopQueue(reason: String = "Dihentikan") {
        val wasRunning = running
        runToken++
        running = false
        currentAdmin = null
        mainHandler.removeCallbacksAndMessages(null)
        if (::timer.isInitialized) {
            timer.onSessionStopped()
        }
        val total = if (::adminStore.isInitialized) adminStore.totalJpCount() else 0
        BotStateBus.update(
            running = false,
            statusText = "Idle",
            detailText = reason,
            totalJp = total
        )
        if (wasRunning) {
            AppLogger.log(reason)
        }
    }

    /** Rekam teks format unik dari chat yang sedang terbuka melalui tombol [Tanya]. */
    fun recordCurrentChatTemplate() {
        val root = safeRoot()
        if (root == null) {
            Toast.makeText(this, "Buka chat WhatsApp dulu untuk merekam.", Toast.LENGTH_SHORT).show()
            return
        }
        val screenH = getScreenHeight()
        val header = extractHeaderTitle(root, screenH)
        val bubbles = extractMessageCandidates(root, screenH)
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .take(3)
            .reversed()

        if (bubbles.isEmpty()) {
            Toast.makeText(this, "Tidak ada teks pesan terbaca di layar.", Toast.LENGTH_SHORT).show()
            AppLogger.log("[Tanya] Tidak menemukan teks pesan untuk direkam.")
            return
        }

        val combined = bubbles.joinToString(" / ").take(450)
        settingsStore.saveLastTemplate(if (header.isNotBlank()) "[$header] $combined" else combined)
        val matched = adminStore.saveTemplateForMatchingAdmin(header, combined)
        val msg = if (matched != null) {
            "Rekam tersimpan untuk $matched"
        } else {
            "Rekam terakhir tersimpan (${header.ifBlank { "chat" }})"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        AppLogger.log("[Tanya] $msg: ${combined.take(90)}")
    }

    private fun isTokenValid(token: Int): Boolean = running && token == runToken

    private fun postSafe(token: Int, delayMs: Long, block: () -> Unit) {
        if (!isTokenValid(token)) return
        mainHandler.postDelayed({
            if (isTokenValid(token)) block()
        }, max(0L, delayMs))
    }

    private fun moveToNextSlot(token: Int, delayMs: Long = 150L) {
        if (!isTokenValid(token)) return
        activeSettings = settingsStore.load()
        val refreshed = adminStore.getAll().filter { it.enabled }
        if (refreshed.isEmpty()) {
            stopQueue("Semua nomor dinonaktifkan.")
            return
        }
        queueSnapshot = refreshed
        queueIndex++
        if (queueIndex >= queueSnapshot.size) {
            if (activeSettings.loopQueue) {
                queueIndex = 0
                AppLogger.log("Satu putaran selesai -> ulang dari nomor pertama.")
            } else {
                stopQueue("Satu putaran antrean selesai.")
                return
            }
        }
        postSafe(token, delayMs) { processCurrentSlot(token) }
    }

    private fun processCurrentSlot(token: Int) {
        if (!isTokenValid(token)) return
        activeSettings = settingsStore.load()
        val refreshed = adminStore.getAll().filter { it.enabled }
        if (refreshed.isEmpty()) {
            stopQueue("Daftar nomor aktif kosong.")
            return
        }
        queueSnapshot = refreshed
        if (queueIndex >= queueSnapshot.size) queueIndex = 0

        val admin = queueSnapshot[queueIndex]
        currentAdmin = admin

        val decision = timer.beginCheck(
            rawNumber = admin.number,
            settings = activeSettings,
            overrideCooldownSec = admin.customCooldownSec
        )

        if (!decision.allowed) {
            when (decision.status) {
                CheckStatus.ON_BREAK -> {
                    val secs = (decision.waitMs / 1000L).coerceAtLeast(1L)
                    val mm = secs / 60L
                    val ss = secs % 60L
                    val formatted = String.format(Locale.US, "%02d:%02d", mm, ss)
                    BotStateBus.update(
                        running = true,
                        statusText = "Istirahat $formatted",
                        detailText = "Menjaga ritme aman (${activeSettings.breakDurationMin} mnt)."
                    )
                    if (decision.waitMs >= activeSettings.breakDurationMin * 60_000L - 1500L) {
                        AppLogger.log("Masuk mode istirahat otomatis $formatted.")
                    }
                    postSafe(token, minOf(decision.waitMs, 1000L)) { processCurrentSlot(token) }
                }
                CheckStatus.NUMBER_COOLDOWN -> {
                    val remain = String.format(Locale.US, "%.1f", decision.waitMs / 1000.0)
                    BotStateBus.update(
                        running = true,
                        statusText = "Skip CD ${remain}d",
                        detailText = "${admin.displayLabel()} masih cooldown."
                    )
                    AppLogger.log("Skip cepat ${admin.displayLabel()} (cooldown sisa ${remain}d).")
                    moveToNextSlot(token, 150L)
                }
                CheckStatus.ERROR_BACKOFF -> {
                    val remain = (decision.waitMs / 1000L).coerceAtLeast(1L)
                    BotStateBus.update(
                        running = true,
                        statusText = "Skip Err ${remain}d",
                        detailText = "${admin.displayLabel()} sedang backoff."
                    )
                    moveToNextSlot(token, 150L)
                }
                CheckStatus.READY -> Unit
            }
            return
        }

        // Fase 1: Cek CEPAT
        BotStateBus.update(
            running = true,
            statusText = "Cek ${admin.number.takeLast(6)}",
            detailText = "Membuka ${admin.displayLabel()}..."
        )
        adminStore.markChecked(admin.number)
        if (!openWhatsAppChat(admin.number, activeSettings.targetPackage)) {
            timer.markFailure(admin.number, activeSettings)
            AppLogger.log("Gagal membuka chat WhatsApp untuk ${admin.displayLabel()}.")
            moveToNextSlot(token, 300L)
            return
        }

        val deadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
        postSafe(token, 350L) { pollChatLoadedAndEvaluate(token, admin, deadline) }
    }

    private fun openWhatsAppChat(phoneDigits: String, pkg: String): Boolean {
        return try {
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phoneDigits")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun pollChatLoadedAndEvaluate(token: Int, admin: AdminEntry, deadlineMs: Long) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        if (root != null) {
            val pkg = root.packageName?.toString() ?: ""
            if (pkg == activeSettings.targetPackage) {
                // Cek popup nomor tidak terdaftar di WA
                if (hasNotOnWhatsAppDialog(root)) {
                    clickButtonByText(root, listOf("ok", "oke", "tutup", "close"))
                    timer.markFailure(admin.number, activeSettings)
                    AppLogger.log("Skip ${admin.displayLabel()}: nomor tidak terdaftar di WhatsApp.")
                    moveToNextSlot(token, 300L)
                    return
                }

                if (isInChatScreen(root)) {
                    evaluateLoadedChat(token, admin, root)
                    return
                }
            }
        }

        if (System.currentTimeMillis() >= deadlineMs) {
            timer.markFailure(admin.number, activeSettings)
            AppLogger.log("Timeout membuka chat ${admin.displayLabel()} -> backoff ${activeSettings.errorBackoffSec}d.")
            moveToNextSlot(token, 250L)
            return
        }

        postSafe(token, 220L) { pollChatLoadedAndEvaluate(token, admin, deadlineMs) }
    }

    private fun evaluateLoadedChat(token: Int, admin: AdminEntry, root: AccessibilityNodeInfo) {
        val screenH = getScreenHeight()
        val candidates = extractMessageCandidates(root, screenH)
        val chosen = pickEligibleMessage(candidates, activeSettings)

        if (chosen == null) {
            timer.finishCheckSkip()
            val reason = if (candidates.isEmpty()) "belum ada pesan terbaca" else "kata kunci tidak cocok"
            BotStateBus.update(
                running = true,
                statusText = "Skip cepat",
                detailText = "${admin.displayLabel()} ($reason)"
            )
            AppLogger.log("Skip cepat ${admin.displayLabel()}: $reason.")
            moveToNextSlot(token, 150L)
            return
        }

        val contentHash = sha256Short(chosen.text.ifBlank { "media_${chosen.bounds.top}_${chosen.bounds.bottom}" })
        if (activeSettings.dedupContentHash && admin.lastContentHash.isNotEmpty() && admin.lastContentHash == contentHash) {
            timer.finishCheckSkip()
            BotStateBus.update(
                running = true,
                statusText = "Skip duplikat",
                detailText = "${admin.displayLabel()} isi pesan sama."
            )
            AppLogger.log("Skip cepat ${admin.displayLabel()}: isi pesan identik dengan JP sebelumnya.")
            moveToNextSlot(token, 150L)
            return
        }

        // Lolos cek -> masuk Fase 2: Tunggu hingga total waktu siklus >= minCycleSec (default 10 detik)
        scheduleJpWhenDue(token, admin, chosen.text, contentHash)
    }

    private fun scheduleJpWhenDue(
        token: Int,
        admin: AdminEntry,
        targetSnippet: String,
        contentHash: String
    ) {
        if (!isTokenValid(token)) return
        val waitMs = timer.remainingWaitBeforeJp(admin.number, activeSettings)
        if (waitMs > 0L) {
            val secStr = String.format(Locale.US, "%.1f", waitMs / 1000.0)
            BotStateBus.update(
                running = true,
                statusText = "Tunggu JP ${secStr}d",
                detailText = "Menunggu genap ${activeSettings.minCycleSec}d untuk ${admin.displayLabel()}"
            )
            postSafe(token, minOf(waitMs, 250L)) {
                scheduleJpWhenDue(token, admin, targetSnippet, contentHash)
            }
            return
        }

        BotStateBus.update(
            running = true,
            statusText = "Kirim JP...",
            detailText = "Eksekusi pelan ke ${admin.displayLabel()}"
        )
        executeForwardStep1Select(token, admin, targetSnippet, contentHash)
    }

    // Step 1: Long-click pesan target
    private fun executeForwardStep1Select(
        token: Int,
        admin: AdminEntry,
        targetSnippet: String,
        contentHash: String
    ) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        if (root == null) {
            failForward(token, admin, "Root layar null saat memilih pesan")
            return
        }

        val screenH = getScreenHeight()
        val candidates = extractMessageCandidates(root, screenH)
        val chosen = if (targetSnippet.isNotBlank()) {
            candidates.firstOrNull { it.text == targetSnippet } ?: pickEligibleMessage(candidates, activeSettings)
        } else {
            pickEligibleMessage(candidates, activeSettings)
        }

        if (chosen == null) {
            failForward(token, admin, "Pesan target tidak ditemukan saat akan JP")
            return
        }

        val longClicked = performLongClickNodeOrGesture(chosen.node, chosen.bounds) { ok ->
            if (!isTokenValid(token)) return@performLongClickNodeOrGesture
            if (!ok) {
                failForward(token, admin, "Gagal long-press pesan")
                return@performLongClickNodeOrGesture
            }
            val delay = activeSettings.stepDelayMs
            if (activeSettings.multiSelectMedia) {
                postSafe(token, delay) {
                    executeOptionalMultiSelect(token, admin, chosen.bounds, contentHash)
                }
            } else {
                val deadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
                postSafe(token, delay) {
                    executeForwardStep2ClickForward(token, admin, contentHash, deadline)
                }
            }
        }
        if (!longClicked) {
            failForward(token, admin, "Aksi long-press tidak tersedia")
        }
    }

    private fun executeOptionalMultiSelect(
        token: Int,
        admin: AdminEntry,
        primaryBounds: Rect,
        contentHash: String
    ) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        val extras = if (root != null) {
            extractMessageCandidates(root, getScreenHeight())
                .filter { it.bounds.bottom <= primaryBounds.top + 8 && it.isLikelyMedia }
                .take(3)
        } else emptyList()

        if (extras.isEmpty()) {
            val deadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
            executeForwardStep2ClickForward(token, admin, contentHash, deadline)
            return
        }

        tapExtrasSequentially(token, admin, extras, 0, contentHash)
    }

    private fun tapExtrasSequentially(
        token: Int,
        admin: AdminEntry,
        extras: List<MsgCandidate>,
        idx: Int,
        contentHash: String
    ) {
        if (!isTokenValid(token)) return
        if (idx >= extras.size) {
            val deadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
            postSafe(token, activeSettings.stepDelayMs) {
                executeForwardStep2ClickForward(token, admin, contentHash, deadline)
            }
            return
        }
        val item = extras[idx]
        performClickNodeOrGesture(item.node, item.bounds) {
            postSafe(token, activeSettings.stepDelayMs) {
                tapExtrasSequentially(token, admin, extras, idx + 1, contentHash)
            }
        }
    }

    // Step 2: Ketuk tombol Teruskan / Forward di toolbar atas
    private fun executeForwardStep2ClickForward(
        token: Int,
        admin: AdminEntry,
        contentHash: String,
        deadlineMs: Long
    ) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        val btn = root?.let { findForwardToolbarButton(it, getScreenHeight()) }
        if (btn != null) {
            val b = Rect()
            btn.getBoundsInScreen(b)
            performClickNodeOrGesture(btn, b) {
                val nextDeadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
                postSafe(token, activeSettings.stepDelayMs) {
                    executeForwardStep3PickRecipient(token, admin, contentHash, nextDeadline, searchTried = false)
                }
            }
            return
        }

        if (System.currentTimeMillis() >= deadlineMs) {
            failForward(token, admin, "Timeout menunggu ikon Teruskan/Forward")
            return
        }
        postSafe(token, 250L) {
            executeForwardStep2ClickForward(token, admin, contentHash, deadlineMs)
        }
    }

    // Step 3: Pilih kontak/grup tujuan di layar Teruskan
    private fun executeForwardStep3PickRecipient(
        token: Int,
        admin: AdminEntry,
        contentHash: String,
        deadlineMs: Long,
        searchTried: Boolean
    ) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        if (root != null && isForwardPickerScreen(root)) {
            val query = if (activeSettings.forwardToCustomTarget && activeSettings.customTargetName.isNotBlank()) {
                activeSettings.customTargetName.trim()
            } else {
                admin.name.ifBlank { admin.number }
            }

            // Coba cari langsung baris kontak yang cocok di daftar terbaru
            val directRow = findRecipientRow(root, query, admin.number, getScreenHeight())
            if (directRow != null) {
                val b = Rect()
                directRow.getBoundsInScreen(b)
                performClickNodeOrGesture(directRow, b) {
                    val sendDeadline = System.currentTimeMillis() + activeSettings.uiTimeoutMs
                    postSafe(token, activeSettings.stepDelayMs) {
                        executeForwardStep4ClickSend(token, admin, contentHash, sendDeadline, tappedOnce = false)
                    }
                }
                return
            }

            // Jika belum tampak, pakai kolom pencarian di layar Teruskan sekali saja
            if (!searchTried) {
                val searchInput = findForwardSearchEditText(root, getScreenHeight())
                if (searchInput != null) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                    }
                    searchInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    postSafe(token, activeSettings.stepDelayMs + 300L) {
                        executeForwardStep3PickRecipient(token, admin, contentHash, deadlineMs + 1500L, searchTried = true)
                    }
                    return
                } else {
                    val searchIcon = findToolbarSearchIcon(root, getScreenHeight())
                    if (searchIcon != null) {
                        val b = Rect()
                        searchIcon.getBoundsInScreen(b)
                        performClickNodeOrGesture(searchIcon, b) {
                            postSafe(token, activeSettings.stepDelayMs) {
                                executeForwardStep3PickRecipient(token, admin, contentHash, deadlineMs + 1500L, searchTried = false)
                            }
                        }
                        return
                    }
                }
            }
        }

        if (System.currentTimeMillis() >= deadlineMs) {
            failForward(token, admin, "Timeout memilih penerima di layar Teruskan")
            return
        }
        postSafe(token, 260L) {
            executeForwardStep3PickRecipient(token, admin, contentHash, deadlineMs, searchTried)
        }
    }

    // Step 4: Ketuk tombol Kirim / Send FAB (tahan kemungkinan layar pratinjau media)
    private fun executeForwardStep4ClickSend(
        token: Int,
        admin: AdminEntry,
        contentHash: String,
        deadlineMs: Long,
        tappedOnce: Boolean
    ) {
        if (!isTokenValid(token)) return
        val root = safeRoot()
        if (root != null) {
            // Jika sudah kembali ke chat normal setelah tap pertama, anggap sukses!
            if (tappedOnce && isInChatScreen(root) && !isForwardPickerScreen(root)) {
                completeForwardSuccess(token, admin, contentHash)
                return
            }

            val sendBtn = findForwardSendButton(root, getScreenHeight())
            if (sendBtn != null) {
                val b = Rect()
                sendBtn.getBoundsInScreen(b)
                performClickNodeOrGesture(sendBtn, b) {
                    if (tappedOnce) {
                        completeForwardSuccess(token, admin, contentHash)
                    } else {
                        // Beri jeda sejenak untuk cek apakah ada layar pratinjau caption kedua
                        postSafe(token, activeSettings.stepDelayMs + 300L) {
                            executeForwardStep4ClickSend(token, admin, contentHash, deadlineMs + 1000L, tappedOnce = true)
                        }
                    }
                }
                return
            } else if (tappedOnce) {
                completeForwardSuccess(token, admin, contentHash)
                return
            }
        }

        if (System.currentTimeMillis() >= deadlineMs) {
            if (tappedOnce) {
                completeForwardSuccess(token, admin, contentHash)
            } else {
                failForward(token, admin, "Timeout menunggu tombol Kirim/Send")
            }
            return
        }
        postSafe(token, 250L) {
            executeForwardStep4ClickSend(token, admin, contentHash, deadlineMs, tappedOnce)
        }
    }

    private fun completeForwardSuccess(token: Int, admin: AdminEntry, contentHash: String) {
        if (!isTokenValid(token)) return
        val startedAt = timer.activeCycleStartMs(admin.number)
        val elapsedSec = max(0.0, (System.currentTimeMillis() - startedAt) / 1000.0)
        timer.markJpSuccess(admin.number)
        adminStore.recordJpSuccess(admin.number, contentHash)
        val total = adminStore.totalJpCount()
        val durStr = String.format(Locale.US, "%.1f", elapsedSec)

        BotStateBus.update(
            running = true,
            statusText = "JP OK (${durStr}d)",
            detailText = "Sukses ${admin.displayLabel()}",
            totalJp = total
        )
        AppLogger.log("JP SUKSES -> ${admin.displayLabel()} | siklus total ${durStr}d | total=$total")
        moveToNextSlot(token, 350L)
    }

    private fun failForward(token: Int, admin: AdminEntry, reason: String) {
        if (!isTokenValid(token)) return
        timer.markFailure(admin.number, activeSettings)
        AppLogger.log("GAGAL ${admin.displayLabel()}: $reason (backoff ${activeSettings.errorBackoffSec}d).")
        BotStateBus.update(
            running = true,
            statusText = "Skip Error",
            detailText = reason
        )

        // Bersihkan mode seleksi / picker secara aman (maks 1-2x back)
        val root = safeRoot()
        if (root != null && (isForwardPickerScreen(root) || findForwardToolbarButton(root, getScreenHeight()) != null)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
        postSafe(token, 400L) {
            val rootAfter = safeRoot()
            if (rootAfter != null && isForwardPickerScreen(rootAfter)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            moveToNextSlot(token, 350L)
        }
    }

    // -----------------------------------------------------------------------
    // Helper Deteksi Node UI WhatsApp
    // -----------------------------------------------------------------------
    private data class MsgCandidate(
        val node: AccessibilityNodeInfo,
        val bounds: Rect,
        val text: String,
        val isLikelyMedia: Boolean
    )

    private fun safeRoot(): AccessibilityNodeInfo? {
        return try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        }
    }

    private fun getScreenHeight(): Int {
        val dm: DisplayMetrics = resources.displayMetrics
        return if (dm.heightPixels > 0) dm.heightPixels else 1612
    }

    private fun isInChatScreen(root: AccessibilityNodeInfo): Boolean {
        val pkg = activeSettings.targetPackage
        if (root.findAccessibilityNodeInfosByViewId("$pkg:id/entry").isNotEmpty()) return true
        // Fallback cari EditText komposer di bagian bawah layar
        val screenH = getScreenHeight()
        val found = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, found) { node ->
            if (node.isEditable && node.className?.toString()?.contains("EditText") == true) {
                val r = Rect()
                node.getBoundsInScreen(r)
                r.top > (screenH * 0.72f)
            } else false
        }
        return found.isNotEmpty()
    }

    private fun hasNotOnWhatsAppDialog(root: AccessibilityNodeInfo): Boolean {
        val hit = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hit) { node ->
            val t = node.text?.toString()?.lowercase() ?: ""
            t.contains("tidak ada di whatsapp") || t.contains("isn't on whatsapp") || t.contains("not on whatsapp")
        }
        return hit.isNotEmpty()
    }

    private fun isForwardPickerScreen(root: AccessibilityNodeInfo): Boolean {
        val screenH = getScreenHeight()
        val hit = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hit) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top > screenH * 0.25f) return@collectNodes false
            val t = ((node.text?.toString() ?: "") + " " + (node.contentDescription?.toString() ?: "")).lowercase()
            t.contains("kirim ke") || t.contains("send to") || t.contains("teruskan ke") || t.contains("forward to")
        }
        return hit.isNotEmpty()
    }

    private fun extractHeaderTitle(root: AccessibilityNodeInfo, screenH: Int): String {
        val pkg = activeSettings.targetPackage
        val byId = root.findAccessibilityNodeInfosByViewId("$pkg:id/conversation_contact_name")
        if (byId.isNotEmpty()) {
            val t = byId[0].text?.toString()?.trim() ?: ""
            if (t.isNotEmpty()) return t
        }
        val texts = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, texts) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            r.top < screenH * 0.14f && !node.text.isNullOrBlank()
        }
        return texts.firstOrNull()?.text?.toString()?.trim() ?: ""
    }

    private fun extractMessageCandidates(root: AccessibilityNodeInfo, screenH: Int): List<MsgCandidate> {
        val pkg = activeSettings.targetPackage
        val minY = (screenH * 0.12f).toInt()
        val maxY = (screenH * 0.87f).toInt()

        val rawContainers = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, rawContainers) { node ->
            val id = node.viewIdResourceName ?: ""
            val isKnownMsg = id == "$pkg:id/message_text" || id == "$pkg:id/caption" ||
                id == "$pkg:id/image" || id == "$pkg:id/thumb" || id == "$pkg:id/main_layout"
            val isClickableBubble = node.isLongClickable &&
                (node.className?.toString()?.contains("ViewGroup") == true ||
                    node.className?.toString()?.contains("LinearLayout") == true ||
                    node.className?.toString()?.contains("FrameLayout") == true)
            if (!isKnownMsg && !isClickableBubble) return@collectNodes false
            val r = Rect()
            node.getBoundsInScreen(r)
            r.top >= minY && r.bottom <= maxY && r.height() >= 48 && r.width() >= 90
        }

        val candidates = mutableListOf<MsgCandidate>()
        for (node in rawContainers) {
            val r = Rect()
            node.getBoundsInScreen(r)
            val txt = gatherText(node).trim()
            val lower = txt.lowercase()
            if (isSystemNoise(lower)) continue
            val isMedia = node.viewIdResourceName?.endsWith(":id/image") == true ||
                node.viewIdResourceName?.endsWith(":id/thumb") == true ||
                hasImageChild(node)
            if (txt.isEmpty() && !isMedia) continue
            candidates.add(MsgCandidate(node, r, txt, isMedia))
        }

        // Urutkan dari paling bawah (pesan terbaru) ke atas, hindari duplikat area identik
        val dedup = mutableListOf<MsgCandidate>()
        for (c in candidates.sortedByDescending { it.bounds.bottom }) {
            val overlap = dedup.any {
                kotlin.math.abs(it.bounds.centerY() - c.bounds.centerY()) < 24 &&
                    kotlin.math.abs(it.bounds.centerX() - c.bounds.centerX()) < 60
            }
            if (!overlap) dedup.add(c)
        }
        return dedup
    }

    private fun pickEligibleMessage(candidates: List<MsgCandidate>, settings: SettingsData): MsgCandidate? {
        val inc = settings.includeKeywords
        val exc = settings.excludeKeywords
        for (c in candidates) {
            val lower = c.text.lowercase()
            if (exc.isNotEmpty() && exc.any { lower.contains(it) }) continue
            if (inc.isNotEmpty()) {
                if (inc.any { lower.contains(it) }) return c
            } else {
                return c
            }
        }
        return null
    }

    private fun isSystemNoise(lower: String): Boolean {
        if (lower.isEmpty()) return false
        if (lower.contains("terenkripsi secara end-to-end") || lower.contains("end-to-end encrypted")) return true
        if (lower == "hari ini" || lower == "kemarin" || lower == "today" || lower == "yesterday") return true
        if (lower.matches(Regex("^\d{1,2}[:.]\d{2}(\s*(am|pm))?$"))) return true
        return false
    }

    private fun findForwardToolbarButton(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val pkg = activeSettings.targetPackage
        val byId = root.findAccessibilityNodeInfosByViewId("$pkg:id/menuitem_forward")
            .ifEmpty { root.findAccessibilityNodeInfosByViewId("$pkg:id/forward") }
        for (n in byId) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.top < screenH * 0.22f) return n
        }

        val matches = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, matches) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top >= screenH * 0.20f) return@collectNodes false
            val desc = (node.contentDescription?.toString() ?: "").trim().lowercase()
            val txt = (node.text?.toString() ?: "").trim().lowercase()
            desc == "teruskan" || desc == "forward" || txt == "teruskan" || txt == "forward"
        }
        return matches.firstOrNull()
    }

    private fun findForwardSearchEditText(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val hits = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hits) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            r.top < screenH * 0.25f && node.isEditable &&
                node.className?.toString()?.contains("EditText") == true
        }
        return hits.firstOrNull()
    }

    private fun findToolbarSearchIcon(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val hits = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hits) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top >= screenH * 0.22f) return@collectNodes false
            val desc = (node.contentDescription?.toString() ?: "").trim().lowercase()
            desc == "cari" || desc == "search"
        }
        return hits.firstOrNull()
    }

    private fun findRecipientRow(
        root: AccessibilityNodeInfo,
        query: String,
        fallbackDigits: String,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val qLower = query.trim().lowercase()
        val tailDigits = fallbackDigits.takeLast(8)
        val rows = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, rows) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top < screenH * 0.16f || r.bottom > screenH * 0.90f) return@collectNodes false
            val t = (node.text?.toString() ?: "").lowercase()
            if (t.isEmpty()) return@collectNodes false
            val digitsOnly = t.replace(Regex("[^0-9]"), "")
            (qLower.isNotEmpty() && t.contains(qLower)) ||
                (tailDigits.length >= 6 && digitsOnly.contains(tailDigits))
        }
        return rows.firstOrNull()
    }

    private fun findForwardSendButton(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val pkg = activeSettings.targetPackage
        val byId = root.findAccessibilityNodeInfosByViewId("$pkg:id/send")
            .ifEmpty { root.findAccessibilityNodeInfosByViewId("$pkg:id/fab") }
        for (n in byId) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.bottom > screenH * 0.65f) {
                val desc = (n.contentDescription?.toString() ?: "").lowercase()
                if (desc.isEmpty() || desc.contains("kirim") || desc.contains("send")) {
                    return n
                }
            }
        }

        val hits = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hits) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.bottom <= screenH * 0.65f) return@collectNodes false
            val desc = (node.contentDescription?.toString() ?: "").trim().lowercase()
            val txt = (node.text?.toString() ?: "").trim().lowercase()
            desc == "kirim" || desc == "send" || txt == "kirim" || txt == "send"
        }
        return hits.firstOrNull()
    }

    private fun clickButtonByText(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        val hits = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, hits) { node ->
            val t = (node.text?.toString() ?: "").trim().lowercase()
            keywords.contains(t)
        }
        val target = hits.firstOrNull() ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun performLongClickNodeOrGesture(
        node: AccessibilityNodeInfo,
        bounds: Rect,
        onDone: (Boolean) -> Unit
    ): Boolean {
        var cur: AccessibilityNodeInfo? = node
        repeat(4) {
            if (cur != null && cur.isLongClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    onDone(true)
                    return true
                }
            }
            cur = cur?.parent
        }
        if (bounds.isEmpty) return false
        return dispatchTapOrLongPress(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 650L, onDone)
    }

    private fun performClickNodeOrGesture(
        node: AccessibilityNodeInfo,
        bounds: Rect,
        onDone: (Boolean) -> Unit
    ) {
        var cur: AccessibilityNodeInfo? = node
        repeat(4) {
            if (cur != null && cur.isClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    onDone(true)
                    return
                }
            }
            cur = cur?.parent
        }
        if (bounds.isEmpty) {
            onDone(false)
            return
        }
        dispatchTapOrLongPress(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 80L, onDone)
    }

    private fun dispatchTapOrLongPress(
        x: Float,
        y: Float,
        durationMs: Long,
        onDone: (Boolean) -> Unit
    ): Boolean {
        if (x <= 0f || y <= 0f) {
            onDone(false)
            return false
        }
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                mainHandler.post { onDone(true) }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                mainHandler.post { onDone(false) }
            }
        }, null)
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (node == null) return
        if (predicate(node)) out.add(node)
        val count = node.childCount
        for (i in 0 until count) {
            collectNodes(node.getChild(i), out, predicate)
        }
    }

    private fun gatherText(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) sb.append(t).append(' ')
        for (i in 0 until node.childCount) {
            val childTxt = gatherText(node.getChild(i))
            if (childTxt.isNotEmpty()) sb.append(childTxt).append(' ')
        }
        return sb.toString().trim()
    }

    private fun hasImageChild(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val cls = node.className?.toString() ?: ""
        if (cls.contains("ImageView") && !node.contentDescription.isNullOrBlank()) {
            val desc = node.contentDescription.toString().lowercase()
            if (desc.contains("foto") || desc.contains("photo") || desc.contains("image") || desc.contains("gambar") || desc.contains("video")) {
                return true
            }
        }
        for (i in 0 until node.childCount) {
            if (hasImageChild(node.getChild(i))) return true
        }
        return false
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        @Volatile
        var instance: JpAccessibilityService? = null
            private set
    }
}
