#!/usr/bin/env python3
"""A tiny OpenAI-compatible mock server for PocketPilot.

它按固定脚本返回「连接 Wi-Fi」任务的动作序列，用来在没有 API Key 的情况下
把 Android App 的整条链路跑一遍（观察 -> 决策 -> 执行 -> 观察）。

用法：
    python3 tools/mock_llm_server.py --port 8787
然后在 App 里填：
    Base URL: http://<电脑局域网 IP>:8787/v1
    API Key : any
    Model   : mock
"""
import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCRIPT = [
    '{"action":"open_app","app":"设置"}',
    '{"action":"tap_node","index":1}',
    '{"action":"tap_node","index":0}',
    '{"action":"tap_node","index":1}',
    '{"action":"type","text":"pocketpilot-demo","index":0}',
    '{"action":"tap_node","index":1}',
    '{"action":"finish","success":true,"message":"已连接 Wi-Fi「Home-5G」"}',
]


class Handler(BaseHTTPRequestHandler):
    server_version = "PocketPilotMock/0.1"

    def _json(self, payload, status=200):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.rstrip("/") == "/v1/models":
            self._json({"object": "list", "data": [{"id": "mock", "object": "model"}]})
        else:
            self._json({"error": "not found"}, 404)

    def do_POST(self):
        if not self.path.endswith("/chat/completions"):
            self._json({"error": "not found"}, 404)
            return
        length = int(self.headers.get("Content-Length", "0"))
        try:
            payload = json.loads(self.rfile.read(length) or b"{}")
        except json.JSONDecodeError:
            self._json({"error": "invalid json"}, 400)
            return

        messages = payload.get("messages", [])
        step = sum(1 for m in messages if m.get("role") == "assistant")
        content = SCRIPT[min(step, len(SCRIPT) - 1)]
        print(f"[mock] step={step} -> {content}")
        self._json(
            {
                "id": "chatcmpl-mock",
                "object": "chat.completion",
                "model": payload.get("model", "mock"),
                "choices": [
                    {
                        "index": 0,
                        "message": {"role": "assistant", "content": content},
                        "finish_reason": "stop",
                    }
                ],
                "usage": {"prompt_tokens": 0, "completion_tokens": 0, "total_tokens": 0},
            }
        )

    def log_message(self, fmt, *args):
        print("[http] " + fmt % args)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--host", default="0.0.0.0")
    args = parser.parse_args()
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"PocketPilot mock LLM listening on http://{args.host}:{args.port}/v1")
    server.serve_forever()


if __name__ == "__main__":
    main()
