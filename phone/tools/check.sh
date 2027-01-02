#!/usr/bin/env bash
# CI 和本地共用的检查命令：CI 的每个 job 调一段，本地不带参数跑全部。
#   tools/check.sh            # 全部
#   tools/check.sh core cli   # 只跑这几段：core | cli | app | relay
# 需要：core、app 要 JDK 17；app 另要 Android SDK 和 Go（APK 里带 companions/tailscale 编出的程序）；cli 要 Python 3.10+；relay 要 Go。
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${PYTHON:-python3}"

core() {
  ./gradlew :core:test --stacktrace
}

cli() {
  # cliTest 先跑 cliContractTest（经真实子进程调 Python CLI），再跑 companions/mika/tests 下的 unittest。
  ./gradlew :core:cliTest -PmikaPython="$PY" --stacktrace
  "$PY" -m unittest discover -s tools/i18n -v
  "$PY" tools/i18n/translations.py check
  "$PY" tools/brand_name.py check
  "$PY" -m unittest discover -s tools -p 'test_pull_logs.py' -v
  "$PY" -m unittest discover -s tools/voice-models -v
  "$PY" -m unittest discover -s plugins -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/mcp/tests -p 'test_*.py' -v
  "$PY" tools/mcp/build_catalog.py --check
  "$PY" -m unittest discover -s tools/sandbox -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/release -p 'test_*.py' -v
}

app() {
  (cd companions/tailscale && go vet ./... && go test ./...)
  # assembleDebug 验证单测碰不到的打包路径；设备测试只编译、不运行。
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin --stacktrace
  # 存量问题冻结在 app/lint-baseline.xml，只拦新增的错误级问题。
  ./gradlew :app:lintDebug --stacktrace
}

relay() {
  (cd companions/relay && go test ./...)
  # relayTest 先 go build 出真实网关，再在回环上跑 Kotlin→网关→隧道全链路。
  ./gradlew :core:relayTest --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core cli app relay)
for s in "${steps[@]}"; do
  case "$s" in
    core|cli|app|relay) echo "== $s"; "$s" ;;
    *) echo "未知的检查段：$s（可选 core、cli、app、relay）" >&2; exit 2 ;;
  esac
done
