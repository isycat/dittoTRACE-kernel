#!/usr/bin/env bash
# The check before a push: lint, then every module's tests on Linux native, the JVM and Wasm.
# Gradle skips what has not changed. The log is build/check.log.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
if ./gradlew --console=plain --continue lint jvmTests wasmTests nativeTests > build/check.log 2>&1; then
    echo "CHECK OK"
else
    grep -E '^e: |FAILED|rror:|\.kt:[0-9]+:[0-9]+' build/check.log | head -60
    echo "CHECK FAILED: build/check.log"
    exit 1
fi
