#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/com/touchcurve/app
javac -encoding UTF-8 -d "$tmp" "$src/Curve.java" "$src/ChartData.java" "$src/Oscillator.java" tools/test/CoreTests.java
java -cp "$tmp" com.touchcurve.app.CoreTests
