#!/bin/bash
# Records one lesson of the Content Store on an emulator: screenrecord pieces (each stops at 180 s) while run.py live-check plays
# LiveStoreLessonTest, then the pieces joined into evidence/alphy-ui/<label>/lesson.mp4 beside the record of the run.
# Usage: ALPHY_AI_PROVIDER=openai tools/compose_acceptance/record-lesson.sh SERIAL LABEL [--fold] [--extra KEY=VALUE ...]
# --fold records at the size of an open fold phone (2480x2248, density 520) and gives the emulator its own size back at each end.
# The extras go to the test: storeAddress, storeLines, storeListener, storeVoice, storeCap (see LiveStoreLessonTest). With storeVoice=real,
# the test writes speech.wav and its start time, and lesson.mp4 gets that sound.
set -euo pipefail
serial=$1 label=$2
shift 2
fold=
if [[ ${1:-} == --fold ]]; then fold=1; shift; fi
[[ $serial =~ ^emulator-[0-9]{4,5}$ || $serial == "${ALPHY_PHONE_SERIAL:-}" ]] || { echo "Use an emulator serial, such as emulator-5590." >&2; exit 2; }
[[ $label =~ ^[A-Za-z0-9][A-Za-z0-9_.-]{0,79}$ ]] || { echo "Use a label with letters, numbers, dots, dashes, or underscores." >&2; exit 2; }
root=$(cd "$(dirname "$0")/../.." && pwd)
out="$root/evidence/alphy-ui/$label"
adb=(adb -s "$serial")
mkdir -p "$out/pieces"
rate=4000000
restore() {
    "${adb[@]}" shell 'touch /sdcard/lesson-stop; svc power stayon false' >/dev/null 2>&1 || true
    if [ -n "$fold" ]; then "${adb[@]}" shell 'wm size reset; wm density reset' || true; fi
}
trap restore EXIT
trap 'exit 130' INT TERM
if [ -n "$fold" ]; then
    "${adb[@]}" shell 'wm size 2480x2248; wm density 520'
    rate=10000000
    sleep 3
fi
"${adb[@]}" shell 'rm -f /sdcard/lesson-*.mp4 /sdcard/lesson-*.at /sdcard/lesson-stop; input keyevent KEYCODE_WAKEUP; svc power stayon true'
# A device loop starts the next piece until the stop file exists.
"${adb[@]}" shell 'i=0; while [ ! -e /sdcard/lesson-stop ]; do i=$((i+1)); n=$(printf %02d $i); date +%s%3N > /sdcard/lesson-$n.at; screenrecord '"${ALPHY_RECORD_DISPLAY:+--display-id $ALPHY_RECORD_DISPLAY}"' --bit-rate '$rate' --time-limit 180 /sdcard/lesson-$n.mp4; done' &
recorder=$!
status=0
python3 "$root/tools/compose_acceptance/run.py" live-check --serial "$serial" --label "$label" --output "$root/evidence/alphy-ui" \
    --test 'com.alpha.assistant.ui.LiveStoreLessonTest#lesson' "$@" || status=$?
# SIGINT lets screenrecord finish its file.
"${adb[@]}" shell 'touch /sdcard/lesson-stop; pkill -INT screenrecord' || true
wait "$recorder" || true
for piece in $("${adb[@]}" shell 'ls /sdcard/lesson-*.mp4 /sdcard/lesson-*.at' | tr -d '\r'); do "${adb[@]}" pull "$piece" "$out/pieces/" >/dev/null; done
"${adb[@]}" shell 'rm -f /sdcard/lesson-*.mp4 /sdcard/lesson-*.at /sdcard/lesson-stop'
run=$(ls -td "$out"/live-* 2>/dev/null | head -1 || true)
if [ -n "$run" ]; then cp "$run"/store-record.json "$run"/lesson.json "$out/" 2>/dev/null || true; fi
if command -v ffmpeg >/dev/null; then
    cd "$out/pieces"
    speech="$run/speech.wav"
    : > list.txt
    for f in lesson-*.mp4; do
        # The last piece can have no frame, when the stop came at its start.
        length=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$f") || continue
        [[ $length =~ ^[0-9] ]] || continue
        if [ -n "$run" ] && [ -f "$speech" ]; then
            # The start of this piece in the sound, in seconds: a negative start is silence before the first word.
            from=$(python3 -c 'import sys; print((int(open(sys.argv[1]).read()) - int(open(sys.argv[2]).read())) / 1000)' "${f%.mp4}.at" "$run/speech.at")
            sound=$(python3 -c 'import sys; at = float(sys.argv[1]); print(f"atrim=start={at},asetpts=PTS-STARTPTS" if at >= 0 else f"adelay={int(-at * 1000)}")' "$from")
            # With no sound for a piece, the video keeps its picture.
            ffmpeg -loglevel error -y -i "$f" -i "$speech" -filter_complex "[1:a]$sound,apad[a]" -map 0:v -map '[a]' -c:v copy -c:a aac -t "$length" "sound-$f" || { rm -f sound-*; run=; break; }
        fi
    done
    # All pieces have the sound, or none has it, because the join needs the same streams in each piece.
    for f in lesson-*.mp4; do
        if [ -f "sound-$f" ]; then echo "file 'sound-$f'" >> list.txt
        elif [[ $(ffprobe -v error -show_entries format=duration -of csv=p=0 "$f") =~ ^[0-9] ]]; then echo "file '$f'" >> list.txt; fi
    done
    ffmpeg -loglevel error -y -f concat -safe 0 -i list.txt -c copy ../lesson.mp4
    echo "video: $out/lesson.mp4"
else
    echo "ffmpeg is absent: the pieces are in $out/pieces" >&2
fi
exit "$status"
