package id.asistenjp.app

import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference

object AppState {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var accessibilityServiceRef: WeakReference<JpAccessibilityService>? = null

    @Volatile
    var overlayActive: Boolean = false

    @Volatile
    var statusListener: ((String) -> Unit)? = null

    fun setAccessibilityService(service: JpAccessibilityService?) {
        accessibilityServiceRef = service?.let { WeakReference(it) }
    }

    fun getAccessibilityService(): JpAccessibilityService? {
        return accessibilityServiceRef?.get()
    }

    fun updateStatus(text: String) {
        mainHandler.post {
            statusListener?.invoke(text)
        }
    }
}
