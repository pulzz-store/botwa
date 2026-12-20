package id.pulzzstore.asistenjp.core

import android.os.Handler
import android.os.Looper

data class BotSnapshot(
    val running: Boolean = false,
    val statusText: String = "Idle",
    val detailText: String = "Siap memulai antrean nomor.",
    val totalJp: Int = 0,
    val isOverlayShowing: Boolean = false
)

object BotStateBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(BotSnapshot) -> Unit>()

    @Volatile
    var current: BotSnapshot = BotSnapshot()
        private set

    fun update(
        running: Boolean = current.running,
        statusText: String = current.statusText,
        detailText: String = current.detailText,
        totalJp: Int = current.totalJp,
        isOverlayShowing: Boolean = current.isOverlayShowing
    ) {
        val next = BotSnapshot(running, statusText, detailText, totalJp, isOverlayShowing)
        current = next
        mainHandler.post {
            listeners.forEach { it(next) }
        }
    }

    fun addListener(listener: (BotSnapshot) -> Unit) {
        mainHandler.post {
            listeners.add(listener)
            listener(current)
        }
    }

    fun removeListener(listener: (BotSnapshot) -> Unit) {
        mainHandler.post {
            listeners.remove(listener)
        }
    }
}
