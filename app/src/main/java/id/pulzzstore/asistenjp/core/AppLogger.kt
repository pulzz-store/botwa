package id.pulzzstore.asistenjp.core

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    private const val MAX_LINES = 80
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val lines = ArrayDeque<String>()
    private val listeners = mutableSetOf<(String) -> Unit>()

    @Synchronized
    fun log(message: String) {
        val stamp = timeFmt.format(Date())
        lines.addLast("[$stamp] $message")
        while (lines.size > MAX_LINES) {
            lines.removeFirst()
        }
        val snapshot = lines.joinToString("\n")
        mainHandler.post {
            listeners.forEach { it(snapshot) }
        }
    }

    @Synchronized
    fun snapshot(): String = if (lines.isEmpty()) "Siap." else lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        mainHandler.post {
            listeners.forEach { it("Log dibersihkan.") }
        }
    }

    @Synchronized
    fun addListener(listener: (String) -> Unit) {
        listeners.add(listener)
        listener(snapshot())
    }

    @Synchronized
    fun removeListener(listener: (String) -> Unit) {
        listeners.remove(listener)
    }
}
