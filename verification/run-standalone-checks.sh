#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KOTLINC_REAL="$(readlink -f "$(command -v kotlinc)")"
KOTLIN_HOME="${KOTLIN_HOME:-$(cd "$(dirname "$KOTLINC_REAL")/.." && pwd)}"
COROUTINES_JAR="$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar"
OUT="$ROOT/verification/build"
mkdir -p "$OUT"

if [[ ! -f "$COROUTINES_JAR" ]]; then
  echo "Cannot find kotlinx-coroutines-core-jvm.jar under $KOTLIN_HOME/lib" >&2
  echo "Set KOTLIN_HOME to the Kotlin installation directory." >&2
  exit 2
fi

# Compile the platform-neutral model/fake sources and all three executable check programs once.
# A single compilation avoids repeated compiler startup and ensures the fakes/checks share the
# same exact compiled contract types, including the MonitoringController interface extension.
mapfile -t CHECK_SOURCES < <(
  find "$ROOT/app/src/main/java/com/alpha/repaireaudit/core/model" \
       "$ROOT/app/src/main/java/com/alpha/repaireaudit/core/repository" \
       "$ROOT/app/src/main/java/com/alpha/repaireaudit/core/analysis" \
       "$ROOT/app/src/debug/java" -name '*.kt' -type f | sort
)
kotlinc "${CHECK_SOURCES[@]}" \
  "$ROOT/app/src/main/java/com/alpha/repaireaudit/data/local/repository/SqliteIdBatching.kt" \
  "$ROOT/verification/ContractChecks.kt" \
  "$ROOT/verification/FakeRepositoryChecks.kt" \
  "$ROOT/verification/SqliteBatchingChecks.kt" \
  -cp "$COROUTINES_JAR" -include-runtime -d "$OUT/standalone-checks.jar"

java -cp "$OUT/standalone-checks.jar:$COROUTINES_JAR" ContractChecksKt
java -cp "$OUT/standalone-checks.jar:$COROUTINES_JAR" FakeRepositoryChecksKt
java -cp "$OUT/standalone-checks.jar:$COROUTINES_JAR" \
  com.alpha.repaireaudit.data.local.repository.SqliteBatchingChecksKt
