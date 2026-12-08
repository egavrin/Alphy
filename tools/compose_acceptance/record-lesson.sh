#!/bin/bash
# Records one lesson of the Content Store on an emulator: screenrecord pieces (each stops at 180 s) while run.py live-check plays
# LiveStoreLessonTest, then the pieces joined into evidence/alphy-ui/<label>/lesson.mp4 beside the record of the run.
# Usage: ALPHY_AI_PROVIDER=openai tools/compose_acceptance/record-lesson.sh SERIAL LABEL [--extra KEY=VALUE ...]
# The extras go to the test: storeAddress, storeLines, storeListener (see LiveStoreLessonTest).
set -euo pipefail
serial=$1 label=$2
shift 2
[[ $serial =~ ^emulator-[0-9]{4,5}$ || $serial == "${ALPHY_PHONE_SERIAL:-}" ]] || { echo "Use an emulator serial, such as emulator-5590." >&2; exit 2; }
[[ $label =~ ^[A-Za-z0-9][A-Za-z0-9_.-]{0,79}$ ]] || { echo "Use a label with letters, numbers, dots, dashes, or underscores." >&2; exit 2; }
root=$(cd "$(dirname "$0")/../.." && pwd)
out="$root/evidence/alphy-ui/$label"
adb=(adb -s "$serial")
mkdir -p "$out/pieces"
"${adb[@]}" shell 'rm -f /sdcard/lesson-*.mp4 /sdcard/lesson-stop; input keyevent KEYCODE_WAKEUP; svc power stayon true'
# A device loop starts the next piece until the stop file exists.
"${adb[@]}" shell 'i=0; while [ ! -e /sdcard/lesson-stop ]; do i=$((i+1)); screenrecord '"${ALPHY_RECORD_DISPLAY:+--display-id $ALPHY_RECORD_DISPLAY}"' --bit-rate 4000000 --time-limit 180 /sdcard/lesson-$(printf %02d $i).mp4; done' &
recorder=$!
status=0
python3 "$root/tools/compose_acceptance/run.py" live-check --serial "$serial" --label "$label" --output "$root/evidence/alphy-ui" \
    --test 'com.alpha.assistant.ui.LiveStoreLessonTest#lesson' "$@" || status=$?
# SIGINT lets screenrecord finish its file.
"${adb[@]}" shell 'touch /sdcard/lesson-stop; pkill -INT screenrecord' || true
wait "$recorder" || true
for piece in $("${adb[@]}" shell 'ls /sdcard/lesson-*.mp4' | tr -d '\r'); do "${adb[@]}" pull "$piece" "$out/pieces/" >/dev/null; done
"${adb[@]}" shell 'rm -f /sdcard/lesson-*.mp4 /sdcard/lesson-stop; svc power stayon false'
if command -v ffmpeg >/dev/null; then
    (cd "$out/pieces" && for f in lesson-*.mp4; do echo "file '$f'"; done > list.txt && ffmpeg -loglevel error -y -f concat -safe 0 -i list.txt -c copy ../lesson.mp4)
    echo "video: $out/lesson.mp4"
else
    echo "ffmpeg is absent: the pieces are in $out/pieces" >&2
fi
run=$(ls -td "$out"/live-* 2>/dev/null | head -1)
[ -n "$run" ] && cp "$run"/store-record.json "$run"/lesson.json "$out/" 2>/dev/null || true
exit "$status"
