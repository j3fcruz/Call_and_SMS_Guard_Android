#!/usr/bin/env bash
# See README.md in this directory. Writes logs to docs/test-results/.
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
KOTLINC_HOME="${KOTLINC_HOME:?set KOTLINC_HOME}"
ANDROID_JAR="${ANDROID_JAR:?set ANDROID_JAR}"
KC="$KOTLINC_HOME/bin/kotlinc"; STD="$KOTLINC_HOME/lib/kotlin-stdlib.jar"
W="$(mktemp -d)"; OUT="$ROOT/docs/test-results"; mkdir -p "$OUT"
P="$ROOT/app/src/main/java/com/patronhubdevs/callsmsguard"
status=0
step() { echo "== $1"; }

step "shim"; "$KC" -d "$W/shim" "$ROOT/tools/local-verification/Shim.kt" "$ROOT/tools/local-verification/Runner.kt" 2>/dev/null || exit 1

step ":core compile (-Werror)"
"$KC" -Werror -jvm-target 17 -d "$W/core" $(find "$ROOT/core/src/main" -name '*.kt') > "$OUT/core-compile.txt" 2>&1 && echo OK || { echo FAILED; status=1; }

step ":core tests"
"$KC" -Werror -jvm-target 17 -cp "$W/core:$W/shim" -d "$W/coretest" $(find "$ROOT/core/src/test" -name '*.kt') >> "$OUT/core-compile.txt" 2>&1 || status=1
java -cp "$W/coretest:$W/core:$W/shim:$STD" RunnerKt "$W/coretest" > "$OUT/core-unit-tests.txt" 2>&1 || status=1
tail -1 "$OUT/core-unit-tests.txt"

step "UI logic compile + tests"
"$KC" -Werror -jvm-target 17 -cp "$W/core" -d "$W/ui" "$P/ui/logic/UiLogic.kt" > "$OUT/ui-logic-compile.txt" 2>&1 || status=1
"$KC" -Werror -jvm-target 17 -cp "$W/core:$W/ui:$W/shim" -d "$W/uitest" "$ROOT/app/src/test/java/com/patronhubdevs/callsmsguard/ui/UiLogicTest.kt" >> "$OUT/ui-logic-compile.txt" 2>&1 || status=1
java -cp "$W/uitest:$W/ui:$W/core:$W/shim:$STD" RunnerKt "$W/uitest" > "$OUT/ui-logic-tests.txt" 2>&1 || status=1
tail -1 "$OUT/ui-logic-tests.txt"

step "framework layer vs real android.jar"
mkdir -p "$W/stubs"
cat > "$W/stubs/Stubs.kt" <<'KT'
package com.patronhubdevs.callsmsguard
class MainActivity : android.app.Activity()
object BuildConfig { const val SMS_ROLE = true; const val VERSION_NAME = "test" }
object R { object drawable { const val ic_stat_shield = 1 }
  object string { const val channel_messages = 2; const val channel_quarantine = 3; const val notif_new_message = 4; const val app_name = 5 } }
KT
"$KC" -jvm-target 17 -cp "$ANDROID_JAR:$W/core" -d "$W/fw" "$W/stubs/Stubs.kt" "$P"/platform/*.kt "$P"/telephony/*.kt > "$OUT/framework-compile.txt" 2>&1 && echo OK || { echo FAILED; status=1; }

step "data/di/work type-check against HAND-WRITTEN STUBS (not real Room/SQLCipher/WorkManager)"
S="$W/libstubs"; mkdir -p "$S"
cp -r "$ROOT/tools/local-verification/stubs/." "$S/"
"$KC" -jvm-target 17 -cp "$ANDROID_JAR:$W/core" -d "$W/data" "$W/stubs/Stubs.kt" $(find "$S" -name '*.kt') \
  "$P"/platform/*.kt "$P"/telephony/*.kt "$P"/data/*.kt "$P"/di/*.kt "$P"/work/*.kt "$P/GuardApplication.kt" > "$OUT/stub-typecheck.txt" 2>&1 && echo OK || { echo FAILED; status=1; }
rm -rf "$W"; exit $status
