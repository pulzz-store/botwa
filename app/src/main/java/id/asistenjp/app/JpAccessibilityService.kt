package id.asistenjp.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.DisplayMetrics
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class JpAccessibilityService : AccessibilityService() {

    private val worker = Executors.newSingleThreadExecutor()
    private val isBusy = AtomicBoolean(false)
    private val runSeq = AtomicInteger(0)
    private val rng = Random()

    private data class ScreenSize(val width: Int, val height: Int)

    private data class BubbleCandidate(
        val node: AccessibilityNodeInfo,
        val rowNode: AccessibilityNodeInfo?,
        val text: String,
        val bounds: Rect,
        val isOutgoing: Boolean,
        val hasInlineImage: Boolean,
        val needsReadMore: Boolean,
        val match: MatchResult
    )

    private data class PickerCandidate(
        val node: AccessibilityNodeInfo,
        val name: String,
        val bounds: Rect
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppState.setAccessibilityService(this)
        ConfigStore.addLog(this, "Layanan Aksesibilitas tersambung.")
        AppState.updateStatus("Siap")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Berjalan on-demand saat tombol melayang ditekan (hemat baterai di Oppo A18).
    }

    override fun onInterrupt() {
        stopCurrentTask("Dihentikan sistem")
    }

    override fun onDestroy() {
        stopCurrentTask("Layanan mati")
        AppState.setAccessibilityService(null)
        worker.shutdownNow()
        super.onDestroy()
    }

    fun stopCurrentTask(reason: String = "Berhenti") {
        runSeq.incrementAndGet()
        isBusy.set(false)
        AppState.updateStatus(reason)
        ConfigStore.addLog(this, "STOP: $reason")
    }

    fun triggerForwardJp() {
        if (isBusy.get()) {
            AppState.updateStatus("Masih proses...")
            return
        }
        val runId = runSeq.incrementAndGet()
        isBusy.set(true)
        worker.execute {
            try {
                executeForwardJp(runId)
            } catch (e: Exception) {
                if (isAlive(runId)) {
                    fail(runId, "Error: ${e.message ?: "tidak diketahui"}")
                }
            } finally {
                if (runSeq.get() == runId) {
                    isBusy.set(false)
                }
            }
        }
    }

    fun triggerSendTanya() {
        if (isBusy.get()) {
            AppState.updateStatus("Masih proses...")
            return
        }
        val runId = runSeq.incrementAndGet()
        isBusy.set(true)
        worker.execute {
            try {
                executeSendTanya(runId)
            } catch (e: Exception) {
                if (isAlive(runId)) {
                    fail(runId, "Error: ${e.message ?: "tidak diketahui"}")
                }
            } finally {
                if (runSeq.get() == runId) {
                    isBusy.set(false)
                }
            }
        }
    }

    private fun isAlive(runId: Int): Boolean = runSeq.get() == runId

    private fun sleepAlive(runId: Int, ms: Long): Boolean {
        val step = 80L
        var elapsed = 0L
        while (elapsed < ms) {
            if (!isAlive(runId)) return false
            val wait = minOf(step, ms - elapsed)
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                return false
            }
            elapsed += wait
        }
        return isAlive(runId)
    }

    private fun report(runId: Int, pill: String, logMsg: String? = null) {
        if (!isAlive(runId)) return
        AppState.updateStatus(pill)
        if (!logMsg.isNullOrBlank()) {
            ConfigStore.addLog(this, logMsg)
        }
    }

    private fun fail(runId: Int, msg: String, vibrateMs: Long = 100L) {
        if (!isAlive(runId)) return
        AppState.updateStatus(msg)
        ConfigStore.addLog(this, "GAGAL: $msg")
        vibrate(vibrateMs)
    }

    private fun vibrate(ms: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun screenSize(): ScreenSize {
        val dm: DisplayMetrics = resources.displayMetrics
        return ScreenSize(dm.widthPixels, dm.heightPixels)
    }

    private fun isAllowedWhatsApp(pkg: String?, mode: String): Boolean {
        if (pkg == null) return false
        return when (mode) {
            "wa" -> pkg == "com.whatsapp"
            "w4b" -> pkg == "com.whatsapp.w4b"
            else -> pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b"
        }
    }

    private fun getActiveWaRoot(mode: String): AccessibilityNodeInfo? {
        val r = rootInActiveWindow ?: return null
        val pkg = r.packageName?.toString()
        return if (isAllowedWhatsApp(pkg, mode)) r else null
    }

    private fun executeSendTanya(runId: Int) {
        val cfg = ConfigStore.loadConfig(this)
        val root = getActiveWaRoot(cfg.targetWaMode)
            ?: return fail(runId, "Buka chat WA dulu")

        val target = readChatHeader(root, screenSize()) ?: "Chat WA"
        val variasi = cfg.variasiJp[rng.nextInt(cfg.variasiJp.size)]
        report(runId, "Isi: $variasi", "Tanya JP ke [$target] dengan teks: $variasi")

        val inputNode = findMessageInput(root, screenSize())
            ?: return fail(runId, "Kolom chat tidak ketemu")

        inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        inputNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        sleepAlive(runId, 180)

        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, variasi)
        }
        var ok = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
        if (!ok) {
            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cb?.setPrimaryClip(ClipData.newPlainText("jp_tanya", variasi))
            ok = inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (!ok) {
            return fail(runId, "Gagal mengetik teks")
        }

        if (!sleepAlive(runId, 320)) return

        if (cfg.autoSendTanya) {
            val freshRoot = getActiveWaRoot(cfg.targetWaMode) ?: return fail(runId, "Layar berubah")
            val sendBtn = findSendButton(freshRoot)
            if (sendBtn != null && clickNodeOrCenter(sendBtn)) {
                ConfigStore.addHistory(this, target, "TANYA", variasi, "Terkirim")
                report(runId, "Tanya terkirim", "Berhasil kirim '$variasi' ke [$target]")
                vibrate(45)
            } else {
                ConfigStore.addHistory(this, target, "TANYA", variasi, "Siap kirim")
                report(runId, "Cek & Kirim", "Teks '$variasi' terisi di [$target], tekan Kirim manual.")
            }
        } else {
            ConfigStore.addHistory(this, target, "TANYA", variasi, "Terisi")
            report(runId, "Teks terisi", "Teks '$variasi' siap dikirim ke [$target].")
        }
    }

    private fun executeForwardJp(runId: Int) {
        val cfg = ConfigStore.loadConfig(this)
        val size = screenSize()

        val initialRoot = getActiveWaRoot(cfg.targetWaMode)
            ?: return fail(runId, "Buka chat WA dulu")

        if (isForwardPickerScreen(initialRoot)) {
            return fail(runId, "Kembali ke ruang chat")
        }

        val targetName = readChatHeader(initialRoot, size)
            ?: return fail(runId, "Header chat tidak terbaca")

        report(runId, "Target: $targetName", "Mulai scan chat [$targetName] (maks ${cfg.maxScrolls} scroll)")

        var expandedCount = 0
        val expandedKeys = mutableSetOf<String>()
        var chosen: BubbleCandidate? = null
        var scrollCount = 0

        while (isAlive(runId)) {
            val root = getActiveWaRoot(cfg.targetWaMode)
                ?: return fail(runId, "Keluar dari WhatsApp")

            val scanResult = findBestCandidate(root, cfg, size, expandedKeys)
            val expandTarget = scanResult.first
            if (expandTarget != null && expandedCount < 5) {
                expandedCount++
                val key = expandTarget.text.take(60)
                expandedKeys.add(key)
                report(runId, "Buka penuh...", "Klik 'Baca selengkapnya' pada pesan panjang: ${key.replace("\n", " ")}")
                clickReadMore(expandTarget.bounds)
                if (!sleepAlive(runId, 520)) return
                continue
            }

            val hit = scanResult.second
            if (hit != null) {
                chosen = hit
                break
            }

            if (scrollCount >= cfg.maxScrolls) {
                break
            }
            scrollCount++
            report(runId, "Scroll $scrollCount/${cfg.maxScrolls}", "Belum ketemu di layar ini, scroll ke atas #$scrollCount")
            val scrolled = scrollChatUp(root, size)
            if (!scrolled) {
                ConfigStore.addLog(this, "Mentok atas / scroll gagal pada #$scrollCount")
                break
            }
            if (!sleepAlive(runId, 720)) return
        }

        val match = chosen ?: return fail(runId, "Format JP tidak ketemu")

        report(
            runId,
            "Cocok: ${match.match.produk}",
            "Ditemukan [${match.match.produk}] skor ${match.match.skor}/${match.match.total} (keluar=${match.isOutgoing}, imgDalam=${match.hasInlineImage})"
        )

        // Deteksi gambar terpisah tepat di atas bubble teks (bila teks tidak memiliki gambar di dalam row)
        val separateImageBounds: Rect? = if (cfg.includeAdjacentImage && !match.hasInlineImage) {
            val rootNow = getActiveWaRoot(cfg.targetWaMode)
            rootNow?.let { findAdjacentImageBoundsAbove(it, match, cfg, size) }
        } else {
            null
        }

        // Long-press bubble yang cocok
        report(runId, "Pilih pesan...", "Menekan lama bubble [${match.match.produk}]")
        val selected = selectBubbleByLongPress(match)
        if (!selected || !sleepAlive(runId, 550)) return

        var rootAfterSelect = getActiveWaRoot(cfg.targetWaMode)
            ?: return fail(runId, "Keluar dari WhatsApp")

        // Fallback gesture long-press jika ACTION_LONG_CLICK belum memunculkan tombol Teruskan
        if (findForwardToolbarButton(rootAfterSelect) == null) {
            val gx = (match.bounds.left + match.bounds.width() * 0.55f)
                .coerceIn(match.bounds.left + 20f, match.bounds.right - 20f)
            val gy = (match.bounds.top + minOf(48f, match.bounds.height() * 0.35f))
                .coerceIn(match.bounds.top + 14f, match.bounds.bottom - 14f)
            ConfigStore.addLog(this, "Coba long-press gesture di ($gx, $gy)")
            dispatchLongPress(gx, gy, 650L)
            if (!sleepAlive(runId, 650)) return
            rootAfterSelect = getActiveWaRoot(cfg.targetWaMode)
                ?: return fail(runId, "Keluar dari WhatsApp")
        }

        if (findForwardToolbarButton(rootAfterSelect) == null) {
            return fail(runId, "Gagal blok pesan (toolbar tak muncul)")
        }

        // Multi-select gambar terpisah di atas jika ada
        if (separateImageBounds != null) {
            report(runId, "Ikutkan gambar", "Multi-select gambar terpisah di atas teks.")
            dispatchTap(separateImageBounds.exactCenterX(), separateImageBounds.exactCenterY())
            if (!sleepAlive(runId, 450)) return
            rootAfterSelect = getActiveWaRoot(cfg.targetWaMode)
                ?: return fail(runId, "Keluar dari WhatsApp")
        }

        val forwardBtn = findForwardToolbarButton(rootAfterSelect)
            ?: return fail(runId, "Tombol Teruskan tak ketemu")

        report(runId, "Klik Teruskan", "Menekan tombol Teruskan/Forward.")
        if (!clickNodeOrCenter(forwardBtn)) {
            return fail(runId, "Gagal klik Teruskan")
        }

        // Tunggu layar "Teruskan ke..."
        var pickerRoot: AccessibilityNodeInfo? = null
        for (attempt in 0 until 8) {
            if (!sleepAlive(runId, 380)) return
            val r = getActiveWaRoot(cfg.targetWaMode) ?: continue
            if (isForwardPickerScreen(r)) {
                pickerRoot = r
                break
            }
        }
        val activePicker = pickerRoot ?: return fail(runId, "Layar Teruskan tak terbuka")

        // Fase A: cek daftar chat terkini yang tampil dulu
        var targetRow = findUniqueExactContact(activePicker, targetName, size)
        if (targetRow.first == "AMBIGUOUS") {
            return fail(runId, "Nama kembar — pilih manual")
        }

        // Fase B: jika belum kelihatan, pakai tombol Cari
        if (targetRow.second == null) {
            report(runId, "Cari kontak...", "Tidak tampak di chat terkini, mencari [$targetName]")
            val searchedOk = searchContactInPicker(activePicker, targetName, runId, cfg.targetWaMode)
            if (!searchedOk) {
                return fail(runId, "Gagal cari — pilih manual")
            }
            if (!sleepAlive(runId, 820)) return
            val filteredPicker = getActiveWaRoot(cfg.targetWaMode)
                ?: return fail(runId, "Keluar dari WhatsApp")
            targetRow = findUniqueExactContact(filteredPicker, targetName, size)
        }

        if (targetRow.first == "AMBIGUOUS") {
            return fail(runId, "Kontak ambigu — pilih manual")
        }
        val exactMatch = targetRow.second
            ?: return fail(runId, "Tak cocok — pilih manual")

        report(runId, "Pilih kontak", "Kontak cocok tunggal: [${exactMatch.name}]")
        if (!clickNodeOrCenter(exactMatch.node)) {
            dispatchTap(exactMatch.bounds.exactCenterX(), exactMatch.bounds.exactCenterY())
        }

        if (!sleepAlive(runId, 520)) return

        // Safety gate: berhenti sebelum Kirim bila opsi aktif
        if (cfg.pauseBeforeSend) {
            ConfigStore.addHistory(this, targetName, "FORWARD", match.match.produk, "Menunggu klik Kirim")
            report(runId, "Cek & Kirim!", "Berhenti sebelum Kirim ke [$targetName] — silakan cek lalu tekan Kirim.")
            vibrate(60)
            return
        }

        // Auto klik Kirim (maks 2 kali bila ada preview caption+gambar)
        var sentCount = 0
        for (step in 0 until 4) {
            if (!isAlive(runId)) return
            val rNow = getActiveWaRoot(cfg.targetWaMode) ?: break
            val headerBack = readChatHeader(rNow, size)
            if (sentCount > 0 && headerBack != null && !isForwardPickerScreen(rNow) && JpMatcher.isSameTarget(targetName, headerBack)) {
                break
            }
            val sendBtn = findSendButton(rNow)
            if (sendBtn != null && sentCount < 2) {
                clickNodeOrCenter(sendBtn)
                sentCount++
                ConfigStore.addLog(this, "Klik Kirim #$sentCount")
                if (!sleepAlive(runId, 800)) return
            } else {
                if (!sleepAlive(runId, 380)) return
            }
        }

        if (sentCount > 0) {
            ConfigStore.addHistory(this, targetName, "FORWARD", match.match.produk, "Terkirim")
            report(runId, "Selesai", "Teruskan [${match.match.produk}] ke [$targetName] selesai ($sentCount klik Kirim).")
            vibrate(55)
        } else {
            ConfigStore.addHistory(this, targetName, "FORWARD", match.match.produk, "Cek manual")
            fail(runId, "Tombol Kirim tak ketemu")
        }
    }

    // ---------------------------------------------------------
    // NODE HELPERS
    // ---------------------------------------------------------
    private fun collectAllNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(128)
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var safety = 0
        while (stack.isNotEmpty() && safety < 900) {
            safety++
            val cur = stack.removeLast()
            out.add(cur)
            for (i in cur.childCount - 1 downTo 0) {
                val child = cur.getChild(i) ?: continue
                if (child.isVisibleToUser) {
                    stack.add(child)
                }
            }
        }
        return out
    }

    private fun readChatHeader(root: AccessibilityNodeInfo, size: ScreenSize): String? {
        val nodes = collectAllNodes(root)
        for (n in nodes) {
            val id = n.viewIdResourceName ?: ""
            if (id.endsWith(":id/conversation_contact_name")) {
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty()) return t
            }
        }

        val badLabels = setOf(
            "whatsapp", "whatsapp business", "obrolan", "chats", "status", "pembaruan",
            "updates", "panggilan", "calls", "komunitas", "communities", "teruskan ke",
            "forward to", "kirim ke", "send to", "online", "mengetik...", "typing..."
        )
        var best: Pair<Int, String>? = null
        for (n in nodes) {
            if (n.className?.toString() != "android.widget.TextView") continue
            val t = n.text?.toString()?.trim() ?: continue
            if (t.length < 2 || t.length > 60) continue
            val lower = t.lowercase(Locale.ROOT)
            if (badLabels.contains(lower) || lower.startsWith("terakhir dilihat") || lower.startsWith("last seen") || lower.startsWith("ketuk untuk info")) {
                continue
            }
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.top in (size.height * 0.03).toInt()..(size.height * 0.14).toInt() &&
                r.left >= (size.width * 0.07).toInt() &&
                r.right <= (size.width * 0.82).toInt()
            ) {
                if (best == null || r.top < best.first) {
                    best = r.top to t
                }
            }
        }
        return best?.second
    }

    private fun findBestCandidate(
        root: AccessibilityNodeInfo,
        cfg: AppConfig,
        size: ScreenSize,
        expandedKeys: Set<String>
    ): Pair<BubbleCandidate?, BubbleCandidate?> {
        val nodes = collectAllNodes(root)
        val candidates = mutableListOf<BubbleCandidate>()
        var expandCandidate: BubbleCandidate? = null

        for (n in nodes) {
            val id = n.viewIdResourceName ?: ""
            val isKnownMsg = id.endsWith(":id/message_text") || id.endsWith(":id/caption")
            val isTextView = n.className?.toString() == "android.widget.TextView"
            if (!isKnownMsg && !isTextView) continue

            val raw = n.text?.toString() ?: continue
            if (raw.length < 18) continue

            val r = Rect()
            n.getBoundsInScreen(r)
            // Hindari header & bar input bawah
            if (r.top < (size.height * 0.11).toInt() || r.bottom > (size.height * 0.90).toInt()) continue
            if (r.width() < (size.width * 0.16).toInt() || r.height() < 16) continue

            val rowNode = findMessageRowContainer(n, size)
            val isOutgoing = detectOutgoing(rowNode, r, size)
            if (cfg.onlyOutgoing && !isOutgoing) continue

            val hasInlineImg = hasLargeImageInRow(rowNode, size)
            val lower = raw.lowercase(Locale.ROOT)
            val needsReadMore = lower.endsWith("baca selengkapnya") || lower.endsWith("read more")
            val eval = JpMatcher.evaluate(raw, cfg.rules)

            val cand = BubbleCandidate(
                node = n,
                rowNode = rowNode,
                text = raw,
                bounds = r,
                isOutgoing = isOutgoing,
                hasInlineImage = hasInlineImg,
                needsReadMore = needsReadMore,
                match = eval
            )

            if (needsReadMore && !eval.lolos && !expandedKeys.contains(raw.take(60))) {
                // Prioritaskan perluasan bila bubble terlihat outgoing atau punya sebagian kata kunci
                if (eval.skor >= 1 || isOutgoing) {
                    if (expandCandidate == null || r.bottom > expandCandidate.bounds.bottom) {
                        expandCandidate = cand
                    }
                }
            }

            if (eval.lolos) {
                candidates.add(cand)
            }
        }

        if (expandCandidate != null && candidates.none { !cfg.preferOutgoing || it.isOutgoing }) {
            return expandCandidate to null
        }

        if (candidates.isEmpty()) return null to null

        // Urutkan: utamakan pesan keluar (bila aktif), lalu paling bawah/terbaru
        val sorted = candidates.sortedWith(
            compareByDescending<BubbleCandidate> { if (cfg.preferOutgoing && it.isOutgoing) 1 else 0 }
                .thenByDescending { it.bounds.bottom }
                .thenByDescending { it.match.skor }
        )
        return null to sorted.first()
    }

    private fun findMessageRowContainer(start: AccessibilityNodeInfo, size: ScreenSize): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = start
        var lastGood: AccessibilityNodeInfo? = start
        var depth = 0
        while (cur != null && depth < 6) {
            val parent = cur.parent ?: break
            val pClass = parent.className?.toString() ?: ""
            val pId = parent.viewIdResourceName ?: ""
            if (pClass.contains("RecyclerView") || pClass.contains("ListView") || pId.endsWith(":id/list")) {
                return cur
            }
            val pr = Rect()
            parent.getBoundsInScreen(pr)
            if (pr.height() > (size.height * 0.78).toInt()) {
                return lastGood
            }
            lastGood = parent
            cur = parent
            depth++
        }
        return lastGood
    }

    private fun detectOutgoing(rowNode: AccessibilityNodeInfo?, textBounds: Rect, size: ScreenSize): Boolean {
        if (rowNode != null) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(rowNode)
            var count = 0
            while (stack.isNotEmpty() && count < 45) {
                count++
                val cur = stack.removeLast()
                val id = cur.viewIdResourceName ?: ""
                val cd = cur.contentDescription?.toString()?.lowercase(Locale.ROOT) ?: ""
                if (id.endsWith(":id/status") ||
                    cd == "dibaca" || cd == "terkirim" || cd == "terkirim ke perangkat" ||
                    cd == "read" || cd == "delivered" || cd == "sent" || cd == "pending"
                ) {
                    return true
                }
                for (i in 0 until cur.childCount) {
                    cur.getChild(i)?.let { stack.add(it) }
                }
            }
        }
        return textBounds.centerX() >= (size.width * 0.52).toInt()
    }

    private fun hasLargeImageInRow(rowNode: AccessibilityNodeInfo?, size: ScreenSize): Boolean {
        if (rowNode == null) return false
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(rowNode)
        var count = 0
        while (stack.isNotEmpty() && count < 45) {
            count++
            val cur = stack.removeLast()
            val cls = cur.className?.toString() ?: ""
            val id = cur.viewIdResourceName ?: ""
            if (cls == "android.widget.ImageView" || id.endsWith(":id/image") || id.endsWith(":id/thumb")) {
                val r = Rect()
                cur.getBoundsInScreen(r)
                if (r.width() >= (size.width * 0.24).toInt() && r.height() >= 110) {
                    return true
                }
            }
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { stack.add(it) }
            }
        }
        return false
    }

    private fun findAdjacentImageBoundsAbove(
        root: AccessibilityNodeInfo,
        textMatch: BubbleCandidate,
        cfg: AppConfig,
        size: ScreenSize
    ): Rect? {
        val textTop = textMatch.rowNode?.let {
            Rect().also { r -> it.getBoundsInScreen(r) }.top
        } ?: textMatch.bounds.top

        val nodes = collectAllNodes(root)
        var bestImg: Rect? = null
        var bestGap = Int.MAX_VALUE

        for (n in nodes) {
            val cls = n.className?.toString() ?: ""
            val id = n.viewIdResourceName ?: ""
            if (cls != "android.widget.ImageView" && !id.endsWith(":id/image")) continue
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() < (size.width * 0.26).toInt() || r.height() < 120) continue
            if (r.bottom > textTop + 12) continue
            val gap = textTop - r.bottom
            if (gap in 0..160) {
                // Pastikan bubble gambar di atas bukan bagian dari pesan JP lain yang berteks panjang
                val parentRow = findMessageRowContainer(n, size)
                var longTextInside = false
                if (parentRow != null) {
                    val rowNodes = collectAllNodes(parentRow)
                    for (rn in rowNodes) {
                        val rt = rn.text?.toString() ?: continue
                        if (rt.length > 45 && JpMatcher.evaluate(rt, cfg.rules).lolos) {
                            longTextInside = true
                            break
                        }
                    }
                }
                if (!longTextInside && gap < bestGap) {
                    bestGap = gap
                    bestImg = r
                }
            }
        }
        return bestImg
    }

    private fun selectBubbleByLongPress(cand: BubbleCandidate): Boolean {
        var cur: AccessibilityNodeInfo? = cand.node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isLongClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    return true
                }
            }
            cur = cur.parent
            depth++
        }
        val gx = (cand.bounds.left + cand.bounds.width() * 0.55f)
            .coerceIn(cand.bounds.left + 20f, cand.bounds.right - 20f)
        val gy = (cand.bounds.top + minOf(48f, cand.bounds.height() * 0.35f))
            .coerceIn(cand.bounds.top + 14f, cand.bounds.bottom - 14f)
        return dispatchLongPress(gx, gy, 650L)
    }

    private fun clickReadMore(bounds: Rect) {
        val x = (bounds.right - 72f).coerceIn(bounds.left + 20f, bounds.right - 10f)
        val y = (bounds.bottom - 22f).coerceIn(bounds.top + 10f, bounds.bottom - 6f)
        dispatchTap(x, y)
    }

    private fun findForwardToolbarButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in collectAllNodes(root)) {
            val id = n.viewIdResourceName ?: ""
            val cd = n.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            val txt = n.text?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            if (id.endsWith(":id/menuitem_forward") ||
                id.endsWith(":id/forward") ||
                cd == "teruskan" || cd == "forward" ||
                txt == "teruskan" || txt == "forward"
            ) {
                return n
            }
        }
        return null
    }

    private fun isForwardPickerScreen(root: AccessibilityNodeInfo): Boolean {
        for (n in collectAllNodes(root)) {
            val id = n.viewIdResourceName ?: ""
            val t = n.text?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            if (id.endsWith(":id/contactpicker_row_name") ||
                t == "teruskan ke" || t == "teruskan ke..." ||
                t == "teruskan ke…" || t == "forward to" || t == "forward to..." ||
                t == "chat terkini" || t == "recent chats" ||
                t == "sering dihubungi" || t == "frequently contacted"
            ) {
                return true
            }
        }
        return false
    }

    private fun findUniqueExactContact(
        root: AccessibilityNodeInfo,
        targetName: String,
        size: ScreenSize
    ): Pair<String, PickerCandidate?> {
        val hits = mutableListOf<PickerCandidate>()
        val seenPositions = mutableSetOf<String>()
        val nodes = collectAllNodes(root)

        val ignoreSet = setOf(
            "teruskan ke", "teruskan ke...", "teruskan ke…", "forward to",
            "chat terkini", "recent chats", "sering dihubungi", "frequently contacted",
            "kontak lain", "other contacts", "cari", "search"
        )

        for (n in nodes) {
            val cls = n.className?.toString() ?: ""
            if (cls == "android.widget.EditText") continue
            val id = n.viewIdResourceName ?: ""
            if (id.endsWith(":id/search_src_text")) continue

            val raw = n.text?.toString()?.trim() ?: continue
            if (raw.isEmpty()) continue
            val lower = raw.lowercase(Locale.ROOT)
            if (ignoreSet.contains(lower)) continue

            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.top < (size.height * 0.12).toInt() || r.bottom > (size.height * 0.90).toInt()) continue

            if (JpMatcher.isSameTarget(targetName, raw)) {
                val posKey = "${r.top / 45}"
                if (seenPositions.add(posKey)) {
                    hits.add(PickerCandidate(n, raw, r))
                }
            }
        }

        return when {
            hits.size == 1 -> "OK" to hits[0]
            hits.size > 1 -> "AMBIGUOUS" to null
            else -> "NONE" to null
        }
    }

    private fun searchContactInPicker(
        pickerRoot: AccessibilityNodeInfo,
        targetName: String,
        runId: Int,
        waMode: String
    ): Boolean {
        val nodes = collectAllNodes(pickerRoot)
        var editNode: AccessibilityNodeInfo? = null
        var searchBtn: AccessibilityNodeInfo? = null

        for (n in nodes) {
            val id = n.viewIdResourceName ?: ""
            val cls = n.className?.toString() ?: ""
            val cd = n.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            if (id.endsWith(":id/search_src_text") || cls == "android.widget.EditText") {
                editNode = n
            } else if (id.endsWith(":id/menuitem_search") || cd == "cari" || cd == "search") {
                searchBtn = n
            }
        }

        if (editNode == null && searchBtn != null) {
            clickNodeOrCenter(searchBtn)
            if (!sleepAlive(runId, 480)) return false
            val refreshed = getActiveWaRoot(waMode) ?: return false
            for (n in collectAllNodes(refreshed)) {
                val id = n.viewIdResourceName ?: ""
                val cls = n.className?.toString() ?: ""
                if (id.endsWith(":id/search_src_text") || cls == "android.widget.EditText") {
                    editNode = n
                    break
                }
            }
        }

        val input = editNode ?: return false
        val query = JpMatcher.extractPhoneDigits(targetName).ifEmpty { targetName }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }
        return input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findMessageInput(root: AccessibilityNodeInfo, size: ScreenSize): AccessibilityNodeInfo? {
        for (n in collectAllNodes(root)) {
            val id = n.viewIdResourceName ?: ""
            val cls = n.className?.toString() ?: ""
            if (id.endsWith(":id/entry")) return n
            if (cls == "android.widget.EditText") {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.top > (size.height * 0.45).toInt()) return n
            }
        }
        return null
    }

    private fun findSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in collectAllNodes(root)) {
            val id = n.viewIdResourceName ?: ""
            val cd = n.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""
            if (id.endsWith(":id/send") || cd == "kirim" || cd == "send") {
                return n
            }
        }
        return null
    }

    private fun clickNodeOrCenter(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            cur = cur.parent
            depth++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.width() > 0 && r.height() > 0) {
            return dispatchTap(r.exactCenterX(), r.exactCenterY())
        }
        return false
    }

    private fun scrollChatUp(root: AccessibilityNodeInfo, size: ScreenSize): Boolean {
        // Coba gesture swipe ke bawah (memunculkan chat lebih lama di atas)
        val x = size.width * 0.50f
        val startY = size.height * 0.30f
        val endY = size.height * 0.76f
        if (dispatchSwipe(x, startY, x, endY, 340L)) return true

        // Fallback ACTION_SCROLL_BACKWARD pada RecyclerView/ListView
        for (n in collectAllNodes(root)) {
            val cls = n.className?.toString() ?: ""
            if (cls.contains("RecyclerView") || cls.contains("ListView")) {
                if (n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
            }
        }
        return false
    }

    private fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        return sendGestureSync(GestureDescription.Builder().addStroke(stroke).build(), 1200L)
    }

    private fun dispatchLongPress(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return sendGestureSync(GestureDescription.Builder().addStroke(stroke).build(), durationMs + 1200L)
    }

    private fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return sendGestureSync(GestureDescription.Builder().addStroke(stroke).build(), durationMs + 1200L)
    }

    private fun sendGestureSync(gesture: GestureDescription, timeoutMs: Long): Boolean {
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        val ok = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    result.set(true)
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    result.set(false)
                    latch.countDown()
                }
            },
            null
        )
        if (!ok) return false
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS) && result.get()
        } catch (_: InterruptedException) {
            false
        }
    }
}
