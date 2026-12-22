#!/bin/bash
# Checks on an emulator that the job of a goal makes one request and saves its result while the app has no process.
#
#   job_check.sh build DIR             builds the app with its own application ID and copies both APKs to DIR
#   job_check.sh run SERIAL DIR CASE   CASE: online, offline, forced, stopped, or inside
#
# online   the due goal gets one request and a saved result, and nothing follows
# offline  Android holds the due job with no network; one request follows when the network returns
# forced   a wake with no network sends nothing and waits; one request follows 15 minutes later
# stopped  Android stops the job during its request; the outcome is unknown, and no second request follows
# inside   the job cases of AgentJobDeviceTest that need no exit
#
# The app gets synthetic data only, and the provider is loopback.py on this computer. The isolated app is removed at the end.
# After a build, the outputs in app/build are the isolated app: build the normal APKs again before you install them.
set -euo pipefail
ID=com.alpha.assistant.agentqa
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
usage() { sed -n '3,5p' "$0" >&2; exit 64; }
fail() { echo "FAILED: $*" >&2; exit 1; }

if [ "${1:-}" = build ] && [ $# -eq 2 ]; then
  mkdir -p "$2"
  cat > "$2/id.init.gradle" <<'GRADLE'
gradle.beforeProject { project ->
  project.plugins.withId("com.android.application") {
    project.android.buildTypes.getByName("debug").applicationIdSuffix = ".agentqa"
  }
}
GRADLE
  (cd "$ROOT" && ./gradlew -I "$2/id.init.gradle" :app:assembleDebug :app:assembleDebugAndroidTest --console=plain)
  cp "$ROOT/app/build/outputs/apk/debug/app-debug.apk" "$2/app.apk"
  cp "$ROOT/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$2/test.apk"
  exit 0
fi
[ "${1:-}" = run ] && [ $# -eq 4 ] || usage
SERIAL=$2 APKS=$3 CASE=$4
device() { adb -s "$SERIAL" "$@"; }
[ "$(device shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ] || fail "$SERIAL is not an emulator"

WORK=$(mktemp -d)
AIRPLANE=$(device shell cmd connectivity airplane-mode | tr -d '\r')
SERVER=
PORT=
cleanup() {
  [ "$AIRPLANE" = enabled ] || device shell cmd connectivity airplane-mode disable || true
  [ -z "$PORT" ] || device reverse --remove "tcp:$PORT" || true
  [ -z "$SERVER" ] || { kill "$SERVER"; wait "$SERVER"; } 2>/dev/null || true
  device uninstall $ID.test > /dev/null || true
  device uninstall $ID > /dev/null || true
  rm -rf "$WORK"
}
trap cleanup EXIT

phase() {
  local output
  output=$(device shell am instrument -w -r -e class "com.alpha.assistant.memory.AgentJobDeviceTest#$1" ${2:+-e endpoint "$2"} \
    "$ID.test/androidx.test.runner.AndroidJUnitRunner" 2>&1)
  grep -q '^OK (1 test)' <<< "$output" || { grep -A12 'stack=' <<< "$output" >&2; fail "$1"; }
  echo "ok: $1"
}
requests() { [ -f "$WORK/requests.jsonl" ] && wc -l < "$WORK/requests.jsonl" | tr -d ' ' || echo 0; }
exactly() { [ "$(requests)" = "$1" ] || fail "$(requests) requests, expected $1: $2"; echo "ok: $1 requests, $2"; }
await_request() { for ((i = 0; i < $1; i++)); do [ "$(requests)" = 0 ] || return 0; sleep 1; done; fail "no request in $1 seconds"; }
no_process() { [ -z "$(device shell pidof $ID | tr -d '\r')" ] || fail "the app has a process"; echo "ok: the app has no process"; }
# The only slot of a run that is planned now.
slot() { for id in 11 12; do device shell cmd jobscheduler get-job-state -n alphy.private-agent $ID $id 2>&1 | grep -qE 'pending|waiting|active' && { echo $id; return; }; done; fail "no planned job"; }
wake() { local id; id=$(slot); device shell cmd jobscheduler run -f -n alphy.private-agent $ID "$id"; }
airplane() {
  device shell cmd connectivity airplane-mode "$1"
  for ((i = 0; i < 40; i++)); do
    if device shell dumpsys connectivity | grep -q 'Active default network: none'; then [ "$1" = enable ] && return; else [ "$1" = disable ] && return; fi
    sleep 1
  done
  fail "the network did not change"
}

python3 - "$WORK/answers.json" "$([ "$CASE" = stopped ] && echo 60 || echo 0)" <<'PY'
import json, sys
answer = {"result": "screen", "title": "Prepared in the background", "why": "It fits the goal.", "sources": [],
          "ui": {"type": "column", "children": [{"type": "checkbox", "text": "Ten new words", "bind": "words", "action": "words"}]},
          "fields": {"words": "boolean"}, "state": {"words": False}, "lesson": None, "question": None,
          "next": {"kind": "ask", "text": "Did it help?"}, "afterDate": None, "urgent": False}
events = [
    {"type": "response.output_item.added", "output_index": 0, "item": {"type": "message", "role": "assistant", "content": []}},
    {"type": "response.content_part.added", "output_index": 0, "content_index": 0, "part": {"type": "output_text", "text": ""}},
    {"type": "response.output_text.delta", "output_index": 0, "content_index": 0, "delta": json.dumps(answer)},
    {"type": "response.completed", "response": {"status": "completed"}},
]
body = "".join(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n" for event in events)
json.dump([{"headers": {"Content-Type": "text/event-stream"}, "body": body, "hold": float(sys.argv[2])}], open(sys.argv[1], "w"))
PY
python3 "$ROOT/tools/proactive/loopback.py" --script "$WORK/answers.json" --requests "$WORK/requests.jsonl" > "$WORK/address" &
SERVER=$!
for ((i = 0; i < 50; i++)); do [ -s "$WORK/address" ] && break; sleep 0.1; done
ADDRESS=$(cat "$WORK/address")
PORT=${ADDRESS##*:}
device reverse "tcp:$PORT" "tcp:$PORT" > /dev/null
device install -r -t "$APKS/app.apk" > /dev/null
device install -r -t "$APKS/test.apk" > /dev/null
echo "case $CASE on $SERIAL, revision $(git -C "$ROOT" rev-parse --short HEAD) with local changes: $(git -C "$ROOT" status --porcelain -- app tools | wc -l | tr -d ' ')"

if [ "$CASE" = inside ]; then
  for name in aPlanDuringARunKeepsIt theLaterReaderMakesAGoalFromAnOpenTurn aTemporaryChatKeepsThePlan theSwitchStopsTheRunAndEachPlan anUnreadableKeyLeavesTheGoal; do phase "$name"; done
  exit 0
fi
case $CASE in online|offline|forced|stopped) ;; *) usage ;; esac
airplane disable
phase stageGoalThenExit "$ADDRESS"
no_process
exactly 0 "before the goal is due"
case $CASE in
  online)
    await_request 120
    sleep 5
    exactly 1 "after the goal was due"
    phase resultWasSavedBeforeTheOpen
    sleep 20
    exactly 1 "after the result" ;;
  offline)
    airplane enable
    sleep 60
    no_process
    exactly 0 "with no network"
    slot > /dev/null
    airplane disable
    await_request 120
    sleep 10
    exactly 1 "after the network returned"
    phase resultWasSavedBeforeTheOpen ;;
  forced)
    airplane enable
    sleep 25
    no_process
    wake
    sleep 8
    exactly 0 "with no network"
    phase runWaitsForTheNetwork
    airplane disable
    sleep 30
    exactly 0 "before the next attempt"
    await_request 1080
    sleep 10
    exactly 1 "after the wait"
    phase resultWasSavedBeforeTheOpen ;;
  stopped)
    await_request 120
    id=$(slot)
    device shell cmd jobscheduler stop -s 3 -i 3 -n alphy.private-agent $ID "$id"
    sleep 45
    phase stoppedRunIsUnknown
    exactly 1 "after the stop" ;;
esac
echo "PASSED: $CASE"
