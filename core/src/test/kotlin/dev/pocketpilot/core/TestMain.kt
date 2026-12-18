package dev.pocketpilot.core

import dev.pocketpilot.core.json.Json
import dev.pocketpilot.core.json.JsonParseException
import dev.pocketpilot.core.json.JsonValue
import dev.pocketpilot.core.llm.LlmClient
import dev.pocketpilot.core.llm.OpenAiCompatClient
import dev.pocketpilot.core.loop.AgentLoop
import dev.pocketpilot.core.loop.HistoryCompactor
import dev.pocketpilot.core.model.Action
import dev.pocketpilot.core.model.AgentConfig
import dev.pocketpilot.core.model.ChatMessage
import dev.pocketpilot.core.model.Role
import dev.pocketpilot.core.model.RunResult
import dev.pocketpilot.core.model.ScrollDirection
import dev.pocketpilot.core.parse.ActionParser
import dev.pocketpilot.core.prompt.Prompts
import dev.pocketpilot.core.prompt.ScreenRenderer
import dev.pocketpilot.core.sim.SimulatedDevice
import kotlin.system.exitProcess

private var passed = 0
private var failed = 0

private fun case(name: String, body: () -> Unit) {
    try {
        body()
        passed++
        println("  [PASS] $name")
    } catch (e: AssertionError) {
        failed++
        println("  [FAIL] $name -> ${e.message}")
    } catch (e: Throwable) {
        failed++
        println("  [FAIL] $name -> ${e.javaClass.simpleName}: ${e.message}")
    }
}

private fun suite(name: String, body: () -> Unit) {
    println("\n$name")
    body()
}

private fun expect(actual: Any?, expected: Any?, hint: String = "") {
    if (actual != expected) throw AssertionError("expected=$expected actual=$actual ${hint}".trim())
}

private fun expectTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError(message)
}

private fun expectContains(text: String, part: String) {
    if (!text.contains(part)) throw AssertionError("missing substring: $part")
}

class ScriptedLlm(private val replies: List<String>) : LlmClient {
    var calls = 0
        private set
    val history = mutableListOf<List<ChatMessage>>()

    override fun complete(messages: List<ChatMessage>): String {
        history += messages.toList()
        val reply = replies.getOrNull(calls) ?: throw IllegalStateException("script exhausted")
        calls++
        return reply
    }
}

private const val TAP_WLAN = """{"action":"tap_node","index":1}"""

fun main() {
    println("PocketPilot core test suite")
    println("kotlin runtime: ${KotlinVersion.CURRENT}")

    suite("json") {
        case("parse object / array / scalars") {
            val v = Json.parse("""{"a":1,"b":[true,null,"x"],"c":{"d":2.5}}""")
            expect(v.int("a"), 1)
            val arr = (v.opt("b") as JsonValue.Arr).items
            expect(arr.size, 3)
            expect((arr[0] as JsonValue.Bool).value, true)
            expect((arr[1] as JsonValue.Null) === JsonValue.Null, true)
            expect((arr[2] as JsonValue.Str).value, "x")
            expect((v.opt("c") as JsonValue.Obj).double("d"), 2.5)
        }
        case("escapes and unicode") {
            val v = Json.parse("""{"t":"line\nquote\"slash\\ u\u4e2d"}""")
            expect(v.str("t"), "line\nquote\"slash\\ u中")
        }
        case("trailing garbage rejected") {
            var thrown = false
            try {
                Json.parse("""{"a":1} x""")
            } catch (e: JsonParseException) {
                thrown = true
            }
            expectTrue(thrown, "should reject trailing text")
        }
        case("stringify round trip") {
            val source = """{"action":"tap_node","index":3,"note":"保留 \"引号\" 与\n换行"}"""
            val round = Json.stringify(Json.parse(source))
            expect(round, source)
        }
    }

    suite("action parser") {
        case("plain tap") {
            val a = ActionParser.parse("""{"action":"tap","x":540,"y":1200}""")
            expect(a, Action.Tap(540, 1200))
        }
        case("fenced json with prose") {
            val reply = "好的，下一步执行：\n```json\n{\"action\":\"tap_node\",\"index\":6}\n```\n请执行"
            expect(ActionParser.parse(reply), Action.TapNode(6))
        }
        case("string numbers accepted") {
            expect(ActionParser.parse("""{"action":"tap_node","index":"7"}"""), Action.TapNode(7))
            expect(ActionParser.parse("""{"action":"tap","x":"12","y":"34"}"""), Action.Tap(12, 34))
        }
        case("aliases") {
            expect(ActionParser.parse("""{"action":"click","x":1,"y":2}"""), Action.Tap(1, 2))
            expect(ActionParser.parse("""{"action":"input","text":"hi","index":0}"""), Action.TypeText("hi", 0))
            expect(ActionParser.parse("""{"action":"launch_app","app":"设置"}"""), Action.OpenApp("设置"))
            expect(ActionParser.parse("""{"action":"done","message":"ok"}"""), Action.Finish(true, "ok"))
        }
        case("missing field reports chinese reason") {
            val a = ActionParser.parse("""{"action":"tap","y":2}""")
            expectTrue(a is Action.Invalid, "should be invalid")
            expectContains((a as Action.Invalid).reason, "x")
        }
        case("unknown action") {
            val a = ActionParser.parse("""{"action":"teleport"}""")
            expectTrue(a is Action.Invalid, "should be invalid")
            expectContains((a as Action.Invalid).reason, "teleport")
        }
        case("no json at all") {
            expectTrue(ActionParser.parse("我需要更多信息") is Action.Invalid, "should be invalid")
        }
        case("braces inside strings") {
            val reply = """前言 {"action":"type","text":"{a}","index":0} 尾巴"""
            expect(ActionParser.parse(reply), Action.TypeText("{a}", 0))
        }
        case("scroll direction") {
            expect(ActionParser.parse("""{"action":"scroll","direction":"up","index":2}"""), Action.Scroll(ScrollDirection.UP, 2))
            expectTrue(ActionParser.parse("""{"action":"scroll","direction":"diagonal"}""") is Action.Invalid, "bad direction")
        }
        case("ask user") {
            expect(ActionParser.parse("""{"action":"ask_user","question":"请登录"}"""), Action.AskUser("请登录"))
        }
    }

    suite("prompt renderer") {
        case("renders app and nodes") {
            val screen = SimulatedDevice().observe()
            val text = ScreenRenderer.render(screen)
            expectContains(text, "应用：桌面")
            expectContains(text, "[0] TextView")
            expectContains(text, "可点击")
        }
        case("summary keeps app and node count") {
            val text = ScreenRenderer.render(SimulatedDevice().observe())
            val summary = ScreenRenderer.summarize(text)
            expectContains(summary, "应用=桌面")
            expectContains(summary, "节点=3")
        }
        case("system prompt has all actions") {
            val prompt = Prompts.system()
            for (name in listOf("tap_node", "swipe", "type", "open_app", "ask_user", "finish")) {
                expectContains(prompt, name)
            }
        }
    }

    suite("history compactor") {
        case("keeps recent observations, folds old ones") {
            val messages = mutableListOf(ChatMessage.system("sys"), ChatMessage.user("任务\n# 屏幕状态\n应用：A（a）"))
            repeat(5) { index ->
                messages += ChatMessage.assistant("""{"action":"tap","x":$index,"y":0}""")
                messages += ChatMessage.user("# 屏幕状态\n应用：页面$index（pkg）\n节点：${index + 1}")
            }
            val compacted = HistoryCompactor.compact(messages, keepRecent = 2)
            expect(compacted, 3)
            expectTrue(messages[1].content.startsWith("任务"), "task message must stay intact")
            expectTrue(messages.last().content.contains("# 屏幕状态"), "last observation stays full")
            expectTrue(messages.any { it.content.startsWith("[历史画面]") }, "has folded summary")
        }
        case("no-op when few observations") {
            val messages = mutableListOf(ChatMessage.system("sys"), ChatMessage.user("# 屏幕状态\n应用：A"))
            expect(HistoryCompactor.compact(messages, 3), 0)
        }
    }

    suite("agent loop") {
        case("wifi flow completes") {
            val device = SimulatedDevice()
            val llm = ScriptedLlm(listOf(
                """{"action":"open_app","app":"设置"}""",
                TAP_WLAN,
                """{"action":"tap_node","index":0}""",
                TAP_WLAN,
                """{"action":"type","text":"pocketpilot-demo","index":0}""",
                TAP_WLAN,
                """{"action":"finish","success":true,"message":"已连接 Home-5G"}""",
            ))
            val loop = AgentLoop(llm, device, AgentConfig(maxSteps = 12, actionSettleMs = 0, historyKeepRecent = 2))
            val result = loop.run("打开设置并连接 Wi-Fi Home-5G")
            expectTrue(result is RunResult.Finished, "should finish, got $result")
            result as RunResult.Finished
            expect(result.success, true)
            expect(result.steps, 7)
            expect(device.connectedSsid, "Home-5G")
            expect(device.password, "pocketpilot-demo")
            expect(device.events.size, 6)
        }
        case("invalid json is fed back and recovered") {
            val device = SimulatedDevice()
            val llm = ScriptedLlm(listOf(
                "抱歉，我需要先看一下屏幕",
                """{"action":"finish","success":true,"message":"已知晓"}""",
            ))
            val loop = AgentLoop(llm, device, AgentConfig(maxSteps = 4, actionSettleMs = 0))
            val result = loop.run("测试解析自愈")
            expectTrue(result is RunResult.Finished, "should finish, got $result")
            val secondCallMessages = llm.history[1]
            expectTrue(secondCallMessages.any { it.role == Role.USER && it.content.contains("无法解析") }, "error note fed back")
        }
        case("max steps guard") {
            val device = SimulatedDevice()
            val llm = ScriptedLlm(List(10) { """{"action":"tap_node","index":0}""" })
            val result = AgentLoop(llm, device, AgentConfig(maxSteps = 3, actionSettleMs = 0)).run("循环")
            expectTrue(result is RunResult.Stopped, "should stop, got $result")
            expectContains((result as RunResult.Stopped).reason, "最大步数")
            expect(result.steps, 3)
        }
        case("ask user stops the run") {
            val llm = ScriptedLlm(listOf("""{"action":"ask_user","question":"请手动完成登录"}"""))
            val result = AgentLoop(llm, SimulatedDevice(), AgentConfig(actionSettleMs = 0)).run("登录")
            expectTrue(result is RunResult.NeedsUser, "should need user, got $result")
            expect((result as RunResult.NeedsUser).question, "请手动完成登录")
        }
        case("llm failure surfaces as stopped") {
            val failing = object : LlmClient {
                override fun complete(messages: List<ChatMessage>): String = throw IllegalStateException("boom")
            }
            val result = AgentLoop(failing, SimulatedDevice(), AgentConfig(actionSettleMs = 0)).run("x")
            expectTrue(result is RunResult.Stopped, "should stop")
            expectContains((result as RunResult.Stopped).reason, "boom")
        }
        case("stop flag honoured") {
            val llm = ScriptedLlm(List(5) { """{"action":"wait","seconds":0.1}""" })
            var calls = 0
            val result = AgentLoop(llm, SimulatedDevice(), AgentConfig(actionSettleMs = 0), shouldStop = { calls++ > 0 }).run("x")
            expectTrue(result is RunResult.Stopped, "should stop")
        }
    }

    suite("llm client") {
        case("normalize base url") {
            expect(OpenAiCompatClient.normalizeBaseUrl("api.deepseek.com"), "https://api.deepseek.com/v1")
            expect(OpenAiCompatClient.normalizeBaseUrl("https://x.com/v1/"), "https://x.com/v1")
            expect(OpenAiCompatClient.normalizeBaseUrl("http://192.168.1.2:8000/v1"), "http://192.168.1.2:8000/v1")
            expect(OpenAiCompatClient.normalizeBaseUrl("http://127.0.0.1:3425"), "http://127.0.0.1:3425/v1")
        }
        case("parse string content") {
            val body = """{"id":"1","choices":[{"index":0,"message":{"role":"assistant","content":"{\"action\":\"finish\"}"}}]}"""
            expect(OpenAiCompatClient.parseContent(body), """{"action":"finish"}""")
        }
        case("parse array content") {
            val body = """{"choices":[{"message":{"content":[{"type":"text","text":"hello "},{"type":"text","text":"world"}]}}]}"""
            expect(OpenAiCompatClient.parseContent(body), "hello world")
        }
        case("request body shape") {
            val client = OpenAiCompatClient(dev.pocketpilot.core.llm.LlmOptions("https://a.b/v1", "k", "deepseek-chat"))
            val body = client.buildRequestBody(listOf(ChatMessage.system("s"), ChatMessage.user("u")))
            val root = Json.parse(body) as JsonValue.Obj
            expect(root.str("model"), "deepseek-chat")
            expect(root.bool("stream"), false)
            val messages = (root.opt("messages") as JsonValue.Arr).items
            expect(messages.size, 2)
            expect((messages[0] as JsonValue.Obj).str("role"), "system")
        }
    }

    println("\n========================================")
    println("TOTAL: ${passed + failed}   PASSED: $passed   FAILED: $failed")
    if (failed > 0) exitProcess(1)
}
