package dev.pocketpilot.app.agent

import android.content.Context
import dev.pocketpilot.app.data.Prefs
import dev.pocketpilot.app.service.AgentAccessibilityService
import dev.pocketpilot.core.llm.LlmOptions
import dev.pocketpilot.core.llm.OpenAiCompatClient
import dev.pocketpilot.core.loop.AgentLoop
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.AgentConfig
import dev.pocketpilot.core.model.AgentListener
import dev.pocketpilot.core.model.RunResult
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.prompt.ScreenRenderer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 把 AgentLoop 放到后台线程执行，并把进度分发给 UI / 悬浮窗。
 */
class AgentRunner(
    context: Context,
    private val prefs: Prefs,
    private val onLog: (String) -> Unit,
) {

    private val appContext = context.applicationContext
    private val stopRequested = AtomicBoolean(false)

    @Volatile
    private var worker: Thread? = null

    val isRunning: Boolean get() = worker?.isAlive == true

    fun start(task: String): Boolean {
        if (isRunning) return false
        val service = AgentAccessibilityService.instance ?: run {
            onLog("无障碍服务未开启，无法开始任务")
            return false
        }
        if (prefs.apiKey.isBlank()) {
            onLog("请先填写 API Key")
            return false
        }

        stopRequested.set(false)
        AgentStatusBus.clearStop()
        val llm = OpenAiCompatClient(
            LlmOptions(
                baseUrl = prefs.baseUrl,
                apiKey = prefs.apiKey,
                model = prefs.model,
                maxTokens = 800,
            )
        )
        val config = AgentConfig(
            maxSteps = prefs.maxSteps,
            actionSettleMs = prefs.settleMs.toLong(),
            historyKeepRecent = prefs.historyKeepRecent,
        )
        val controller = AndroidDeviceController(service)

        val listener = object : AgentListener {
            override fun onStepBegin(step: Int) {
                publish("第 ${step + 1} 步：思考中", true)
                onLog("── 第 ${step + 1} 步 ──")
            }

            override fun onModelReply(step: Int, reply: String, action: Action) {
                val brief = reply.replace("\n", " ").take(160)
                onLog("模型：$brief")
                publish("第 ${step + 1} 步：${describeAction(action)}", true)
            }

            override fun onActionResult(step: Int, action: Action, result: ActionResult) {
                onLog((if (result.ok) "执行：成功 · " else "执行：失败 · ") + result.message)
            }

            override fun onScreen(step: Int, screen: ScreenState) {
                val summary = ScreenRenderer.summarize(ScreenRenderer.render(screen))
                onLog("画面：$summary")
            }

            override fun onFinish(result: RunResult) {
                onLog(describeResult(result))
            }
        }

        onLog("任务开始：$task")
        publish("准备中", true)

        worker = Thread({
            try {
                val loop = AgentLoop(llm, controller, config, listener) { stopRequested.get() || AgentStatusBus.stopRequested }
                val result = loop.run(task)
                publish(if (result is RunResult.Finished && result.success) "任务完成" else "已结束", false)
            } catch (t: Throwable) {
                onLog("运行异常：${t.javaClass.simpleName}: ${t.message}")
                publish("运行异常", false)
            }
        }, "pocketpilot-agent").also { it.start() }
        return true
    }

    fun stop() {
        stopRequested.set(true)
        onLog("已请求停止……")
    }

    private fun publish(text: String, running: Boolean) {
        AgentStatusBus.publish(text, running)
    }

    companion object {

        fun describeAction(action: Action): String = when (action) {
            is Action.Tap -> "点击 (${action.x}, ${action.y})"
            is Action.TapNode -> "点击节点 [${action.index}]"
            is Action.LongPress -> "长按 (${action.x}, ${action.y})"
            is Action.Swipe -> "滑动"
            is Action.Scroll -> "滚动 ${action.direction.name.lowercase()}"
            is Action.TypeText -> "输入「${action.text.take(12)}」"
            is Action.Key -> "按键 ${action.name}"
            is Action.OpenApp -> "打开「${action.app}」"
            is Action.Wait -> "等待 ${action.seconds}s"
            is Action.Finish -> "结束"
            is Action.AskUser -> "等待人工确认"
            is Action.Invalid -> "输出无法解析"
        }

        fun describeResult(result: RunResult): String = when (result) {
            is RunResult.Finished ->
                (if (result.success) "任务完成" else "任务失败") + "：${result.message}（${result.steps} 步）"
            is RunResult.NeedsUser -> "需要你介入：${result.question}"
            is RunResult.Stopped -> "已停止：${result.reason}（${result.steps} 步）"
        }
    }
}
