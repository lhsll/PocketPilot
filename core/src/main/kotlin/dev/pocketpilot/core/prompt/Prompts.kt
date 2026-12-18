package dev.pocketpilot.core.prompt

import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.model.UiNode

/**
 * 提示词与“屏幕状态”渲染。
 *
 * 设计目标：让 7B~30B 级别的模型也能稳定输出单个 JSON 动作。
 * 因此约束尽量少、动作名短、节点清单紧凑。
 */
object Prompts {

    fun system(): String = """
        你是 PocketPilot，一个运行在 Android 手机上的 GUI Agent。
        你通过无障碍服务观察屏幕，并通过点击、滑动、输入等动作完成用户交给你的任务。

        【输出格式】
        每一轮只输出一个 JSON 对象，不要输出任何解释、Markdown 或代码块。
        可用动作：
        - {"action":"tap","x":540,"y":1200}                 在屏幕坐标点击（像素）
        - {"action":"tap_node","index":3}                   点击屏幕清单中编号为 3 的节点（优先使用）
        - {"action":"long_press","x":540,"y":1200}          长按
        - {"action":"swipe","x1":540,"y1":1600,"x2":540,"y2":600}  滑动
        - {"action":"scroll","direction":"down","index":2}  在节点 2（或整屏）内滚动，direction 可为 up/down/left/right
        - {"action":"type","text":"你好","index":4}         在输入框节点 4 中输入文本（会先清空原有内容）
        - {"action":"key","name":"BACK"}                    按键：BACK / HOME / RECENTS / NOTIFICATIONS / ENTER
        - {"action":"open_app","app":"设置"}                按名称或包名打开应用
        - {"action":"wait","seconds":1.5}                   等待页面加载
        - {"action":"finish","success":true,"message":"已完成"}  任务结束
        - {"action":"ask_user","question":"需要您手动登录，请完成后再继续"}  遇到敏感操作时询问用户

        【规则】
        1. 每次只输出一个动作，执行后会给你新的“屏幕状态”。
        2. 优先使用 tap_node 而不是坐标点击：清单里的编号比像素坐标更可靠。
        3. 输入文本前先用 tap_node 点击目标输入框。
        4. 页面没有加载完时用 wait，不要连续输出同一个动作。
        5. 登录、支付、验证码、授权等敏感操作必须使用 ask_user，不要猜测用户信息。
        6. 任务完成（成功或确认失败）时使用 finish。
        7. 如果某个动作没有生效，换一种方式重试，不要机械重复。
    """.trimIndent()

    fun task(task: String, screen: ScreenState, maxNodes: Int = 60): String = """
        【用户任务】
        $task

        ${ScreenRenderer.render(screen, maxNodes)}

        请输出下一步动作（只输出一个 JSON 对象）。
    """.trimIndent()

    fun observation(result: ActionResult, screen: ScreenState, maxNodes: Int = 60): String {
        val status = if (result.ok) "成功" else "失败"
        val line = "上一步动作执行$status" + if (result.message.isNotBlank()) "：${result.message}" else ""
        return """
            $line

            ${ScreenRenderer.render(screen, maxNodes)}

            请输出下一步动作（只输出一个 JSON 对象）。
        """.trimIndent()
    }
}

object ScreenRenderer {

    fun render(screen: ScreenState, maxNodes: Int = 60): String {
        if (screen.isEmpty) {
            return "# 屏幕状态\n应用：${screen.appLabel}（${screen.packageName}）\n当前没有可读取的节点，可用 wait 等待或按 BACK 返回。"
        }
        val sb = StringBuilder()
        sb.append("# 屏幕状态\n")
        sb.append("应用：").append(screen.appLabel).append("（").append(screen.packageName).append("）")
        sb.append("  屏幕：").append(screen.width).append("x").append(screen.height)
        sb.append("  节点：").append(screen.nodes.size).append('\n')
        val shown = screen.nodes.take(maxNodes)
        for (node in shown) {
            sb.append('[').append(node.index).append("] ")
            sb.append(node.className.substringAfterLast('.'))
            appendField(sb, "文字", node.text)
            appendField(sb, "描述", node.contentDescription)
            appendField(sb, "提示", node.hint)
            sb.append(" 位置=").append(node.bounds)
            if (node.editable) sb.append(" 可输入")
            if (node.clickable) sb.append(" 可点击")
            if (node.longClickable) sb.append(" 可长按")
            if (node.scrollable) sb.append(" 可滚动")
            if (node.checkable) sb.append(" 选中=").append(node.checked == true)
            if (!node.enabled) sb.append(" 已禁用")
            sb.append('\n')
        }
        if (screen.nodes.size > shown.size) {
            sb.append("（其余 ").append(screen.nodes.size - shown.size).append(" 个节点已省略）\n")
        }
        return sb.toString().trimEnd()
    }

    private fun appendField(sb: StringBuilder, name: String, value: String) {
        if (value.isBlank()) return
        val singleLine = value.replace('\n', ' ').replace('\r', ' ').trim()
        val clipped = if (singleLine.length > 80) singleLine.substring(0, 80) + "…" else singleLine
        sb.append(' ').append(name).append("=\"").append(clipped).append('"')
    }

    /** 用于历史压缩：从一份渲染好的屏幕文本里提取一行摘要。 */
    fun summarize(text: String): String {
        val app = Regex("应用：(.+?)（").find(text)?.groupValues?.getOrNull(1)?.trim() ?: "未知应用"
        val nodes = Regex("节点：(\\d+)").find(text)?.groupValues?.getOrNull(1) ?: "0"
        val hints = listOf("文字=\"", "描述=\"").sumOf { marker ->
            Regex(Regex.escape(marker) + "([^\"]{1,24})").findAll(text).take(3).count()
        }
        val sample = Regex("\\[[0-9]+\\] \\w+ 文字=\"([^\"]+)\"").find(text)?.groupValues?.getOrNull(1) ?: ""
        return "应用=$app 节点=$nodes" + if (sample.isNotBlank()) " 首项=$sample" else ""
    }
}

/** 节点显示名（悬浮窗/日志用）。 */
fun UiNode.shortLabel(): String {
    val label = text.ifBlank { contentDescription }.ifBlank { hint }.ifBlank { className.substringAfterLast('.') }
    return label.take(20)
}
