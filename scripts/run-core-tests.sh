#!/bin/sh
# 不依赖 Android Studio / Gradle：直接用 kotlinc 编译 core 并跑测试套件。
#
# 依赖：JDK 17+、kotlinc（可用 KOTLINC=/path/to/kotlinc 指定）
# 用法：./scripts/run-core-tests.sh
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
KOTLINC=${KOTLINC:-kotlinc}
OUT="$ROOT/scripts/.build"

rm -rf "$OUT"
mkdir -p "$OUT"

echo "== [1/2] compile core (pure Kotlin, no Android deps) =="
"$KOTLINC" "$ROOT/core/src/main/kotlin" -include-runtime -d "$OUT/core.jar"

echo "== [2/2] compile tests =="
"$KOTLINC" "$ROOT/core/src/test/kotlin" -cp "$OUT/core.jar" -include-runtime -d "$OUT/core-test.jar"

echo ""
echo "== run tests =="
java -cp "$OUT/core.jar:$OUT/core-test.jar" dev.pocketpilot.core.TestMainKt
