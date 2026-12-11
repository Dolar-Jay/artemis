#!/usr/bin/env bash
# Executes real production Kotlin core contracts, without an Android SDK or network requests.
set -euo pipefail
APP="$(cd "$(dirname "$0")/.." && pwd)"
if [[ -n "${KOTLIN_HOME:-}" ]]; then
  KOTLINC="$KOTLIN_HOME/bin/kotlinc"
else
  KOTLINC="$(command -v kotlinc || true)"
  [[ -n "$KOTLINC" ]] || { echo 'Set KOTLIN_HOME to a Kotlin 2.1.20 compiler distribution.' >&2; exit 1; }
  KOTLIN_HOME="$(cd "$(dirname "$KOTLINC")/.." && pwd)"
fi
COROUTINES_JAR="${COROUTINES_JAR:-$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar}"
[[ -f "$COROUTINES_JAR" ]] || { echo 'Set COROUTINES_JAR to kotlinx-coroutines-core-jvm.jar.' >&2; exit 1; }
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
mkdir -p "$APP/build/core-checks"
"$KOTLINC" \
  "$APP/app/src/main/java/dev/artemis/voice/Protocol.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/AgentEngine.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/LlmContracts.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/RunControl.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/TaskWorkspace.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/PromptLedger.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/CanonicalCatalog.kt" \
  "$APP/app/src/main/java/dev/artemis/voice/UiPolicy.kt" \
  "$APP/core-checks/UiContractChecks.kt" \
  "$APP/core-checks/CoreContractChecks.kt" \
  -cp "$COROUTINES_JAR" -include-runtime -d "$APP/build/core-checks/checks.jar"
"$JAVA" -cp "$APP/build/core-checks/checks.jar:$COROUTINES_JAR" dev.artemis.voice.CoreContractChecksKt

"$JAVA" -cp "$APP/build/core-checks/checks.jar:$COROUTINES_JAR" dev.artemis.voice.UiContractChecksKt
