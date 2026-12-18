#!/bin/sh
# 在终端里跑一遍完整的 Agent 循环（SimulatedDevice = 一台假手机）。
#
# 用法：
#   ./scripts/run-demo.sh            # 脚本化模型，无需网络与 API Key
#   ./scripts/run-demo.sh --live     # 接真实 OpenAI 兼容接口，需环境变量：
#                                    #   PP_BASE_URL / PP_API_KEY / PP_MODEL
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
KOTLINC=${KOTLINC:-kotlinc}
OUT="$ROOT/scripts/.build"

if [ ! -f "$OUT/core.jar" ]; then
  echo "core.jar 不存在，先编译……"
  "$ROOT/scripts/run-core-tests.sh" > /dev/null
fi

echo "== compile simulator =="
"$KOTLINC" "$ROOT/simulator/src/main/kotlin" -cp "$OUT/core.jar" -include-runtime -d "$OUT/simulator.jar"

echo ""
java -cp "$OUT/core.jar:$OUT/simulator.jar" dev.pocketpilot.sim.SimulatorMainKt "$@"
