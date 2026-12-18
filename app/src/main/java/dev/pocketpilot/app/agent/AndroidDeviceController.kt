package dev.pocketpilot.app.agent

import android.os.Handler
import android.os.Looper
import dev.pocketpilot.app.service.AgentAccessibilityService
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.ActionResult
import dev.pocketpilot.core.model.DeviceController
import dev.pocketpilot.core.model.ScreenState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 把 core 的 [DeviceController] 抽象接到无障碍服务上。
 *
 * Agent 循环跑在后台线程，而无障碍节点树只能在主线程访问，
 * 这里用一个 CountDownLatch 做线程切换（每个动作一次，开销可接受）。
 */
class AndroidDeviceController(
    private val service: AgentAccessibilityService,
) : DeviceController {

    private val main = Handler(Looper.getMainLooper())

    override fun observe(): ScreenState = runOnMain { service.snapshot() }

    override fun execute(action: Action): ActionResult {
        if (action is Action.Wait) return ActionResult.ok("等待 ${action.seconds} 秒")
        return runOnMain { service.perform(action) }
    }

    private fun <T> runOnMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()

        val latch = CountDownLatch(1)
        var value: T? = null
        var error: Throwable? = null
        main.post {
            try {
                value = block()
            } catch (t: Throwable) {
                error = t
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(15, TimeUnit.SECONDS)) {
            throw IllegalStateException("无障碍服务响应超时")
        }
        error?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }
}
