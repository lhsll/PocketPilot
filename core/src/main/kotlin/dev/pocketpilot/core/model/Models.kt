package dev.pocketpilot.core.model

/** 对话角色。 */
enum class Role { SYSTEM, USER, ASSISTANT }

data class ChatMessage(val role: Role, val content: String) {
    companion object {
        fun system(content: String) = ChatMessage(Role.SYSTEM, content)
        fun user(content: String) = ChatMessage(Role.USER, content)
        fun assistant(content: String) = ChatMessage(Role.ASSISTANT, content)
    }
}

/** 屏幕坐标矩形（像素）。 */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun clampTo(width: Int, height: Int): RectI = RectI(
        left.coerceIn(0, width),
        top.coerceIn(0, height),
        right.coerceIn(0, width),
        bottom.coerceIn(0, height),
    )

    override fun toString(): String = "($left,$top,$right,$bottom)"
}

/**
 * 屏幕上可被模型“看见”的一个节点。
 * index 由 AgentAccessibilityService 在生成快照时分配，tap_node / scroll 等动作使用它。
 */
data class UiNode(
    val index: Int,
    val className: String,
    val text: String = "",
    val contentDescription: String = "",
    val hint: String = "",
    val bounds: RectI,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
)

/** 某一时刻的屏幕快照。 */
data class ScreenState(
    val packageName: String,
    val appLabel: String,
    val width: Int,
    val height: Int,
    val nodes: List<UiNode>,
    val capturedAtMs: Long = System.currentTimeMillis(),
) {
    val isEmpty: Boolean get() = nodes.isEmpty()

    fun nodeAt(index: Int): UiNode? = nodes.firstOrNull { it.index == index }
}

enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

enum class KeyName { BACK, HOME, RECENTS, NOTIFICATIONS, ENTER }

/** 模型的下一步动作。 */
sealed class Action {
    data class Tap(val x: Int, val y: Int) : Action()

    data class TapNode(val index: Int) : Action()

    data class LongPress(val x: Int, val y: Int, val durationMs: Int = 700) : Action()

    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Int = 300) : Action()

    data class Scroll(val direction: ScrollDirection, val index: Int? = null) : Action()

    data class TypeText(val text: String, val index: Int? = null, val clear: Boolean = true) : Action()

    data class Key(val name: KeyName) : Action()

    data class OpenApp(val app: String) : Action()

    data class Wait(val seconds: Double) : Action()

    data class Finish(val success: Boolean, val message: String) : Action()

    data class AskUser(val question: String) : Action()

    data class Invalid(val raw: String, val reason: String) : Action()
}

data class ActionResult(
    val ok: Boolean,
    val message: String = "",
    val detail: String = "",
) {
    companion object {
        fun ok(message: String = "", detail: String = "") = ActionResult(true, message, detail)
        fun fail(message: String, detail: String = "") = ActionResult(false, message, detail)
    }
}

/** Agent 运行参数。 */
data class AgentConfig(
    val maxSteps: Int = 20,
    val actionSettleMs: Long = 900L,
    val historyKeepRecent: Int = 3,
    val maxNodesInPrompt: Int = 60,
)

/** 每一步的完整记录，方便调试面板与回放。 */
data class StepRecord(
    val step: Int,
    val reply: String,
    val action: Action,
    val result: ActionResult?,
    val screen: ScreenState?,
)

sealed class RunResult {
    data class Finished(val success: Boolean, val message: String, val steps: Int) : RunResult()

    data class NeedsUser(val question: String, val steps: Int) : RunResult()

    data class Stopped(val reason: String, val steps: Int) : RunResult()
}

/** 供 UI 层（Android 悬浮窗 / 调试面板）订阅的回调。所有回调都在调用 run() 的线程上触发。 */
interface AgentListener {
    fun onStepBegin(step: Int) {}
    fun onModelReply(step: Int, reply: String, action: Action) {}
    fun onActionResult(step: Int, action: Action, result: ActionResult) {}
    fun onScreen(step: Int, screen: ScreenState) {}
    fun onFinish(result: RunResult) {}

    object None : AgentListener
}

/** 设备抽象：Android 上由 AccessibilityService 实现，测试/演示由 SimulatedDevice 实现。 */
interface DeviceController {
    fun observe(): ScreenState
    fun execute(action: Action): ActionResult
}
