package id.pulzzstore.asistenjp.service

import android.annotation.SuppressLint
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
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import id.pulzzstore.asistenjp.R
import id.pulzzstore.asistenjp.core.AppLogger
import id.pulzzstore.asistenjp.core.BotSnapshot
import id.pulzzstore.asistenjp.core.BotStateBus
import id.pulzzstore.asistenjp.ui.MainActivity
import kotlin.math.abs

class FloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var btnJp: Button? = null
    private var tvStatus: TextView? = null

    private val stateListener: (BotSnapshot) -> Unit = { snap ->
        btnJp?.text = if (snap.running) "Pause" else "JP"
        tvStatus?.text = snap.statusText
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundSafe()
        showOverlay()
        BotStateBus.addListener(stateListener)
        BotStateBus.update(isOverlayShowing = true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        BotStateBus.removeListener(stateListener)
        BotStateBus.update(isOverlayShowing = false)
        removeOverlay()
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        val channelId = "asisten_jp_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                channelId,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_jp)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_body))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, 1001, notification, fgsType)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        if (overlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating_bar, null)
        overlayView = view

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 220
        }
        layoutParams = params

        btnJp = view.findViewById(R.id.btnOverlayJp)
        val btnTanya = view.findViewById<Button>(R.id.btnOverlayTanya)
        val btnStop = view.findViewById<Button>(R.id.btnOverlayStop)
        val btnClose = view.findViewById<TextView>(R.id.btnOverlayClose)
        val dragHandle = view.findViewById<TextView>(R.id.tvDragHandle)
        tvStatus = view.findViewById(R.id.tvOverlayStatus)

        btnJp?.setOnClickListener {
            val svc = JpAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Aktifkan Aksesibilitas Asisten JP dulu!", Toast.LENGTH_SHORT).show()
                AppLogger.log("Overlay [JP]: layanan Aksesibilitas belum aktif.")
                return@setOnClickListener
            }
            svc.toggleQueueFromOverlay()
        }

        btnTanya.setOnClickListener {
            val svc = JpAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Aktifkan Aksesibilitas Asisten JP dulu!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            svc.recordCurrentChatTemplate()
        }

        btnStop.setOnClickListener {
            JpAccessibilityService.instance?.stopQueue("Dihentikan lewat tombol [Stop]")
        }

        btnClose.setOnClickListener {
            JpAccessibilityService.instance?.stopQueue("Overlay ditutup")
            stopSelf()
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (abs(dx) > 2 || abs(dy) > 2) {
                        lp.x = initialX + dx.toInt()
                        lp.y = initialY + dy.toInt()
                        try {
                            windowManager?.updateViewLayout(overlayView, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            AppLogger.log("Gagal menampilkan overlay: ${e.message}")
            stopSelf()
        }
    }

    private fun removeOverlay() {
        val v = overlayView ?: return
        try {
            windowManager?.removeView(v)
        } catch (_: Exception) {
        }
        overlayView = null
    }

    companion object {
        const val ACTION_SHOW = "id.pulzzstore.asistenjp.OVERLAY_SHOW"
        const val ACTION_HIDE = "id.pulzzstore.asistenjp.OVERLAY_HIDE"

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_SHOW
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOverlayService::class.java))
        }
    }
}
