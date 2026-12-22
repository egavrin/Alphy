#!/bin/bash
# Checks on an emulator that the job of a goal makes one request and saves its result while the app has no process.
#
#   job_check.sh build DIR             builds the app with its own application ID and copies both APKs to DIR
#   job_check.sh run SERIAL DIR CASE   CASE: online, offline, forced, stopped, inside, budget, defects, or killed
#
# online   the due goal gets one request and a saved result, and nothing follows
# offline  Android holds the due job with no network; one request follows when the network returns
# forced   a wake with no network sends nothing and waits; one request follows 15 minutes later
# stopped  Android stops the job during its request; the outcome is unknown, and no second request follows
# inside   the job cases of AgentJobDeviceTest that need no exit
# budget   the person leaves the app, Android ends its process, and the job builds a mini-app. The person opens it in the Assistant,
#          changes a value, and finds the same app again with no network, in the Assistant and in Workspace
# defects  the same path with another goal, which gets another app
# killed   the control: after a force stop, nothing is sent before the next open
#
# budget and defects get scripted answers of the model, so they prove the path and not the quality of an answer.
# With EVIDENCE=DIR they save pictures, a recording, and the timeline there.
# The app gets synthetic data only, and the provider is loopback.py on this computer. The isolated app is removed at the end.
# After a build, the outputs in app/build are the isolated app: build the normal APKs again before you install them.
set -euo pipefail
ID=com.alpha.assistant.agentqa
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
usage() { sed -n '4,5p' "$0" >&2; exit 64; }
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
  output=$(device shell am instrument -w -r -e class "com.alpha.assistant.memory.AgentJobDeviceTest#$1" ${2:+-e endpoint "$2"} "${@:3}" \
    "$ID.test/androidx.test.runner.AndroidJUnitRunner" 2>&1)
  grep -q '^OK (1 test)' <<< "$output" || { grep -A12 'stack=' <<< "$output" >&2; fail "$1"; }
  sed -n 's/^INSTRUMENTATION_STATUS: artifact=/artifact: /p' <<< "$output" | tee -a "$WORK/timeline"
  echo "ok: $1"
}
requests() { [ -f "$WORK/requests.jsonl" ] && wc -l < "$WORK/requests.jsonl" | tr -d ' ' || echo 0; }
exactly() { [ "$(requests)" = "$1" ] || fail "$(requests) requests, expected $1: $2"; echo "ok: $1 requests, $2"; }
await_request() { for ((i = 0; i < $1; i++)); do [ "$(requests)" -lt "${2:-1}" ] || return 0; sleep 1; done; fail "no request in $1 seconds"; }
now() { device shell date +%s%3N | tr -d '\r'; }
mark() { echo "$(now) $*" | tee -a "$WORK/timeline"; }
screen() { python3 "$ROOT/tools/proactive/screen.py" "$SERIAL" "$@"; }
picture() { [ -z "${EVIDENCE:-}" ] || device exec-out screencap -p > "$EVIDENCE/$CASE-$1.png"; }
open_app() { device shell am start -W -n $ID/com.alpha.assistant.MainActivity > /dev/null; mark "Activity open, process $(device shell pidof $ID | tr -d '\r')"; }
# Android ends the process of an app that nobody sees. This is no force stop.
leave_app() {
  device shell input keyevent HOME
  sleep 2
  device shell am kill $ID
  sleep 1
  no_process
  mark "Home, then the process ended"
}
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

case $CASE in
  budget) PLAN=agent-memory-budget GOAL="Compare the candidate solutions with the memory budget" ;;
  defects) PLAN=agent-missed-defects GOAL="Разобраться, почему модель пропускает дефекты" ;;
  *) PLAN= GOAL= ;;
esac
python3 - "$WORK/answers.json" "$([ "$CASE" = stopped ] && echo 60 || echo 0)" \
  "${PLAN:+$ROOT/app/src/androidTest/assets/appfile/$PLAN.plan}" "$GOAL" <<'PY'
import json, sys
answer = {"result": "screen", "title": "Prepared in the background", "why": "It fits the goal.", "sources": [],
          "ui": {"type": "column", "children": [{"type": "checkbox", "text": "Ten new words", "bind": "words", "action": "words"}]},
          "fields": {"words": "boolean"}, "state": {"words": False}, "app": None, "lesson": None, "question": None,
          "next": {"kind": "ask", "text": "Did it help?"}, "afterDate": None, "urgent": False}
texts = [json.dumps(answer)]
if sys.argv[3]:
    answer.update(result="app", title=sys.argv[4], app="A synthetic brief: " + sys.argv[4], ui=None, fields=None, state=None)
    texts = [json.dumps(answer), open(sys.argv[3], encoding="utf-8").read()]
events = lambda text: [
    {"type": "response.output_item.added", "output_index": 0, "item": {"type": "message", "role": "assistant", "content": []}},
    {"type": "response.content_part.added", "output_index": 0, "content_index": 0, "part": {"type": "output_text", "text": ""}},
    {"type": "response.output_text.delta", "output_index": 0, "content_index": 0, "delta": text},
    {"type": "response.completed", "response": {"status": "completed"}},
]
body = lambda text: "".join(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n" for event in events(text))
json.dump([{"headers": {"Content-Type": "text/event-stream"}, "body": body(text), "hold": float(sys.argv[2])} for text in texts], open(sys.argv[1], "w"))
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
case $CASE in online|offline|forced|stopped|budget|defects|killed) ;; *) usage ;; esac
airplane disable
if [ -n "$PLAN" ]; then
  [ -z "${EVIDENCE:-}" ] || mkdir -p "$EVIDENCE"
  device shell pm grant $ID android.permission.POST_NOTIFICATIONS
  device shell "run-as $ID sh -c 'mkdir -p files && cat > files/qa-goal'" <<< "$GOAL"
  phase stageGoalThenExit "$ADDRESS" -e wait 45 -e area WORK
else
  phase stageGoalThenExit "$ADDRESS"
fi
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
  killed)
    device shell am force-stop $ID
    sleep 45
    no_process
    exactly 0 "after the force stop, when the goal is due"
    open_app
    await_request 30
    echo "ok: the next open plans the goal that is due, and Android starts its job" ;;
  budget|defects)
    device logcat -b events -c
    open_app
    leave_app
    exactly 0 "after the visit"
    await_request 90 2
    mark "The generator got its request, process $(device shell pidof $ID | tr -d '\r')"
    sleep 6
    exactly 2 "one decision and one plan of the app"
    device logcat -b events -d -v epoch | grep am_proc_start | grep "$ID" | grep AgentJobService | tail -1 | tee -a "$WORK/timeline" | grep -q . || fail "Android did not start the process for the job"
    device shell am kill $ID
    sleep 1
    no_process
    [ -z "${EVIDENCE:-}" ] || device shell "screenrecord --time-limit 60 --bit-rate 4000000 /data/local/tmp/journey.mp4" &
    OPENED=$(now)
    open_app
    screen wait "$GOAL" 30 || true
    picture assistant
    screen tap Open
    if [ "$CASE" = budget ]; then
      screen wait "Candidates that fit"
      picture app
      screen tap "Increase: Sessions at the same time"
      screen tap "Apply: Sessions at the same time"
    else
      screen tap Дальше
      screen wait "Причины по порядку"
    fi
    sleep 2
    picture changed
    airplane enable
    leave_app
    open_app
    screen tap Workspace
    screen tap "$GOAL"
    if [ "$CASE" = budget ]; then screen wait "Candidates that fit"; else screen wait "Причины по порядку"; fi
    picture workspace-offline
    echo "ok: Workspace opens the changed app with no network"
    exactly 2 "after each open"
    phase appWasSavedBeforeTheOpen "$ADDRESS" -e opened "$OPENED"
    if [ -n "${EVIDENCE:-}" ]; then
      device shell pkill -INT screenrecord || true
      sleep 2
      device pull /data/local/tmp/journey.mp4 "$EVIDENCE/$CASE.mp4" > /dev/null
      python3 -c 'import json,sys; [print(r["at"], "request", i + 1, "on this computer") for i, r in enumerate(map(json.loads, open(sys.argv[1])))]' "$WORK/requests.jsonl" >> "$WORK/timeline"
      cp "$WORK/timeline" "$EVIDENCE/$CASE-timeline.txt"
    fi ;;
esac
echo "PASSED: $CASE"
