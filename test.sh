#!/bin/bash
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi
MIHOMO_TEST_BIN="${MIHOMO_TEST_BIN:-$(command -v mihomo || command -v verge-mihomo || true)}"
if [ -z "$MIHOMO_TEST_BIN" ] || [ ! -x "$MIHOMO_TEST_BIN" ]; then
  echo "测试需要 Mihomo，请将 mihomo 加入 PATH 或设置 MIHOMO_TEST_BIN。" >&2
  exit 1
fi
TEST_OUT="$(mktemp -d)"
trap 'rm -rf "$TEST_OUT"' EXIT

javac -d "$TEST_OUT" \
  "$PROJ/src/com/feidu/proxy/PortListener.java" \
  "$PROJ/src/com/feidu/proxy/ClashConfig.java" \
  "$PROJ/src/com/feidu/proxy/SubscriptionServer.java" \
  "$PROJ/tests/PortListenerTest.java" \
  "$PROJ/tests/SubscriptionTest.java"
java -cp "$TEST_OUT" com.feidu.proxy.PortListenerTest
java -cp "$TEST_OUT" com.feidu.proxy.SubscriptionTest \
  "$PROJ/assets/clash-rules.yaml" "$TEST_OUT/rules.yaml" "$TEST_OUT/subscription.yaml"
python3 "$PROJ/tests/routing_test.py" "$TEST_OUT/subscription.yaml" "$MIHOMO_TEST_BIN"
