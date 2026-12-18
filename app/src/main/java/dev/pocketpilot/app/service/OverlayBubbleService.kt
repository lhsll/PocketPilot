package dev.pocketpilot.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import dev.pocketpilot.app.R
import dev.pocketpilot.app.agent.AgentStatusBus
import dev.pocketpilot.app.ui.MainActivity
import kotlin.math.abs

/**
 * 悬浮窗：显示 Agent 当前在做什么，点一下回到控制台，长按立刻停止任务。
 * 需要“显示在其他应用上层”权限（SYSTEM_ALERT_WINDOW）。
 */
class OverlayBubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var statusView: TextView? = null
    private var statusListener: AgentStatusBus.Listener? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        addBubble()
        val listener = AgentStatusBus.Listener { text, running -> render(text, running) }
        statusListener = listener
        AgentStatusBus.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        statusListener?.let { AgentStatusBus.removeListener(it) }
        bubble?.let { view -> runCatching { windowManager.removeView(view) } }
        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun addBubble() {
        val view = LayoutInflater.from(this).inflate(R.layout.view_bubble, null)
        val text = view.findViewById<TextView>(R.id.bubbleText)
        statusView = text

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(180)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    dragging = false
                    return@setOnTouchListener true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) dragging = true
                    if (dragging) {
                        layoutParams.x = startX + dx.toInt()
                        layoutParams.y = startY + dy.toInt()
                        runCatching { windowManager.updateViewLayout(view, layoutParams) }
                    }
                    return@setOnTouchListener true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        v.performClick()
                    } else {
                        openConsole()
                    }
                    return@setOnTouchListener true
                }
            }
            false
        }
        view.setOnLongClickListener {
            AgentStatusBus.requestStop()
            AgentStatusBus.publish("已请求停止", true)
            true
        }

        windowManager.addView(view, layoutParams)
        bubble = view
        params = layoutParams
        render(AgentStatusBus.currentText, AgentStatusBus.isRunning)
    }

    private fun render(text: String, running: Boolean) {
        val short = if (text.length > 12) text.take(12) + "…" else text
        statusView?.text = if (running) short else "空闲"
        statusView?.setBackgroundResource(if (running) R.drawable.bg_bubble_running else R.drawable.bg_bubble)
    }

    private fun openConsole() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, OverlayBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_text))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_close_overlay), stopIntent)
            .build()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "pocketpilot_overlay"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "dev.pocketpilot.app.OVERLAY_STOP"
    }
}
