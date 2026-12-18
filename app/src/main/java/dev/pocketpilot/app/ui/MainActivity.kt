package dev.pocketpilot.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import dev.pocketpilot.app.R
import dev.pocketpilot.app.agent.AgentRunner
import dev.pocketpilot.app.agent.AgentStatusBus
import dev.pocketpilot.app.data.Prefs
import dev.pocketpilot.app.service.AgentAccessibilityService
import dev.pocketpilot.app.service.OverlayBubbleService

/**
 * 控制台：权限入口、模型配置、任务输入、运行日志。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var runner: AgentRunner
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusAccessibility: TextView
    private lateinit var etBaseUrl: EditText
    private lateinit var etApiKey: EditText
    private lateinit var etModel: EditText
    private lateinit var etMaxSteps: EditText
    private lateinit var etSettle: EditText
    private lateinit var etTask: EditText
    private lateinit var tvLog: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnOverlay: Button

    private val logBuffer = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        bindViews()
        loadConfig()

        runner = AgentRunner(this, prefs) { line ->
            ui.post { appendLog(line) }
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnOverlayPermission).setOnClickListener {
            requestOverlayPermission()
        }
        btnOverlay.setOnClickListener { startOverlayBubble() }
        btnStart.setOnClickListener { startAgent() }
        btnStop.setOnClickListener {
            runner.stop()
            appendLog("已请求停止")
        }

        appendLog("PocketPilot 0.1.0 · 等待任务")
        askNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionState()
        updateButtons()
    }

    override fun onPause() {
        super.onPause()
        saveConfig()
    }

    private fun bindViews() {
        statusAccessibility = findViewById(R.id.statusAccessibility)
        etBaseUrl = findViewById(R.id.etBaseUrl)
        etApiKey = findViewById(R.id.etApiKey)
        etModel = findViewById(R.id.etModel)
        etMaxSteps = findViewById(R.id.etMaxSteps)
        etSettle = findViewById(R.id.etSettle)
        etTask = findViewById(R.id.etTask)
        tvLog = findViewById(R.id.tvLog)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnOverlay = findViewById(R.id.btnOverlay)
    }

    private fun loadConfig() {
        etBaseUrl.setText(prefs.baseUrl)
        etApiKey.setText(prefs.apiKey)
        etModel.setText(prefs.model)
        etMaxSteps.setText(prefs.maxSteps.toString())
        etSettle.setText(prefs.settleMs.toString())
    }

    private fun saveConfig() {
        prefs.baseUrl = etBaseUrl.text.toString()
        prefs.apiKey = etApiKey.text.toString()
        prefs.model = etModel.text.toString()
        prefs.maxSteps = etMaxSteps.text.toString().toIntOrNull() ?: Prefs.DEFAULT_MAX_STEPS
        prefs.settleMs = etSettle.text.toString().toIntOrNull() ?: Prefs.DEFAULT_SETTLE_MS
    }

    private fun refreshPermissionState() {
        val ready = AgentAccessibilityService.isReady()
        statusAccessibility.text = getString(
            if (ready) R.string.status_accessibility_on else R.string.status_accessibility_off
        )
        val overlayGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        btnOverlay.visibility = if (overlayGranted) View.VISIBLE else View.GONE
    }

    private fun updateButtons() {
        btnStart.isEnabled = !runner.isRunning
        btnStop.isEnabled = runner.isRunning
    }

    private fun startAgent() {
        val task = etTask.text.toString().trim()
        if (task.isEmpty()) {
            toast("请先描述任务")
            return
        }
        if (!AgentAccessibilityService.isReady()) {
            toast("请先开启 PocketPilot 无障碍服务")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        saveConfig()
        if (prefs.apiKey.isBlank()) {
            toast("请填写 API Key")
            return
        }
        if (runner.start(task)) {
            appendLog("──────── 开始任务 ────────")
            ui.post { updateButtons() }
            ui.postDelayed({ updateButtons() }, 600)
        } else {
            toast("任务已在运行")
        }
    }

    private fun startOverlayBubble() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }
        val intent = Intent(this, OverlayBubbleService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        toast("悬浮球已开启")
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (Settings.canDrawOverlays(this)) {
            toast("已拥有悬浮窗权限")
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        startActivity(intent)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION)
        }
    }

    private fun appendLog(line: String) {
        logBuffer.addLast(line)
        while (logBuffer.size > 300) logBuffer.removeFirst()
        tvLog.text = logBuffer.joinToString("\n") + "\n" + AgentStatusBus.currentText
        ui.postDelayed({ updateButtons() }, 300)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQUEST_NOTIFICATION = 10
    }
}
