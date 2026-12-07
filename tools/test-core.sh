#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/com/touchcurve/app
javac --release 17 -Xlint:all -Werror -encoding UTF-8 -d "$tmp" \
  "$src/Curve.java" \
  "$src/ChartData.java" \
  "$src/Oscillator.java" \
  "$src/TurningFeedback.java" \
  "$src/ChartContract.java" \
  "$src/ChartEngine.java" \
  "$src/ContractJson.java" \
  "$src/LocalIntentParser.java" \
  tools/test/CoreTests.java
java -cp "$tmp" com.touchcurve.app.CoreTests
