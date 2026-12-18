package dev.pocketpilot.core.loop

import dev.pocketpilot.core.llm.LlmClient
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.AgentConfig
import dev.pocketpilot.core.model.AgentListener
import dev.pocketpilot.core.model.ChatMessage
import dev.pocketpilot.core.model.DeviceController
import dev.pocketpilot.core.model.RunResult
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.parse.ActionParser
import dev.pocketpilot.core.prompt.Prompts

/**
 * PocketPilot 的核心 ReAct 循环：
 *
 *   观察屏幕 -> 模型决策（单个 JSON 动作）-> 执行动作 -> 等待界面稳定 -> 再观察
 *
 * 不依赖协程/Android，Android 侧只需把 [DeviceController] 与 [AgentListener] 接上。
 */
class AgentLoop(
    private val llm: LlmClient,
    private val device: DeviceController,
    private val config: AgentConfig = AgentConfig(),
    private val listener: AgentListener = AgentListener.None,
    private val shouldStop: () -> Boolean = { false },
) {

    fun run(task: String): RunResult {
        val messages = mutableListOf<ChatMessage>()
        messages += ChatMessage.system(Prompts.system())
        messages += ChatMessage.user(Prompts.task(task, safeObserve(), config.maxNodesInPrompt))

        var step = 0
        while (step < config.maxSteps) {
            if (shouldStop()) return finish(RunResult.Stopped("用户已停止", step))
            listener.onStepBegin(step)

            val reply = try {
                llm.complete(messages)
            } catch (e: Exception) {
                return finish(RunResult.Stopped("模型调用失败：${e.message}", step))
            }
            messages += ChatMessage.assistant(reply)

            val action = ActionParser.parse(reply)
            listener.onModelReply(step, reply, action)

            when (action) {
                is Action.Finish -> return finish(RunResult.Finished(action.success, action.message, step + 1))

                is Action.AskUser -> return finish(RunResult.NeedsUser(action.question, step + 1))

                is Action.Invalid -> {
                    messages += ChatMessage.user(
                        "上一步回复无法解析：${action.reason}。请只输出一个合法 JSON 对象，不要包含其他文字。"
                    )
                }

                else -> {
                    val result = try {
                        device.execute(action)
                    } catch (e: Exception) {
                        ActionResult.fail("执行异常：${e.message}")
                    }
                    listener.onActionResult(step, action, result)

                    val waitMs = if (action is Action.Wait) (action.seconds * 1000).toLong() else config.actionSettleMs
                    Thread.sleep(waitMs.coerceAtLeast(0L))

                    val screen = safeObserve()
                    listener.onScreen(step, screen)
                    messages += ChatMessage.user(Prompts.observation(result, screen, config.maxNodesInPrompt))
                    HistoryCompactor.compact(messages, config.historyKeepRecent)
                }
            }
            step++
        }
        return finish(RunResult.Stopped("达到最大步数（${config.maxSteps}），任务未完成", step))
    }

    private fun safeObserve(): ScreenState = try {
        device.observe()
    } catch (e: Exception) {
        ScreenState(packageName = "unknown", appLabel = "未知应用", width = 0, height = 0, nodes = emptyList())
    }

    private fun finish(result: RunResult): RunResult {
        listener.onFinish(result)
        return result
    }
}
