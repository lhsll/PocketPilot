package dev.pocketpilot.sim

import dev.pocketpilot.core.llm.LlmClient
import dev.pocketpilot.core.llm.LlmOptions
import dev.pocketpilot.core.llm.OpenAiCompatClient
import dev.pocketpilot.core.loop.AgentLoop
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.AgentConfig
import dev.pocketpilot.core.model.AgentListener
import dev.pocketpilot.core.model.ChatMessage
import dev.pocketpilot.core.model.RunResult
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.prompt.ScreenRenderer
import dev.pocketpilot.core.sim.SimulatedDevice

/**
 * 在终端里跑一遍完整的 Agent 循环。
 *
 *   ./scripts/run-demo.sh              # 用脚本化的假模型，无需网络与 API Key
 *   ./scripts/run-demo.sh --live       # 用真实 OpenAI 兼容接口（读环境变量）
 *
 * --live 需要：PP_BASE_URL / PP_API_KEY / PP_MODEL
 */
private val SCRIPTED_REPLIES = listOf(
    """{"action":"open_app","app":"设置"}""",
    """{"action":"tap_node","index":1}""",
    """{"action":"tap_node","index":0}""",
    """{"action":"tap_node","index":1}""",
    """{"action":"type","text":"pocketpilot-demo","index":0}""",
    """{"action":"tap_node","index":1}""",
    """{"action":"finish","success":true,"message":"已连接 Wi-Fi「Home-5G」"}""",
)

private class ScriptedClient(private val replies: List<String>) : LlmClient {
    private var index = 0
    override fun complete(messages: List<ChatMessage>): String {
        val reply = replies.getOrNull(index) ?: """{"action":"finish","success":false,"message":"脚本用完了"}"""
        index++
        return reply
    }
}

private class ConsoleListener : AgentListener {
    override fun onStepBegin(step: Int) {
        print("\n[%02d] ".format(step + 1))
    }

    override fun onModelReply(step: Int, reply: String, action: Action) {
        val oneLine = reply.replace("\n", " ").trim()
        println("model  > " + if (oneLine.length > 100) oneLine.take(100) + "…" else oneLine)
    }

    override fun onActionResult(step: Int, action: Action, result: ActionResult) {
        val mark = if (result.ok) "OK  " else "FAIL"
        println("       device > $mark ${result.message}")
    }

    override fun onFinish(result: RunResult) {
        val text = when (result) {
            is RunResult.Finished -> "FINISHED · ${result.message} · ${result.steps} steps"
            is RunResult.NeedsUser -> "NEEDS_USER · ${result.question}"
            is RunResult.Stopped -> "STOPPED · ${result.reason}"
        }
        println("\n       result > $text")
    }
}

fun main(args: Array<String>) {
    val live = args.contains("--live")
    val task = "打开设置，连接 Wi-Fi「Home-5G」"
    val device = SimulatedDevice()

    println("PocketPilot · Android GUI Agent (core simulator)")
    println("mode   : " + if (live) "live LLM" else "scripted LLM (no API key required)")
    println("task   : $task")
    println("device : SimulatedDevice 1080x2400")
    println(String(CharArray(64) { '-' }))

    println("\n--- observation sent to the model (first step) ---")
    println(ScreenRenderer.render(device.observe()))

    val llm: LlmClient = if (live) {
        val baseUrl = System.getenv("PP_BASE_URL") ?: error("缺少 PP_BASE_URL")
        val apiKey = System.getenv("PP_API_KEY") ?: error("缺少 PP_API_KEY")
        val model = System.getenv("PP_MODEL") ?: error("缺少 PP_MODEL")
        println("\nusing model: $model @ $baseUrl")
        OpenAiCompatClient(LlmOptions(baseUrl = baseUrl, apiKey = apiKey, model = model, maxTokens = 512))
    } else {
        ScriptedClient(SCRIPTED_REPLIES)
    }

    val config = AgentConfig(maxSteps = if (live) 15 else 10, actionSettleMs = if (live) 1200 else 0)
    val result = AgentLoop(llm, device, config, ConsoleListener()).run(task)

    println("\n--- final screen ---")
    val finalScreen: ScreenState = device.observe()
    println("app    : ${finalScreen.appLabel} (${finalScreen.packageName})")
    println("state  : " + when {
        device.connectedSsid != null -> "Wi-Fi 已连接：${device.connectedSsid}"
        else -> "未连接 Wi-Fi"
    })
    println("events : ${device.events.size} actions executed")
    println("exit   : " + when (result) {
        is RunResult.Finished -> if (result.success) 0 else 1
        else -> 1
    })
}
