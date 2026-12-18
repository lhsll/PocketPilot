package dev.pocketpilot.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.KeyName
import dev.pocketpilot.core.model.RectI
import dev.pocketpilot.core.model.ScreenState
import dev.pocketpilot.core.model.ScrollDirection
import dev.pocketpilot.core.model.UiNode

/**
 * 无障碍服务：PocketPilot 的“眼睛和手”。
 *
 *  - 眼睛：把当前窗口的无障碍节点树压缩成一份带编号的屏幕清单（ScreenState）。
 *  - 手  ：用 dispatchGesture 点击/滑动/长按，用 ACTION_SET_TEXT 输入，用 performGlobalAction 返回/回桌面。
 *
 * 所有对节点树的操作都在主线程完成（见 AndroidDeviceController 的线程切换）。
 */
class AgentAccessibilityService : AccessibilityService() {

    private val nodeCache = LinkedHashMap<Int, AccessibilityNodeInfo>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        nodeCache.clear()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 观察

    fun snapshot(): ScreenState {
        val root = rootInActiveWindow
            ?: return ScreenState("unknown", "未知界面", 0, 0, emptyList())

        val windowBounds = Rect().also { root.getBoundsInScreen(it) }
        val width = windowBounds.width().takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = windowBounds.height().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val pkg = root.packageName?.toString() ?: "unknown"

        val nodes = ArrayList<UiNode>(64)
        nodeCache.clear()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600 && nodes.size < 90) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val editable = isTextInput(node)
                val scrollable = node.isScrollable
                val clickable = node.isClickable
                val longClickable = node.isLongClickable
                val interesting = text.isNotEmpty() || desc.isNotEmpty() || editable || clickable || scrollable || longClickable
                if (interesting) {
                    val bounds = Rect().also { node.getBoundsInScreen(it) }
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        val index = nodes.size
                        nodes += UiNode(
                            index = index,
                            className = node.className?.toString() ?: "View",
                            text = text,
                            contentDescription = desc,
                            hint = hintOf(node),
                            bounds = RectI(bounds.left, bounds.top, bounds.right, bounds.bottom),
                            clickable = clickable,
                            longClickable = longClickable,
                            editable = editable,
                            scrollable = scrollable,
                            checkable = node.isCheckable,
                            checked = if (node.isCheckable) node.isChecked else null,
                            selected = node.isSelected,
                            enabled = node.isEnabled,
                        )
                        nodeCache[index] = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return ScreenState(pkg, appLabel(pkg), width, height, nodes)
    }

    private fun isTextInput(node: AccessibilityNodeInfo): Boolean {
        val className = node.className?.toString().orEmpty()
        return node.isEditable || className.contains("EditText") || className.contains("AutoCompleteTextView")
    }

    private fun hintOf(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString().orEmpty() else ""

    private fun appLabel(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg
    }

    // ---------------------------------------------------------------- 动作

    fun perform(action: Action): ActionResult = when (action) {
        is Action.Tap -> tap(action.x, action.y)
        is Action.TapNode -> tapNode(action.index)
        is Action.LongPress -> longPress(action.x, action.y, action.durationMs)
        is Action.Swipe -> swipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)
        is Action.Scroll -> scroll(action.direction, action.index)
        is Action.TypeText -> typeText(action.text, action.index, action.clear)
        is Action.Key -> pressKey(action.name)
        is Action.OpenApp -> openApp(action.app)
        is Action.Wait -> ActionResult.ok("等待 ${action.seconds} 秒")
        is Action.Finish -> ActionResult.ok("任务结束：${action.message}")
        is Action.AskUser -> ActionResult.ok("需要用户介入")
        is Action.Invalid -> ActionResult.fail(action.reason)
    }

    private fun tapNode(index: Int): ActionResult {
        val node = nodeCache[index] ?: return ActionResult.fail("节点 [$index] 已失效，请重新观察屏幕")
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            val label = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
            return ActionResult.ok("点击节点 [$index] $label")
        }
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return ActionResult.fail("节点 [$index] 没有可点击区域")
        }
        return tap(bounds.centerX(), bounds.centerY())
    }

    private fun tap(x: Int, y: Int): ActionResult {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatchStroke(path, 0L, 80L, "点击 ($x, $y)")
    }

    private fun longPress(x: Int, y: Int, durationMs: Int): ActionResult {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatchStroke(path, 0L, durationMs.toLong(), "长按 ($x, $y)")
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): ActionResult {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return dispatchStroke(path, 0L, durationMs.toLong(), "滑动 ($x1, $y1) -> ($x2, $y2)")
    }

    private fun dispatchStroke(path: Path, startTime: Long, duration: Long, label: String): ActionResult {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, startTime, duration))
            .build()
        val accepted = dispatchGesture(gesture, null, null)
        return if (accepted) ActionResult.ok(label) else ActionResult.fail("系统拒绝执行手势：$label")
    }

    private fun scroll(direction: ScrollDirection, index: Int?): ActionResult {
        val target = index?.let { nodeCache[it] }
            ?: findScrollable(rootInActiveWindow)
        if (target != null) {
            val action = when (direction) {
                ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ScrollDirection.UP, ScrollDirection.LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (target.performAction(action)) {
                return ActionResult.ok("滚动 ${direction.name.lowercase()}")
            }
        }
        val (x1, y1, x2, y2) = when (direction) {
            ScrollDirection.DOWN -> intArrayOf(540, 1800, 540, 800)
            ScrollDirection.UP -> intArrayOf(540, 800, 540, 1800)
            ScrollDirection.RIGHT -> intArrayOf(200, 1200, 900, 1200)
            ScrollDirection.LEFT -> intArrayOf(900, 1200, 200, 1200)
        }
        return swipe(x1, y1, x2, y2, 320)
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findScrollable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun typeText(text: String, index: Int?, clear: Boolean): ActionResult {
        val node = index?.let { nodeCache[it] } ?: findFocusedInput(rootInActiveWindow)
        if (node == null) return ActionResult.fail("没有找到可输入的输入框")
        if (!node.isEditable) return ActionResult.fail("目标节点不是输入框")

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (clear) {
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            ActionResult.ok("输入了 ${text.length} 个字符")
        } else {
            ActionResult.fail("输入框拒绝写入文本")
        }
    }

    private fun findFocusedInput(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val found = findFocusedInput(node.getChild(i))
            if (found != null) return found
        }
        return findEditable(node)
    }

    private fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (isTextInput(node)) return node
        for (i in 0 until node.childCount) {
            val found = findEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun pressKey(name: KeyName): ActionResult = when (name) {
        KeyName.BACK -> globalAction(AccessibilityService.GLOBAL_ACTION_BACK, "返回")
        KeyName.HOME -> globalAction(AccessibilityService.GLOBAL_ACTION_HOME, "回到桌面")
        KeyName.RECENTS -> globalAction(AccessibilityService.GLOBAL_ACTION_RECENTS, "打开最近任务")
        KeyName.NOTIFICATIONS -> globalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "下拉通知栏")
        KeyName.ENTER -> {
            val node = findFocusedInput(rootInActiveWindow)
            val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityNodeInfo.ACTION_IME_ENTER else -1
            if (node != null && action != -1 && node.performAction(action)) {
                ActionResult.ok("按下回车")
            } else {
                ActionResult.fail("当前界面不支持回车键")
            }
        }
    }

    private fun globalAction(action: Int, label: String): ActionResult =
        if (performGlobalAction(action)) ActionResult.ok(label) else ActionResult.fail("系统拒绝执行：$label")

    private fun openApp(app: String): ActionResult {
        val target = app.trim()
        if (target.isEmpty()) return ActionResult.fail("应用名为空")

        var pkg: String? = null
        if (target.contains('.')) {
            pkg = if (packageManager.getLaunchIntentForPackage(target) != null) target else null
        } else {
            val apps = packageManager.getInstalledApplications(0)
            val match = apps.firstOrNull {
                packageManager.getApplicationLabel(it).toString().equals(target, ignoreCase = true)
            } ?: apps.firstOrNull {
                packageManager.getApplicationLabel(it).toString().contains(target, ignoreCase = true)
            }
            pkg = match?.packageName
        }
        if (pkg == null) return ActionResult.fail("没有找到应用「$target」")

        val intent = packageManager.getLaunchIntentForPackage(pkg)
            ?: return ActionResult.fail("应用「$target」没有启动入口")
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(intent)
            ActionResult.ok("已打开「$target」")
        } catch (e: Exception) {
            ActionResult.fail("打开「$target」失败：${e.message}")
        }
    }

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        fun isReady(): Boolean = instance != null
    }
}
