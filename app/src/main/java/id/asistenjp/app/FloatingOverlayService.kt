package id.asistenjp.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_STOP = "id.asistenjp.app.ACTION_STOP_OVERLAY"
        private const val CHANNEL_ID = "asisten_jp_overlay_channel"
        private const val NOTIF_ID = 4102
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var tvStatus: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            AppState.overlayActive = false
            stopSelf()
            return START_NOT_STICKY
        }

        startInForeground()
        showOverlayIfNeeded()
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Tombol Melayang Asisten JP",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle("Asisten JP aktif")
            .setContentText("Tombol melayang siap dipakai di atas WhatsApp.")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(0, "Tutup", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun showOverlayIfNeeded() {
        if (overlayView != null) return

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating, null)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 260
        }

        val btnDrag = view.findViewById<View>(R.id.btnDrag)
        val btnJp = view.findViewById<View>(R.id.btnJp)
        val btnTanya = view.findViewById<View>(R.id.btnTanya)
        val btnStop = view.findViewById<View>(R.id.btnStop)
        tvStatus = view.findViewById(R.id.tvStatus)

        AppState.statusListener = { text ->
            tvStatus?.text = text
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f

        btnDrag.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (event.rawX - touchX).toInt()
                    lp.y = startY + (event.rawY - touchY).toInt()
                    try {
                        windowManager?.updateViewLayout(view, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        btnJp.setOnClickListener {
            val svc = AppState.getAccessibilityService()
            if (svc == null) {
                tvStatus?.text = "Aktifkan Aksesibilitas"
                ConfigStore.addLog(this, "Klik JP gagal: Layanan Aksesibilitas belum aktif.")
            } else {
                svc.triggerForwardJp()
            }
        }

        btnTanya.setOnClickListener {
            val svc = AppState.getAccessibilityService()
            if (svc == null) {
                tvStatus?.text = "Aktifkan Aksesibilitas"
                ConfigStore.addLog(this, "Klik Tanya gagal: Layanan Aksesibilitas belum aktif.")
            } else {
                svc.triggerSendTanya()
            }
        }

        btnStop.setOnClickListener {
            AppState.getAccessibilityService()?.stopCurrentTask("Berhenti")
                ?: run { tvStatus?.text = "Berhenti" }
        }

        try {
            windowManager?.addView(view, lp)
            overlayView = view
            params = lp
            AppState.overlayActive = true
            tvStatus?.text = if (AppState.getAccessibilityService() != null) "Siap" else "Aksesibilitas OFF"
            ConfigStore.addLog(this, "Tombol melayang diaktifkan.")
        } catch (e: Exception) {
            AppState.overlayActive = false
            ConfigStore.addLog(this, "Gagal tampilkan overlay: ${e.message}")
            stopSelf()
        }
    }

    override fun onDestroy() {
        AppState.statusListener = null
        AppState.overlayActive = false
        overlayView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        params = null
        super.onDestroy()
    }
}
