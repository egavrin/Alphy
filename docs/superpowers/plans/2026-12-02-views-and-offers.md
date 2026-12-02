# Views of a subject and spoken offers: build plan

Date: 2026-12-02. Status: draft for the owner's word to start. Nothing is built.

**Goal:** the voice mode opens a stored 3D scene or ready screen with no screen call, and the assistant offers another view once.

**Spec:** `docs/superpowers/specs/2026-12-02-views-and-offers-design.md` (approved on 2026-12-02). The spec is the authority. This plan gives each stage
as requirements with their tests for one job.

**Architecture:** the content base gets the kind `scene` (code, textures, description). The device search gives the routing step of a
spoken request a short list of stored views. The routing step names the view to show and, from stage 2, one offer. The host opens a
stored view from the base with no model call. The scene runs in the present three.js sandbox.

**Tech:** Bun (content build, kit tests), Kotlin and Compose (host), three.js in a WebView worker (present runtime), the OpenAI routing
call and the GPT-Live voice session (present).

## Global constraints

- Work in a new worktree that starts at the head of Alpha 40, after Alpha 40 is on `origin/main`. Reason: the release session writes
  the same files in the shared checkout (`ShellViewModel`, `DialogueStage`, `LiveVoiceBridge`, `ChatToolReply`).
- Devices: only `emulator-5592` and `emulator-5594`, each Gradle device task with `ANDROID_SERIAL`, each `adb` call with `-s`.
  No debug build on a physical phone.
- No key in a file, a log, a packet, or a report.
- Before each commit: the commit gate (Slopo and the architecture scan). No push and no release without the owner's word.
- Nothing under `evidence/` or `.superpowers/` goes into Git. The repository is public: no local path and no private detail in a tracked file.
- No compatibility code for an earlier catalog format. No stored data of a person is deleted.
- Each requirement gets its failing test before its code. Run the new tests and the tests that own the changed code one time, at the end.
- Limits of a scene: `scene.js` at most 64 KB, one texture at most 400 KB and 2048 x 1024 pixels, one scene at most 1 MB.
- Paid budget: at most 200 model requests for each stage. One talk with the real voice for stage 2 and one for stage 3.
- Look gate: the owner sees real device pictures of each new visible thing before its release.

## Review focus

Failure modes that the spec implies and that a test of the happy path does not show. Each has its test in the stage that owns the code.

1. A scene throws in `createScene`, or its first frame is empty. Expected: the stage shows the present drawn screen for the request,
   never an empty stage (stage 1, R6).
2. The talk is in a language with no name in the entry. Expected: the title and the action names use `en` (stage 1, R6).
3. An old chat holds a scene whose entry is no longer in the base. Expected: the stored copy opens (stage 1, R6).
4. «Да» comes after the offer is gone, because a new screen came first. Expected: the old offered view does not open, and the
   routing step handles the turn (stage 2, O4).
5. The routing reply names one id in `view` and in `offer`, or an offer with no listed view. Expected: no offer text reaches the
   voice (stage 2, O1).

## Stage 1: stored scenes

One job, about 2000 changed lines. After it: «Покажи Землю в 3D» opens the stored scene at once, and «покажи ночную сторону» works.

| Id | Requirement | Test |
| --- | --- | --- |
| R1 | The base has the kind `scene` with the fields of spec 7.1. The build checks the fields, the files, the limits, that each slot of `scene.js` has a texture and each texture has a slot, that `scene.js` parses as a module that exports `createScene`, and that it has no `import`, `fetch`, DOM name, or URL. A checked scene is in the catalog with its actions, its textures, and the hash of its files. | Build tests: a good entry becomes `checked`. An entry with each one fault stays `filled`, and the build names the fault. |
| R2 | `content/GUIDE.md` has a section "A scene": the contract, the limits, and one example scene. | The example of the guide is the fixture scene of the build test and of the device tests. |
| R3 | Three scenes: Earth (night side, clouds, where we are), Moon (near side, far side), Solar System (orbits, stop and go, to one planet). The finger turns and zooms each one. With no touch it turns slowly. Each texture has its source, its credit, and its link in the entry. | Device test at the phone size and the fold size: each scene passes the first frame check, and each action changes the picture of the scene. |
| R4 | The search knows the kind `scene`. It gives the views of a request: at most 3 scenes and 3 ready screens. The screen call gets no scene among its candidates. A device that cannot run a three.js scene lists none. | `LibrarySearchTest`: «Земля в 3D» gives the Earth scene first. The candidates text has no scene id. With no three.js support there is no scene. |
| R5 | The routing step of a spoken request gets the views as host lines and has the key `view`. A `view` counts only with the kind `screen` and a listed id. The routing text tells when a stored view fits (spec 7.3, the lines on the choice of a view; no offer lines yet). | Decode tests of `ChatToolReply`. Paid model check: 40 requests, two runs. A direct request names a listed view in 18 of 20. No reply names an unlisted id. |
| R6 | A named scene opens as an app that the host builds from the entry, with no screen call. A named ready screen opens through `take` with no model call. The app keeps a copy of the code and the textures with the id and the hash of its entry, and a newer checked entry replaces the copy at the next open. A scene that fails gives the present screen call, one log line, and no listing in this app run. | Rehearsal with scripted replies: `view` opens the scene, and the count of screen calls is 0. An unknown id runs the present path. The three cases 1 to 3 of the review focus. |
| R7 | The routing step gets the actions of a shown scene as its controls. The kind `press` sends the action to the scene. The stage gives a 3D scene the press flow. A scene has no button row. | Rehearsal: a press reply changes the scene. A label that names no action gives the present line «На экране нет такой кнопки.». |
| R8 | The app shows the credit of each texture. The app has no licence list today, so the job adds one plain row «Лицензии» in the settings with the texture credits and the three.js licence. | UI test: the row opens and shows the credit lines of the catalog. |
| R9 | Measures: a view is visible at most 1.0 s after the routing reply (median of 10). The routing time grows by at most 0.2 s (15 paired questions). The APK grows by at most 3 MB. | The numbers are in the stage report, with the commands and the revision. |

Textures (spec A2, checked on 2026-12-02): the planet maps of Solar System Scope are under CC BY 4.0, also for commercial use, with
2K maps of the Earth (day, night, clouds), the Moon, the Sun, the eight planets, and the ring of Saturn. Its page says that some areas
are filled with invented terrain. NASA material is not under copyright in the United States, with no NASA logo and no sign of
endorsement. So R8 is necessary: CC BY 4.0 needs a visible credit.

Look gate of stage 1: pictures of each scene at the phone size and the fold size, in both themes, and one short recording of a turn.

## Stage 2: offers

One job, about 1400 changed lines. After it: a photo, then «Хочешь покрутить её в 3D?», then «да» opens the scene. It also works in a turn that the voice answers alone.

| Id | Requirement | Test |
| --- | --- | --- |
| O1 | The routing reply has the keys `offer` and `offer_text`. The host adds the offer text only when `offer` names a listed view that is not the `view` of this reply and was not offered in this talk. The answer text itself holds no offer. | Decode and bridge tests, with case 5 of the review focus. |
| O2 | The bridge keeps the offers of the talk and the offer that waits. The routing step gets both. A new screen, a turn that is not about the offer, and the end of the mode remove the offer that waits. | Bridge tests of each removal. |
| O3 | The offer text goes out when the view of its answer is visible, as a second text. A new turn of the person before that drops it, and it does not count as made. | Rehearsal with a late screen: the offer comes after the screen. With an early new turn, no offer comes. |
| O4 | «Да» to the offer that waits opens that view. | Rehearsal: «да» opens the scene with no screen call. Case 4 of the review focus. |
| O5 | The routing text has the offer rules of spec 7.3. | Paid model check, 40 requests, two runs: at most one offer in a reply, no offer with no listed view, no second offer for a topic that the offers of the talk hold, no offer after a refusal. |
| O6 | `view` with `photos` gives the photo screen and the photo grant, also when the base has a picture of the thing. The photo search starts at the routing reply. | Rehearsal: «Как выглядит Земля?» with the scripted reply `photos` shows web photos. With no `view`, the present rule stays. |
| O7 | The text of the search is the request and the title of the screen on the stage. | `LibrarySearchTest`: «а в 3D есть?» with the title of an Earth screen gives the Earth scene. |
| O8 | A turn that the voice answers alone also gets stored views (owner, 2026-12-02: «нужно добавить»). The follow call gets the views, the offers of the talk, and the offer that waits. Its kind `screen` can name a `view`, which opens with no screen call. | Follow turn rehearsal: a voice-only turn with the scripted follow reply `view` opens the stored scene, and the count of screen calls is 0. |
| O9 | The follow call can return `offer` and `offer_text`, also with the kind `none`. The host sends the offer text for the voice after the answer of the voice ends, by the rules of O1 to O3. | Follow turn rehearsal: the offer sounds one time after the voice answer. An unlisted or repeated view gives no offer. A new turn of the person first drops it. |

Live check of stage 2: two talks of six turns with a scripted voice and the real chat model, then one talk with the real voice.

## Stage 3: the fast «да»

One job, about 400 changed lines. It starts with a measure, and it is released only with a gain.

| Id | Requirement | Test |
| --- | --- | --- |
| M1 | Measure of stage 2: the time from «да» to a visible view, 10 runs. | The number is in the report. The stage goes on only when the median is over 1.5 s. |
| M2 | While an offer waits, the classifier question `user_command` has the value `accept`. Else it does not. | Paid wording check of the question, 36 text calls: «да», «давай», «хочу», «покажи» give `accept`. «Да, а почему небо синее?», «нет», «не надо» do not. |
| M3 | At the end of a phrase with `accept` at 0.6 or more, the host opens the view and the voice says the `opener` of the entry. No routing call runs. | Classifier rehearsal: the view opens, and the count of routing calls is 0. |
| M4 | A turn with more words after «да» goes to the routing step. | Classifier rehearsal with «Да, а почему небо синее?». |
| M5 | Gain: the median from «да» to a visible view is at least 1 s less than M1. | Paired run, 10 and 10. |

## Stage 4: paths across domains (to design)

Owner, 2026-12-02, about his promo video: the offer of another view is not enough. The visualization must go from one domain to the
next, «от например биологии к химии физике и тд - то чего обычные учителя обычно не могут показать». He records the video on his phone.

His choices of 2026-12-02:
- Path A starts at the Milky Way, goes to the Solar System and the Earth («почему небо голубое»), comes down to a leaf, then to the
  molecule and the light («Можно начать например с млечного пути, солнечной системы, земли … и спустится до листьем, и далее как ты указываешь»).
- Path B is a breath: the lungs, oxygen in the blood, why gas moves («я бы включи 1+2»).
- The views of the demo are prepared ahead as SVG and 3D («Под демо естественно надо подготовить svg и 3д визуализации»).
  So the vector kind of the store (spec 7.6) is part of this stage, not a later one.

Draft of the stops (my proposal, not yet approved by him):

| Path | Stop | Domain | View | State |
| --- | --- | --- | --- | --- |
| A | The Milky Way, with our place in it | Astronomy | 3D scene | New. The base has a picture |
| A | The Solar System | Astronomy | 3D scene | Stage 1 |
| A | The Earth | Astronomy | 3D scene | Stage 1 |
| A | Why the sky is blue | Physics | SVG with steps | New |
| A | A leaf, cut through | Biology | SVG with steps | New. The base has leaf pictures |
| A | A leaf cell with its green grains | Biology | 3D scene | New |
| A | The chlorophyll molecule | Chemistry | 3D scene | New. It needs real atom places |
| A | Which light the leaf takes | Physics | SVG chart | New |
| B | The lungs in a breath | Biology | SVG with steps | New. The base has a picture and a ready screen |
| B | Oxygen goes into the blood | Biology | 3D scene | New |
| B | The heme that holds oxygen | Chemistry | 3D scene | New. It needs real atom places |
| B | Why gas moves | Physics | 3D scene | New |

New prepared views: 6 scenes and 4 SVG views. Idea to check with him: the two paths meet, because chlorophyll and heme have the same
kind of ring with a different metal in the middle (magnesium and iron).

The design is `docs/superpowers/specs/2026-12-02-paths-design.md`, approved on 2026-12-02. It corrects two stops of the table above (a leaf cut through
is a rendered picture with steps, and the lungs screen exists) and adds the stop of the two rings side by side. Its stages:

- 4a, the mechanism: the kind `path`, the next stop among the views, the move between stops, the `code` reference of a scene, and
  the head `picture` in a stored plan. About 1200 changed lines. It needs stage 2.
- 4b, the content: 7 scenes, 2 SVG screens, 1 picture screen, 2 path entries. About 3000 lines. It needs only stage 1, so its job
  runs beside stage 2.
- 4c, the video: the lines, the ElevenLabs voice samples, the owner's recording on his phone, and the edit.

Stage 3 (the fast «да») is built before the video by the owner's approval. Its measure M1 stays as a number for the report and no
longer decides whether the stage is built.

## Order (owner, 2026-12-02: «давай сначала сделаем все пререквизиты, сделаем релиз, и запишем видео»)

No release for each stage. All parts that the video needs are built first, then one release, then the owner records the video.

1. Stage 1 (stored scenes): one job, in build.
2. Two jobs at the same time after stage 1, with no shared file:
   - The voice mechanism: stage 2 (offers, also in a turn that the voice answers alone), stage 3 (the fast «да»), and stage 4a (paths).
     One job of about 3000 changed lines, since the three parts change the same routing and bridge code.
   - The content of the demo: stage 4b, about 3000 lines.
3. Integration of both, the look gate with the owner (device pictures of each view and of one walk of each path), and one release.
4. Stage 4c: the lines, the ElevenLabs voice samples, the owner's recording on his phone, and the edit.

A job starts from `origin/main`. So the finished work of a step must be on main before the next jobs start, with the owner's word for
each push, and with no release.

## Execution

- Each stage is one Opus job in its own worktree. It owns the stage to the end: the failing tests, the code, its test run, its fixes,
  and a report of at most 40 lines. Codex writes routine code inside the job when the Codex CLI is ready. It runs no test and makes no commit.
- The main session reviews each diff itself, sends one fix list, runs the commit gate, and asks the owner for the word to push and release.
- Stage 1 starts when Alpha 40 is on `origin/main`. Stage 2 starts after the release of stage 1. Stage 3 starts after the release of stage 2.
- Target: about 1 hour for 1000 changed lines. A stage that takes more than three times its target stops with a report of the cause.
