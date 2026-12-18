package dev.pocketpilot.core.loop

import dev.pocketpilot.core.model.ChatMessage
import dev.pocketpilot.core.model.Role
import dev.pocketpilot.core.prompt.ScreenRenderer

/**
 * 历史压缩：保留最近 N 个完整屏幕快照，把更早的观测折叠成一行摘要。
 *
 * 手机屏幕的节点清单通常 2~6KB/步，20 步就是 100KB+，很容易撞上下文上限，
 * 所以每走几步必须主动压缩历史。
 */
object HistoryCompactor {

    private const val OBSERVATION_MARK = "# 屏幕状态"

    fun compact(messages: MutableList<ChatMessage>, keepRecent: Int): Int {
        if (keepRecent < 0) return 0
        val observationIndices = messages.withIndex()
            .filter { it.value.role == Role.USER && it.value.content.contains(OBSERVATION_MARK) }
            .map { it.index }
        if (observationIndices.size <= keepRecent + 1) return 0

        var compacted = 0
        val compactTargets = observationIndices.drop(1).dropLast(keepRecent)
        for (index in compactTargets) {
            val content = messages[index].content
            if (content.startsWith("[历史画面]")) continue
            messages[index] = ChatMessage.user("[历史画面] ${ScreenRenderer.summarize(content)}（已压缩）")
            compacted++
        }
        return compacted
    }
}
