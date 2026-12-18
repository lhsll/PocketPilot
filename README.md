# PocketPilot

Android 上的 GUI Agent：用无障碍服务读屏，让大模型一步一步操作手机。

这是我在折腾手机自动化时写的一个实验项目。目标很简单：不 root、不接 ADB，只靠一个无障碍权限，让模型能完成「打开设置 → 连接 Wi-Fi」这种只有界面、没有 API 的操作。

## 目前能做的

- 读屏：AccessibilityService 遍历节点树，压成带编号的控件清单（文字、位置、可点/可输入/可滚动）
- 决策：接任意 OpenAI 兼容接口，模型每步只输出一个 JSON 动作
- 执行：点击、长按、滑动、滚动、输入文本、返回键、打开应用
- 循环：观察 → 决策 → 执行 → 再观察，默认最多 20 步，可以中途停止
- 容错：JSON 解析失败会把错误回给模型；节点编号过期提示重新观察；429/5xx 退避重试
- 历史压缩：只保留最近 3 屏完整清单，更早的折成一行摘要
- 悬浮球：显示当前在做什么，长按停止

## 目录

```
app/        无障碍服务、悬浮球、控制台
core/       纯 Kotlin：JSON、动作解析、提示词、LLM 客户端、AgentLoop、模拟器
simulator/  在终端里跑一遍完整循环
docs/       设计笔记和动作协议
tools/      本地 mock 接口，没 Key 也能联调
```

`core` 不依赖 Android SDK，也不引第三方库，所以能直接用 kotlinc 编译、跑测试。

## 跑一下

核心回路（不需要 Android）：

```sh
./scripts/run-core-tests.sh     # 编译 core，跑 29 个测试
./scripts/run-demo.sh           # 在假手机上跑完「连接 Wi-Fi」
./scripts/run-demo.sh --live    # 接真实接口：PP_BASE_URL / PP_API_KEY / PP_MODEL
```

Android：

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

打开 App → 开启无障碍 → 填 Base URL / API Key / 模型名 → 输入任务 → 开始执行。

## 动作协议

模型每轮只输出一个 JSON：

```json
{"action":"tap_node","index":3}
{"action":"type","text":"Home-5G","index":0}
{"action":"finish","success":true,"message":"已连接 Home-5G"}
```

字段和容错细节在 [docs/action-protocol.md](docs/action-protocol.md)。

## 现在到什么程度

- 核心循环和模拟器是验证过的：29 个测试全过，假手机上 7 步跑通「连接 Wi-Fi Home-5G」。
- Android 层写完了（无障碍、手势、输入、悬浮球、控制台），但还没认真做真机联调，手势和无障碍部分可能还有坑。
- 下一步想做截图 + 视觉模型，应付 Canvas 渲染、游戏这类没有节点信息的界面。

## 注意

- 只在自己设备上用。无障碍权限很大，别拿来历不明的任务文本喂它。
- 登录、支付、验证码这类操作，Agent 会输出 ask_user 交还人工处理。
- 只把界面文本发给你配置的模型接口，不上传截图和文件。

MIT License。
