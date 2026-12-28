#!/bin/bash
# Records one lesson of the Content Store on an emulator: screenrecord pieces (each stops at 180 s) while run.py live-check plays
# LiveStoreLessonTest, then the pieces joined into evidence/alphy-ui/<label>/lesson.mp4 beside the record of the run.
# Usage: ALPHY_AI_PROVIDER=openai tools/compose_acceptance/record-lesson.sh SERIAL LABEL [--fold] [--course] [--lessons N] [--stages] [--request TEXT] [--rehearse] [--extra KEY=VALUE ...]
# --fold records at the size of an open fold phone (2480x2248, density 520) and gives the emulator its own size back at each end.
# The extras go to the test: storeAddress, storeKey, storeLines, storeListener, storeVoice, storeCap (see LiveStoreLessonTest). With storeVoice=real,
# the test writes speech.wav and its start time, and lesson.mp4 gets that sound.
# --course records LiveStoreCourseTest: a lesson of the lesson mode whose slides the model draws from the material of the store. Its extras are
# storeAddress, storeKey, storeListener, storeStayMs, and storeCap. The voice of the phone tells the slides, and lesson.mp4 gets that sound. --request gives the words of the person. course-record.json has the record of the run.
# --lessons goes through the first N lessons (stages) of the course in one run, 1 by default. The finished video is <label>.mp4, below 45 MB: the
# request, the outline, and the lessons one after the other, each narration to its end, with no long wait for the model. --stages also makes
# <label>-stage-N.mp4 for each lesson of the same run.
# --rehearse with --course records the same walk and the same voice with a scripted model and a fake store: no account, no paid call.
set -euo pipefail
serial=$1 label=$2
shift 2
fold= rehearse= lessons=1 stages= record=store-record.json
test=com.alpha.assistant.ui.LiveStoreLessonTest#lesson
while [ $# -gt 0 ]; do
    case $1 in
        --fold) fold=1; shift ;;
        --course) test=com.alpha.assistant.courses.LiveStoreCourseTest#lesson record=course-record.json; shift ;;
        --rehearse) rehearse=1; shift ;;
        --stages) stages=1; shift ;;
        --lessons) lessons=$2; shift 2 ;;
        --request) request=$(python3 -c 'import base64, sys; print(base64.urlsafe_b64encode(sys.argv[1].encode()).decode())' "$2"); shift 2 ;;
        *) break ;;
    esac
done
[[ -z ${request:-} ]] || set -- --extra "storeRequest=$request" "$@"
[[ -z $rehearse || $record == course-record.json ]] || { echo "Use --rehearse with --course." >&2; exit 2; }
[[ $lessons =~ ^[1-9]$ ]] || { echo "Use 1 to 9 lessons." >&2; exit 2; }
[[ $lessons == 1 || $record == course-record.json ]] || { echo "Use --lessons with --course." >&2; exit 2; }
[[ $record != course-record.json ]] || set -- --extra "storeLessons=$lessons" --deadline $((3000 + lessons * 600)) "$@"
rehearsal=aTypedRequestMakesDrawnSlidesFromTheStore
[[ $lessons == 1 ]] || rehearsal=theStagesOfACourseGoFromTheBaseUp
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
    if [ -n "$course" ]; then "${adb[@]}" shell "cmd locale set-app-locales com.alpha.assistant --locales '$locales'" || true; fi
}
course= locales=
if [ "$record" = course-record.json ]; then
    # The course is in Russian, so the words of the player are too. The app gets its own language back at each end.
    locales=$("${adb[@]}" shell cmd locale get-app-locales com.alpha.assistant | sed -n 's/.*\[\(.*\)\].*/\1/p')
    course=1
fi
trap restore EXIT
trap 'exit 130' INT TERM
[ -z "$course" ] || "${adb[@]}" shell cmd locale set-app-locales com.alpha.assistant --locales ru-RU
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
if [ -n "$rehearse" ]; then
    run="$out/live-rehearsal"
    mkdir -p "$run"
    "${adb[@]}" shell am instrument -w -r -e class "com.alpha.assistant.courses.StoreCourseWorkflowTest#$rehearsal" \
        -e liveRunId rehearsal -e storeStayMs 1000 -e storeVoice real com.alpha.assistant.test/androidx.test.runner.AndroidJUnitRunner > "$run/instrumentation.log" || status=$?
    grep -q 'OK (1 test)' "$run/instrumentation.log" || status=1
    "${adb[@]}" pull /sdcard/Android/data/com.alpha.assistant/files/store-course/rehearsal/. "$run" >/dev/null || status=1
else
    python3 "$root/tools/compose_acceptance/run.py" live-check --serial "$serial" --label "$label" --output "$root/evidence/alphy-ui" --test "$test" "$@" || status=$?
fi
# SIGINT lets screenrecord finish its file.
"${adb[@]}" shell 'touch /sdcard/lesson-stop; pkill -INT screenrecord' || true
wait "$recorder" || true
for piece in $("${adb[@]}" shell 'ls /sdcard/lesson-*.mp4 /sdcard/lesson-*.at' | tr -d '\r'); do "${adb[@]}" pull "$piece" "$out/pieces/" >/dev/null; done
"${adb[@]}" shell 'rm -f /sdcard/lesson-*.mp4 /sdcard/lesson-*.at /sdcard/lesson-stop'
run=$(ls -td "$out"/live-* 2>/dev/null | head -1 || true)
if [ -n "$run" ]; then cp "$run/$record" "$out/" || true; cp "$run"/lesson.json "$out/" 2>/dev/null || true; fi
if command -v ffmpeg >/dev/null; then
    cd "$out/pieces"
    speech="$run/speech.wav"
    : > list.txt
    for f in lesson-*.mp4; do
        # The last piece can have no frame, when the stop came at its start.
        length=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$f") || continue
        [[ $length =~ ^[0-9] ]] || continue
        # A sound file with only its header would never end the join.
        if [ -n "$run" ] && [ -n "$(find "$speech" -size +1 2>/dev/null)" ]; then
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
    if [ -f "$out/course-record.json" ]; then
        # The finished videos: <label>.mp4 has the request, the outline, and all lessons in one piece, and --stages adds one video for each lesson.
        # A time of the record is a place in the joined video through the start and the length of each piece. A wait for the model of over 3 s keeps
        # 2 s. The quality is crf 26, and the bitrate limit keeps a file below 45 MB (42 MB over its length).
        python3 - "$out/course-record.json" list.txt "$label" "$stages" <<'PYTHON' | while IFS='|' read -r name from length keep final bits; do
import json, re, subprocess, sys
record, label, stages = json.load(open(sys.argv[1])), sys.argv[3], sys.argv[4]
pieces, before = [], 0.0
for name in re.findall(r"file '(.+)'", open(sys.argv[2]).read()):
    seconds = float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", name]))
    pieces.append((int(open(name.removeprefix("sound-").replace(".mp4", ".at")).read()) / 1000, seconds, before))
    before += seconds
def place(at):
    at /= 1000
    start, seconds, before = [piece for piece in pieces if piece[0] <= at or piece is pieces[0]][-1]
    return before + min(max(at - start, 0), seconds)
cuts = [(place(wait["from"]) + 1.5, place(wait["to"]) - 0.5) for wait in record.get("waits", []) if wait["to"] - wait["from"] > 3000]
def video(name, first, last):
    start, length = place(first), place(last) - place(first)
    inside = [(max(a - start, 0), min(b - start, length)) for a, b in cuts if b > start and a < start + length]
    inside = [(a, b) for a, b in inside if b > a]
    keep = "not(" + "+".join(["0"] + [f"between(t,{a:.2f},{b:.2f})" for a, b in inside]) + ")"
    final = max(length - sum(b - a for a, b in inside), 1)
    print(name, f"{start:.2f}", f"{length:.2f}", keep, f"{final:.2f}", int(min(6e6, 42e6 * 8 / final - 128e3)), sep="|")
done = [stage for stage in record.get("stages", []) if "endedAt" in stage]
if done:
    video(label, record["startedAt"], done[-1]["endedAt"])
    if stages:
        for stage in done: video(f"{label}-stage-{stage['lesson']}", stage["startedAt"], stage["endedAt"])
PYTHON
            sound=()
            [ ! -f "sound-lesson-01.mp4" ] || sound=(-af "aselect='$keep',asetpts=N/SR/TB" -c:a aac -b:a 96k)
            ffmpeg -nostdin -loglevel error -y -ss "$from" -t "$length" -i ../lesson.mp4 \
                -vf "fps=30:start_time=0,select='$keep',setpts=N/FRAME_RATE/TB,scale='trunc(min(1240,iw)/2)*2':-2" ${sound[@]+"${sound[@]}"} \
                -c:v libx264 -preset medium -pix_fmt yuv420p -crf 26 -maxrate "$bits" -bufsize "$bits" -movflags +faststart -t "$final" "../$name.mp4"
            echo "finished: $out/$name.mp4"
        done
    fi
else
    echo "ffmpeg is absent: the pieces are in $out/pieces" >&2
fi
exit "$status"
