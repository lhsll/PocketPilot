package dev.pocketpilot.core.parse

import dev.pocketpilot.core.json.Json
import dev.pocketpilot.core.json.JsonParseException
import dev.pocketpilot.core.json.JsonValue
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.KeyName
import dev.pocketpilot.core.model.ScrollDirection

/**
 * 把模型的自由文本回复解析成 [Action]。
 *
 * 兼容策略：
 *  - 允许 ```json fenced code block；
 *  - 允许 JSON 前后有解释性文字（截取第一个配平的 JSON 对象）；
 *  - action 名称大小写不敏感，并接受常见别名（click / input / press / launch_app / done ...）；
 *  - 数字字段允许是字符串（"540"）。
 */
object ActionParser {

    fun parse(reply: String): Action {
        val jsonText = extractJsonObject(reply)
            ?: return Action.Invalid(reply.take(300), "没有找到 JSON 对象，请只输出一个 JSON 对象")

        val root = try {
            Json.parse(jsonText)
        } catch (e: JsonParseException) {
            return Action.Invalid(jsonText.take(300), "JSON 解析失败：${e.message}")
        }
        val obj = root as? JsonValue.Obj
            ?: return Action.Invalid(jsonText.take(300), "JSON 顶层必须是对象")

        val actionName = obj.str("action")?.trim()?.lowercase()
            ?: return Action.Invalid(jsonText.take(300), "缺少 action 字段")

        return try {
            when (normalize(actionName)) {
                "tap" -> {
                    val x = obj.requireInt("x")
                    val y = obj.requireInt("y")
                    Action.Tap(x, y)
                }
                "tap_node" -> Action.TapNode(obj.requireInt("index"))
                "long_press" -> {
                    val x = obj.requireInt("x")
                    val y = obj.requireInt("y")
                    val duration = obj.int("duration_ms") ?: obj.int("duration") ?: 700
                    Action.LongPress(x, y, duration.coerceIn(200, 5000))
                }
                "swipe" -> {
                    val x1 = obj.requireInt("x1")
                    val y1 = obj.requireInt("y1")
                    val x2 = obj.requireInt("x2")
                    val y2 = obj.requireInt("y2")
                    val duration = obj.int("duration_ms") ?: obj.int("duration") ?: 300
                    Action.Swipe(x1, y1, x2, y2, duration.coerceIn(100, 3000))
                }
                "scroll" -> {
                    val dir = parseDirection(obj.str("direction") ?: "down")
                        ?: return Action.Invalid(jsonText.take(300), "scroll 的 direction 无效，应为 up/down/left/right")
                    Action.Scroll(dir, obj.int("index"))
                }
                "type" -> {
                    val text = obj.str("text")
                        ?: return Action.Invalid(jsonText.take(300), "type 缺少 text 字段")
                    val clear = obj.bool("clear") ?: true
                    Action.TypeText(text, obj.int("index"), clear)
                }
                "key" -> {
                    val name = parseKey(obj.str("name") ?: obj.str("key"))
                        ?: return Action.Invalid(jsonText.take(300), "key 的 name 无效，应为 BACK/HOME/RECENTS/NOTIFICATIONS/ENTER")
                    Action.Key(name)
                }
                "open_app" -> {
                    val app = obj.str("app") ?: obj.str("package") ?: obj.str("name")
                        ?: return Action.Invalid(jsonText.take(300), "open_app 缺少 app 字段")
                    Action.OpenApp(app)
                }
                "wait" -> {
                    val seconds = obj.double("seconds") ?: obj.double("duration") ?: 1.0
                    Action.Wait(seconds.coerceIn(0.1, 30.0))
                }
                "finish" -> {
                    val success = obj.bool("success") ?: true
                    val message = obj.str("message") ?: if (success) "任务完成" else "任务失败"
                    Action.Finish(success, message)
                }
                "ask_user" -> {
                    val question = obj.str("question") ?: obj.str("message")
                        ?: return Action.Invalid(jsonText.take(300), "ask_user 缺少 question 字段")
                    Action.AskUser(question)
                }
                else -> Action.Invalid(jsonText.take(300), "未知的 action：$actionName")
            }
        } catch (e: IllegalArgumentException) {
            Action.Invalid(jsonText.take(300), e.message ?: "参数不完整")
        }
    }

    private fun normalize(name: String): String = when (name) {
        "click", "tap_xy" -> "tap"
        "click_node", "tap_by_index" -> "tap_node"
        "longpress", "long_click" -> "long_press"
        "input", "input_text", "text", "type_text" -> "type"
        "press", "key_press", "press_key" -> "key"
        "open", "launch", "launch_app", "start_app" -> "open_app"
        "sleep" -> "wait"
        "done", "finish_task", "task_done" -> "finish"
        "ask", "need_user" -> "ask_user"
        else -> name
    }

    private fun parseDirection(raw: String?): ScrollDirection? = when (raw?.trim()?.lowercase()) {
        "up", "向上", "上" -> ScrollDirection.UP
        "down", "向下", "下" -> ScrollDirection.DOWN
        "left", "向左", "左" -> ScrollDirection.LEFT
        "right", "向右", "右" -> ScrollDirection.RIGHT
        else -> null
    }

    private fun parseKey(raw: String?): KeyName? = when (raw?.trim()?.uppercase()) {
        "BACK", "返回" -> KeyName.BACK
        "HOME", "主页", "桌面" -> KeyName.HOME
        "RECENTS", "最近任务", "多任务" -> KeyName.RECENTS
        "NOTIFICATIONS", "通知栏", "通知" -> KeyName.NOTIFICATIONS
        "ENTER", "回车", "确认" -> KeyName.ENTER
        else -> null
    }

    /**
     * 截取文本中第一个配平的 JSON 对象（正确处理字符串里的花括号与转义）。
     * 例：`好的，下一步：{"action":"tap","x":1,"y":2} 请执行` -> `{"action":"tap","x":1,"y":2}`
     */
    fun extractJsonObject(text: String): String? {
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> if (depth > 0) inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun JsonValue.Obj.requireInt(key: String): Int =
        int(key) ?: throw IllegalArgumentException("缺少整数字段 $key")

    private fun JsonValue.Obj.requireDouble(key: String): Double =
        double(key) ?: throw IllegalArgumentException("缺少数字字段 $key")
}
