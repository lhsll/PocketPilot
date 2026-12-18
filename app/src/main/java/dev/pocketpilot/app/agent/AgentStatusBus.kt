package dev.pocketpilot.app.agent

import java.util.concurrent.CopyOnWriteArraySet

/**
 * 一个极简的运行状态总线：Activity 与悬浮窗都订阅它，避免互相持有引用。
 */
object AgentStatusBus {

    fun interface Listener {
        fun onStatus(text: String, running: Boolean)
    }

    @Volatile
    private var statusText: String = "空闲"

    @Volatile
    private var running: Boolean = false

    private val listeners = CopyOnWriteArraySet<Listener>()

    /** 悬浮球长按 / 通知动作触发的外部停止请求。 */
    @Volatile
    var stopRequested: Boolean = false
        private set

    fun requestStop() {
        stopRequested = true
    }

    fun clearStop() {
        stopRequested = false
    }

    fun publish(text: String, isRunning: Boolean) {
        statusText = text
        running = isRunning
        listeners.forEach { it.onStatus(text, isRunning) }
    }

    fun addListener(listener: Listener) {
        listeners += listener
        listener.onStatus(statusText, running)
    }

    fun removeListener(listener: Listener) {
        listeners -= listener
    }

    val currentText: String get() = statusText

    val isRunning: Boolean get() = running
}
