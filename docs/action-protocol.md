# 动作协议 v0.1

模型每一轮输出**一个 JSON 对象**，等价于一次“动作指令”。解析器（`core/parse/ActionParser.kt`）负责把自由文本里的对象截出来并校验。

## 1. 通用规则

- 顶层必须是对象；`action` 字段必填，大小写不敏感。
- 数字字段允许是字符串（`"index":"3"`），便于不同模型输出。
- JSON 前后允许出现解释性文字或 ```` ```json ```` 代码块，解析器会截取第一个配平的 `{...}`。
- 一次只执行一个动作；执行完会返回新的屏幕清单。
- 动作失败时返回 `失败：<原因>`，模型应换一种方式；连续重复同一动作没有意义。

## 2. 动作列表

| action | 必填字段 | 可选字段 | 说明 |
| --- | --- | --- | --- |
| `tap` | `x`,`y` | — | 点击屏幕像素坐标 |
| `tap_node` | `index` | — | 点击屏幕清单中编号为 index 的节点（推荐） |
| `long_press` | `x`,`y` | `duration_ms` | 长按，默认 700ms，限制 200–5000ms |
| `swipe` | `x1`,`y1`,`x2`,`y2` | `duration_ms` | 滑动，默认 300ms，限制 100–3000ms |
| `scroll` | `direction` | `index` | 在节点内滚动；`direction` 取 `up/down/left/right` |
| `type` | `text` | `index`,`clear` | 向输入框写入文本，默认先清空 |
| `key` | `name` | — | `BACK` / `HOME` / `RECENTS` / `NOTIFICATIONS` / `ENTER` |
| `open_app` | `app` | — | 应用名（中文/英文）或包名 |
| `wait` | — | `seconds` | 等待 0.1–30 秒 |
| `finish` | — | `success`,`message` | 任务结束，`success` 默认 true |
| `ask_user` | `question` | — | 需要人工介入（登录、支付、验证码等） |

### 示例

```json
{"action":"open_app","app":"设置"}
{"action":"tap_node","index":1}
{"action":"scroll","direction":"down","index":2}
{"action":"type","text":"Home-5G","index":0}
{"action":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"duration_ms":320}
{"action":"key","name":"BACK"}
{"action":"wait","seconds":1.2}
{"action":"ask_user","question":"需要输入短信验证码，请手动完成后回复继续"}
{"action":"finish","success":true,"message":"已连接 Wi-Fi Home-5G"}
```

## 3. 别名

为了兼容不同模型的措辞，解析器支持一批常见别名：

| 标准名 | 别名 |
| --- | --- |
| `tap` | `click`, `tap_xy` |
| `tap_node` | `click_node`, `tap_by_index` |
| `long_press` | `longpress`, `long_click` |
| `type` | `input`, `input_text`, `text`, `type_text` |
| `key` | `press`, `key_press`, `press_key` |
| `open_app` | `open`, `launch`, `launch_app`, `start_app` |
| `wait` | `sleep` |
| `finish` | `done`, `finish_task`, `task_done` |
| `ask_user` | `ask`, `need_user` |

## 4. 错误与自愈

| 情况 | 返回给模型的内容 |
| --- | --- |
| 没找到 JSON | `上一步回复无法解析：没有找到 JSON 对象，请只输出一个 JSON 对象` |
| 字段缺失 | `上一步回复无法解析：缺少整数字段 x` |
| 未知动作 | `上一步回复无法解析：未知的 action：teleport` |
| 节点编号过期 | `上一步动作执行失败：节点 [3] 已失效，请重新观察屏幕` |
| 应用不存在 | `上一步动作执行失败：没有找到应用「微信」` |

模型看到错误后应重新输出一个合法动作，而不是重复上一步。

## 5. 屏幕清单格式

```
# 屏幕状态
应用：设置（com.android.settings）  屏幕：1080x2400  节点：42
[0] EditText 提示="搜索设置" 位置=(60,200,1020,300) 可输入
[1] TextView 文字="WLAN" 位置=(40,380,1040,480) 可点击
[2] RecyclerView 位置=(0,300,1080,2100) 可滚动
```

- `位置` 是 `(left,top,right,bottom)` 像素坐标；
- `可输入` / `可点击` / `可长按` / `可滚动` / `选中=true` / `已禁用` 是状态标记；
- 节点超过 60 个时只发送前 60 个（`AgentConfig.maxNodesInPrompt`），避免 prompt 过长。

## 6. 真机调试清单

1. 无障碍服务显示“已连接”，`snapshot()` 能读到节点；
2. `tap_node` 能点到列表项，点击后界面发生变化；
3. `type` 能写入中文/英文/符号；
4. `swipe` 在长列表上能滚动；
5. `open_app` 能按中文名启动应用（找不到时用包名）；
6. 悬浮球能显示当前动作，长按能停止；
7. 关闭屏幕/切到后台再回来，Agent 能继续（无障碍服务未被系统回收）。

## 7. 版本兼容

协议目前是 v0.1：字段只增不改。若要引入破坏性变更（例如 `tap` 改为比例坐标），会提升到 v0.2 并在提示词里显式声明版本号，服务端（App）按版本选择解析器。
