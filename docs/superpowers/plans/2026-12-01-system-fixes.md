# System fixes of the open faults (2026-12-01)

The owner asked for a plan that fixes the remaining problems and bugs as a system, after Alpha 36.
This plan groups each open fault by its cause, and gives one stage for each cause.
Each stage is a finished part with its own tests, push, and release.

Sources: the notes of Alpha 34, 35, and 36; the full device suite of Alpha 34
(`evidence/release-34/full-suite.log`: 2294 tests, 29 failures); the ledgers in `.superpowers/sdd/`;
the run of the unsorted failures alone on 2026-12-01 (section S0).

## 1. Open faults by cause

| Cause | Faults | Stage |
| --- | --- | --- |
| The search plan call takes search terms from the latest message only (`CloudProvider.kt` line 1096: "Never derive search terms from selected text or conversation history"; `docs/cloud-integration.md` line 83) | His chat on the phone, Alpha 36, 2026-12-01 15:05: the topic was API token prices; "Давай начнем для … антроп" searched the word alone and drew a card of the Greek root «антроп-» from ru.wikisource.org; "А для OpenAI?" drew a card of the OpenAI address from lei.bloomberg.com. Each answer said that no source was found, and still drew a card on another topic. Each answer started with «Источники не заменяют независимую проверку.» | SF |
| The device suite is not green, so a new fault hides among old ones | 29 failures of the Alpha 34 suite (S0 lists them) | S0 |
| The app shows the English text of a failure | Search error "Search returned no usable sources…" in a Russian talk; 151 `CloudFailure` sites with English text, shown as `requestError` by `ShellViewModel` | S1 |
| Each input field draws its own frame | 25 `OutlinedTextField` calls in 15 files keep the dark outline of a control (the first-start name field, settings, search); the input bar has the card look since Alpha 36 | S2 |
| The frame of a searched screen guesses its form before the decision | The frame is a table head for a plot too; its title can differ from the screen; an explain screen gets no frame; the frame leaves when the answer has no screen; the search card cuts a long question with no "…" | S3 |
| The host checks the texts that a model draws, but moves only its own texts | 57 text faults in 1902 drawn screens (text on text, faint text); a label over a line or an arrow is not detected; a label past its limit is cut inside a word | S4 |
| Typed and spoken requests take different screen paths | A typed request gets no data screen; one wording of a training-data question gets no screen (3 of 3); 4 of 10 child questions got no screen (2026-11-30, not rechecked) | S5 |
| The step clock of a screen does not follow the voice | A late follow screen comes 15 to 21 s after the question and opens on its last step; the step walk is about 1 s after the voice; a request during the narration got no reaction in 1 of 3; a moving scene has no pause when the screen has another control | S6 |
| Look choices that need his picture | A plot has the height of a chart (a third of a phone screen); a wide object is small in a diagram; the fold layout at density 520 is not done | S7 |
| The number check skips a year inside the year span of a source | A whole year inside a source span passes with no check | S3 |
| Checks that never ran | A phone (echo, the gap after an interruption, mute), the typed chat, a course with a search, the real voice on the final code | Release gate of each stage |

## 2. Stages

Each stage lists its requirements and the tests that prove them.
A stage writes its failing tests first, then the code.

### SF. A follow-up search keeps the topic (first: a main function is broken)

Evidence: `evidence/phone-2026-12-01/search-1.png` and `evidence/phone-chats-2026-11-30/s1201-1.png` to `s1201-3.png`.
The fault is in the shared provider path, so it is in the chat and in the voice mode, since the first build.

Requirements:
- The search plan call gets the earlier user-authored turns of the same conversation as context, after the current request: text only, user role only, clean provenance only, the last 4 turns at most.
  - No assistant text, no selected text, no image, and no tool output goes into the search plan call, as before.
  - The instruction: the current request names what to search; an earlier user turn supplies only the topic that the current request leaves out, such as the subject of "А для OpenAI?".
  - This changes the rule of `docs/cloud-integration.md` line 83. The spec changes with the code.
- A searched answer that reports no fitting source draws no screen. A screen of a searched answer must show the topic of the request, not another meaning of a word in it.
- An answer does not start with a general line about the sources, such as «Источники не заменяют независимую проверку.». The host writes this line, not the model: `ChatToolReply.grounded` puts `SOURCE_LIMITATION` before each searched reply (spec `docs/cloud-integration.md`, the answer paragraph). The reply loses the line; the brief of a searched app or screen keeps it.

Tests:
- A device wire test: the search plan body holds the earlier user turns, and holds no assistant turn, selected text, or image.
- A paid replay through the kit of his exact talk (3 turns) and of 6 more follow-ups of two kinds ("и для X?", "а в 2020?") in the chat and the voice mode: each search query holds the topic; no off-topic screen; no general source line. About 30 calls.
- A device test: an answer with no fitting source has no screen card.

### S0. A green device suite (main session, no model calls)

The 29 failures of the Alpha 34 suite fall in three groups (first error line of each in the log):

- **Dark device, 9 style tests** (`NativeComponentStyle` 4, `NativeHero` 3, `NativeLook` 2): each one read a dark value in a light check, such as `ff2e9c84` (dark accent) against `ff0e6b5b`. The emulator is in night mode now, and the update checks of Alpha 35 and 36 drew the dark theme. Assumption: the suite ran dark; the code is right. Test: run the 9 tests alone in light mode.
- **Device setup, 11 tests**: notifications not granted (2), the network on for a receiver test (1), the camera of the emulator (6), the video picker (2). The suite script grants only the calendar.
- **Possible product faults, 9 tests**: the course chat card (fails alone since Alpha 33), an assist intent of another app (a null value), the flute picture of the base draws 469 of 4096 pixels, the archive text of the library, a canvas session that does not close, a canvas corner of 2 dp, the date range field under the keyboard, gallery roles with no foreground pixels, and the text check of `read-3` (passes alone in the stage run).

Requirements:
- One suite script sets the device first: light mode, font scale 1, the window size of the device, every runtime permission and app operation that a test names, then runs the suite.
- A test that needs a theme sets the theme itself and restores it. No test depends on the mode that an earlier test left.
- Tests that need a real camera, a network change, or a picker run as a separate device set with their own setup.
- Each product fault gets a fix and a test, or a named entry in a short quarantine list with its reason and owner.

Tests: the full suite twice on two emulators: 0 failures outside the quarantine list.

### S1. One text path for failures

Requirements:
- A failure that reaches the person shows a text from string resources in the language of the app, selected by the code of the failure.
- The English message of `CloudFailure` stays for logs and for the model only.
- A code with no text shows one general text with a retry, never the English message.

Tests: a JVM test that each `CloudFailure` code in `app/src/main` has a string or falls to the general text; a device test of a failed search in a Russian talk that shows Russian text.

### S2. One field style

Requirements:
- One field component (`AlphaField`) draws every text input: the card color, the soft card line, the accent line when the field has focus, the error tone on an error.
- Each of the 25 `OutlinedTextField` calls uses it. `StyleSheetTest` fails on a new raw `OutlinedTextField` or `TextField` call.
- A focused field reads at 3 to 1 against the page. The idle soft line is the target look that he approved.

Tests: the `StyleSheetTest` rule; pictures of the first start, settings, search, and an automation editor, light and dark, phone and fold.

### S3. One life of a searched screen

Requirements:
- The search plan call names the coming form (table, plot, comparison, explain). The frame draws that form: a plot frame for a plot, an explain frame for an explain screen.
- The frame takes its title from the search plan, and the screen keeps that title.
- The frame stays until the decision. If the decision has no screen, the frame changes to a short "no screen" state, then leaves.
- The search card ends a cut question with "…".
- The number check checks each year inside the year span of a source.

Tests: device tests for each form and for a decision with no screen; a JVM test of the year check; one timed talk of 4 searched questions against Alpha 36 (paid: about 40 calls).

### S4. The host places model-drawn labels

Requirements:
- After a model screen draws, the host moves each model label that sits on a text, a line, or an arrow, or that is faint, by the same rules as its own texts: shift, flip side, or a leader line.
- A label past its limit is cut after a whole word, never inside a word.
- The text check counts a label over a line or an arrow.
- Spacing limits, from the house style of github.com/bybit-exchange/svg-diagram (MIT; his choice on 2026-12-01: «Yes, add to S4»). The values are for a 12-unit label font and scale with the font size of the label:
  - A label keeps 10 units from a straight line and 15 units from a curve. On a curve that goes down, the label goes above it; on a curve that goes up, below it.
  - An arrow starts 5 units clear of its source and ends 11 units short of its target.
  - A box that holds text is at least the font size × 3 high for one line, plus the font size × 1.5 for each next line.
  - The host checks the width of a label against a width table before it places the label. The table has a Cyrillic column (the source has only Latin and CJK).
  - If the stored screens show that a limit does not fit the phone sizes, the builder changes it and states the reason in the report.

Tests: the 1902 stored drawn screens as a fixture set: the count of faults falls from 57 to 0, or each one left has a named reason; pictures of 10 screens that had faults, light and dark.

### S5. One screen decision for typed and spoken requests

Requirements:
- A typed request and a spoken request reach the same screen decision and the same forms, the data screen included.
- One behavior check set (AGENTS.md "Generated behavior checks") holds the questions of the faults above, with the expected screen kind for each.

Tests: the check set runs through the shared generation path with an app workflow and a game workflow (paid: about 60 calls); the training-data wording and the 10 child questions get a screen.

### S6. The step clock follows the voice

Requirements:
- The step of a screen changes when the played sound reaches the text of that step. The app marks the received audio at each caption piece and changes the step when its playback position reaches the mark.
  - Known facts: a caption piece arrives 0.1 to 0.5 s before its sound, and its `start_ms` varies by 0.7 to 1.2 s, so the caption time alone is not exact.
  - Assumption: the received-audio mark is within 0.3 s of the sound. Test it with the probe before the build.
- A late screen opens on the step that the voice says now, not on the last step.
- A spoken request during the narration stops the narration and gets an answer.
- A moving scene gets a pause control when the screen has another control.

Tests: the voice-path probe with a scripted voice and the real chat model (no voice cost); device tests of a late screen and of a request during the narration; one live talk on a phone before the release.

### S7. Look choices (his picture first)

For each item, show him two target pictures and build only his pick: a plot of 1/2 or 2/3 of the phone height; a minimum size for a wide object in a diagram; the fold layout at density 520.

## 3. Order and jobs

| Order | Stages | Who | Size | Paid calls | Release |
| --- | --- | --- | --- | --- | --- |
| 1 | SF | Main session | About 200 lines | About 30 | Alpha 37 |
| 2 | S0 | Main session | Tests and the suite script | 0 | None (tests only) |
| 3 | S1 and S2 | One job | About 600 lines | 0 | Alpha 38 |
| 4 | S3 and S4 in parallel (no shared file: S3 in cloud and shell, S4 in the kit and the drawing host) | Two jobs | About 1500 lines each | About 40 for S3 | Alpha 39 |
| 5 | S5 | One job | About 1000 lines | About 60 | Alpha 40 |
| 6 | S6 | Probe in the main session, then one job | About 800 lines | 0 (scripted voice), one live talk | Alpha 41 |
| any | S7 | Main session draws the pictures; a job builds his picks | Small | 0 | With the next release |

Each release: the owner tests of the changed code, pictures in light and dark at phone and fold size, the update check, and the full suite after the publish.

Decisions for the owner:
- The order above.
- SF: earlier user turns of the same conversation may supply the topic of a search query (a change of the privacy rule of the spec; assistant text and selected text stay out). Approved by the owner on 2026-12-01 («это надо разрешить»).
- S2: the idle field keeps the soft line of his target, and a focused field gets the 3 to 1 accent line.
- S7: his picks from the pictures.
- The paid budgets above.
