package dev.pocketpilot.core.sim

import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.DeviceController
import dev.pocketpilot.core.model.KeyName
import dev.pocketpilot.core.model.RectI
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.model.ScrollDirection
import dev.pocketpilot.core.model.UiNode

/**
 * 一台“假手机”：用来在 JVM 上跑通 观察 -> 决策 -> 执行 -> 再观察 的整条链路（单测 + CLI 演示）。
 *
 * 场景：桌面 -> 设置 -> WLAN -> 打开开关 -> 选择 Home-5G -> 输入密码 -> 连接成功。
 */
class SimulatedDevice : DeviceController {

    enum class Screen { HOME, SETTINGS, WLAN_LIST, WLAN_PASSWORD, WLAN_CONNECTED, MESSAGES }

    var screen: Screen = Screen.HOME
        private set
    var wlanEnabled: Boolean = false
        private set
    var password: String = ""
        private set
    var connectedSsid: String? = null
        private set
    var searchQuery: String = ""
        private set
    val events = mutableListOf<String>()

    private val backStack = ArrayDeque<Screen>()

    private fun go(target: Screen, pushCurrent: Boolean = true) {
        if (pushCurrent) backStack.addLast(screen)
        screen = target
    }

    override fun observe(): ScreenState = when (screen) {
        Screen.HOME -> state("com.pocketpilot.launcher", "桌面", listOf(
            node(0, "TextView", text = "设置", bounds = RectI(80, 300, 320, 620), clickable = true),
            node(1, "TextView", text = "信息", bounds = RectI(400, 300, 640, 620), clickable = true),
            node(2, "TextView", text = "浏览器", bounds = RectI(720, 300, 960, 620), clickable = true),
        ))

        Screen.SETTINGS -> state("com.android.settings", "设置", listOf(
            node(0, "EditText", hint = "搜索设置", bounds = RectI(60, 200, 1020, 300), textEntry = true),
            node(1, "TextView", text = "WLAN", bounds = RectI(40, 380, 1040, 480), clickable = true),
            node(2, "TextView", text = "蓝牙", bounds = RectI(40, 480, 1040, 580), clickable = true),
            node(3, "TextView", text = "显示", bounds = RectI(40, 580, 1040, 680), clickable = true),
            node(4, "TextView", text = "关于手机", bounds = RectI(40, 680, 1040, 780), clickable = true),
        ))

        Screen.WLAN_LIST -> state("com.android.settings", "设置", buildList {
            add(node(0, "Switch", text = "WLAN", bounds = RectI(40, 200, 1040, 300),
                clickable = true, checkable = true, checked = wlanEnabled))
            if (wlanEnabled) {
                add(node(1, "TextView", text = "Home-5G", bounds = RectI(40, 340, 1040, 440), clickable = true))
                add(node(2, "TextView", text = "Home-2.4G", bounds = RectI(40, 440, 1040, 540), clickable = true))
                add(node(3, "Button", text = "添加网络", bounds = RectI(60, 940, 1020, 1040), clickable = true))
            }
        })

        Screen.WLAN_PASSWORD -> state("com.android.settings", "设置", listOf(
            node(0, "EditText", hint = "输入密码", text = password, bounds = RectI(60, 300, 1020, 400), textEntry = true),
            node(1, "Button", text = "连接", bounds = RectI(60, 440, 1020, 540), clickable = true),
            node(2, "Button", text = "取消", bounds = RectI(60, 560, 1020, 660), clickable = true),
        ))

        Screen.WLAN_CONNECTED -> state("com.android.settings", "设置", listOf(
            node(0, "TextView", text = "已连接 ${connectedSsid ?: "Home-5G"}", bounds = RectI(40, 340, 1040, 440), enabled = false),
            node(1, "Button", text = "断开连接", bounds = RectI(60, 940, 1020, 1040), clickable = true),
        ))

        Screen.MESSAGES -> state("com.android.messages", "信息", listOf(
            node(0, "TextView", text = "收件箱是空的", bounds = RectI(40, 300, 1040, 400)),
        ))
    }

    override fun execute(action: Action): ActionResult {
        val result = when (action) {
            is Action.OpenApp -> openApp(action.app)
            is Action.TapNode -> tapNode(action.index)
            is Action.Tap -> tapAt(action.x, action.y)
            is Action.LongPress -> ActionResult.ok("长按 (${action.x}, ${action.y})")
            is Action.Swipe -> ActionResult.ok("从 (${action.x1}, ${action.y1}) 滑到 (${action.x2}, ${action.y2})")
            is Action.Scroll -> scroll(action.direction, action.index)
            is Action.TypeText -> typeText(action.text, action.index)
            is Action.Key -> key(action.name)
            is Action.Wait -> ActionResult.ok("等待 ${action.seconds} 秒")
            is Action.Finish, is Action.AskUser -> ActionResult.ok("")
            is Action.Invalid -> ActionResult.fail("无效动作")
        }
        events += (if (result.ok) "OK " else "FAIL ") + action.javaClass.simpleName + " -> " + result.message
        return result
    }

    private fun openApp(app: String): ActionResult = when {
        app.contains("设置") || app == "com.android.settings" -> {
            go(Screen.SETTINGS)
            ActionResult.ok("已打开 设置")
        }
        app.contains("信息") || app == "com.android.messages" -> {
            go(Screen.MESSAGES)
            ActionResult.ok("已打开 信息")
        }
        else -> ActionResult.fail("未找到应用：$app")
    }

    private fun tapNode(index: Int): ActionResult {
        val current = observe()
        val node = current.nodeAt(index) ?: return ActionResult.fail("节点 $index 不存在")
        if (!node.clickable && !node.editable) {
            return ActionResult.fail("节点 $index「${node.text.ifBlank { node.hint }}」不可点击")
        }
        return when (screen) {
            Screen.HOME -> when (index) {
                0 -> { go(Screen.SETTINGS); ActionResult.ok("点击 [0] 设置") }
                1 -> { go(Screen.MESSAGES); ActionResult.ok("点击 [1] 信息") }
                else -> ActionResult.fail("浏览器未安装")
            }

            Screen.SETTINGS -> when (index) {
                0 -> ActionResult.ok("搜索框 [0] 获得焦点")
                1 -> { go(Screen.WLAN_LIST); ActionResult.ok("点击 [1] WLAN") }
                else -> ActionResult.fail("「${node.text}」在演示环境中不可用")
            }

            Screen.WLAN_LIST -> when (index) {
                0 -> {
                    wlanEnabled = !wlanEnabled
                    ActionResult.ok(if (wlanEnabled) "已打开 WLAN 开关" else "已关闭 WLAN 开关")
                }
                1 -> { password = ""; go(Screen.WLAN_PASSWORD); ActionResult.ok("点击 [1] Home-5G，弹出密码输入框") }
                2 -> ActionResult.fail("Home-2.4G 信号弱，无法连接")
                else -> ActionResult.fail("此演示环境不支持添加网络")
            }

            Screen.WLAN_PASSWORD -> when (index) {
                0 -> ActionResult.ok("密码输入框 [0] 获得焦点")
                1 -> if (password.isBlank()) {
                    ActionResult.fail("密码为空，无法连接")
                } else {
                    connectedSsid = "Home-5G"
                    go(Screen.WLAN_CONNECTED)
                    ActionResult.ok("已连接 Home-5G")
                }
                2 -> { go(Screen.WLAN_LIST, pushCurrent = false); ActionResult.ok("已取消") }
                else -> ActionResult.fail("未知按钮")
            }

            Screen.WLAN_CONNECTED -> if (index == 1) {
                connectedSsid = null
                go(Screen.WLAN_LIST, pushCurrent = false)
                ActionResult.ok("已断开连接")
            } else {
                ActionResult.fail("该节点不可点击")
            }

            Screen.MESSAGES -> ActionResult.fail("该节点不可点击")
        }
    }

    private fun tapAt(x: Int, y: Int): ActionResult {
        val hit = observe().nodes.firstOrNull { node ->
            (node.clickable || node.editable) && x in node.bounds.left..node.bounds.right && y in node.bounds.top..node.bounds.bottom
        } ?: return ActionResult.fail("($x, $y) 处没有可点击的控件")
        return tapNode(hit.index)
    }

    private fun scroll(direction: ScrollDirection, index: Int?): ActionResult = when (screen) {
        Screen.WLAN_PASSWORD, Screen.SETTINGS -> ActionResult.fail("当前页面不可滚动")
        else -> ActionResult.ok("在 ${index?.let { "节点 [$it]" } ?: "屏幕"} 上执行 ${direction.name.lowercase()} 滚动")
    }

    private fun typeText(text: String, index: Int?): ActionResult = when (screen) {
        Screen.WLAN_PASSWORD -> if (index == null || index == 0) {
            password = text
            ActionResult.ok("已输入密码（${text.length} 个字符）")
        } else {
            ActionResult.fail("节点 [${index}] 不是输入框")
        }
        Screen.SETTINGS -> if (index == null || index == 0) {
            searchQuery = text
            ActionResult.ok("已输入搜索词：$text")
        } else {
            ActionResult.fail("节点 [${index}] 不是输入框")
        }
        else -> ActionResult.fail("当前屏幕没有可输入的输入框")
    }

    private fun key(name: KeyName): ActionResult = when (name) {
        KeyName.HOME -> {
            backStack.clear()
            screen = Screen.HOME
            ActionResult.ok("回到桌面")
        }
        KeyName.BACK -> {
            if (backStack.isNotEmpty()) {
                screen = backStack.removeLast()
                ActionResult.ok("返回上一页")
            } else {
                ActionResult.ok("已经在最外层页面")
            }
        }
        KeyName.RECENTS -> ActionResult.ok("最近任务已展开（演示）")
        KeyName.NOTIFICATIONS -> ActionResult.ok("通知栏已下拉（演示）")
        KeyName.ENTER -> ActionResult.ok("回车（演示）")
    }

    private fun state(pkg: String, label: String, nodes: List<UiNode>) =
        ScreenState(packageName = pkg, appLabel = label, width = 1080, height = 2400, nodes = nodes)

    private fun node(
        index: Int,
        className: String,
        text: String = "",
        hint: String = "",
        bounds: RectI,
        clickable: Boolean = false,
        textEntry: Boolean = false,
        checkable: Boolean = false,
        checked: Boolean? = null,
        enabled: Boolean = true,
    ) = UiNode(
        index = index,
        className = className,
        text = text,
        hint = hint,
        bounds = bounds,
        clickable = clickable,
        editable = textEntry,
        checkable = checkable,
        checked = checked,
        enabled = enabled,
    )
}
