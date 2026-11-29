# The content base: build plan

**Goal:** the app finds ready pictures, sounds, and screens at a request, and new content is added as files with no change of code.

**Spec:** `docs/superpowers/specs/2026-11-29-visual-base-design.md` (approved by the owner on 2026-11-29: «С первой по четвертую, то, что вижу, отлично. Все, давай, делай.»).

**Base:** `7f103f6` (Alpha 26). **Worktree:** this one (`worktree-app-file-parts`).

Each job is one large unit for one Opus subagent: its failing tests, its code, its documents, its test run, and its fixes.
The main session reviews each diff, runs the commit gates (Slopo, architecture scan), and makes each commit. No job commits or pushes.
The fill of content is not a job of this plan: a fill agent (Codex or a different one) does it from `content/GUIDE.md`.

## Global constraints

- To add an entry is to add one folder with `entry.json` and its file, and to run `bun content/build.js`. No job may add a rule, a list, or a code line that names one entry or one topic.
- The kit bundle holds no catalog of entries. The app reads `index/catalog.json` and the files that it names.
- The games of the prepared curriculum (the other worktrees and `outputs/alphy-preschool-35`) are a different work of the owner. No job uses or changes them. A job may read the pack's `curriculum/*.json` as the seed of the plan.
- A thing of the base runs as a generated thing runs today: the kit compile, the checks of the host, and the sandbox. No new safety scheme.
- The first picture of a screen comes no later than in Alpha 26: the search keeps its wait of 150 ms, and no job adds a network call to the path of a request.
- No job runs `kit/modelcheck.js` or a paid picture or sound call without a budget that the main session states. No key is written to a file, a log, or a report.
- Device tests run only on `emulator-5596`. No install on a physical phone. Each `gradlew` call has the prefix `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=/opt/homebrew/opt/openjdk@17`.
- No compatibility code for earlier Alpha versions (`AGENTS.md`). A stored app of a person that names a library object of today still opens after the move (its name stays an id of the base). No stored data of a person is deleted.
- Documents and comments follow the controlled English of the repository documents.
- The look is a gate: real pictures at the phone size and the fold size, in both themes, before a release.

## Job C1 (stage 1): the base, the index, the search, and the template `show`

Requirements:

- C1.1. The folder `content/` with `entries/AREA/TOPIC/NAME/entry.json`, the schema of an entry (`content/schema/entry.schema.json`), and the fields of spec section 4. The kinds are `picture`, `sound`, and `screen`. Job C1 builds the checks and the app path of `picture`. It builds the schema of all three.
- C1.2. `bun content/build.js`: it checks each entry (the schema, the id against the folder, the file, the limits of the kind), sets `checked` or prints the fault with the path, and writes `content/index/catalog.json` (each checked entry with the hash and the size of each file and the format version), `content/index/coverage.md`, and review sheets as HTML pages in a directory outside Git. It copies the index and the files of the checked entries into the assets of the app. A second run with no change writes the same bytes.
- C1.3. The library of today moves into the folder: the 20 ready pictures and the 8 vector figures become entries with their names, words, lines, boxes, and parts. `kit/library/objects`, `kit/src/catalog.js`, and `assets/library` go. Each scene that the check sets and the fixtures hold draws as before (the golden check and the look tests).
- C1.4. The kit bundle holds no catalog. The host gives the kit, with each compile and each preview, the descriptions of the entries that the text names and of the candidates of the request. A stored screen compiles again from its own text and the index, with no request.
- C1.5. One search over the index (`semantic/`): the vector of the request ranks the search texts of all entries. It gives the best entries of each kind (the counts are constants beside the 24 of today) inside the wait of 150 ms. The index may hold ready vectors with the signature of the model, and the phone takes them when the signature is its own. Else the phone makes and keeps them, as today.
- C1.6. Two measurements, with their numbers in the report: the search time on the emulator with 10,000 generated entries, and whether a desktop run of the embedding model gives vectors that the phone accepts (the same ranks for a set of 50 requests). If the desktop run is not possible in one hour of work, report it and keep the vectors of the phone.
- C1.7. The template `show`: one picture entry that fills the large picture card of stage A (the picture covers the card and keeps its ratio), one source line under the picture when the entry has a credit or a link, and a caption as in stage A under it. A cut-out picture stands on the tint of the card. It is a ready plan with a line table, and the engine gets no line that names it. A reply names the entry by its id.
- C1.8. The model gets the candidates under the request as short lines (the id, the kind, the line). The template prompt tells when `show` fits: the person asks what a thing looks like, or the answer is one thing that the base has. With no fitting entry the model writes a screen as today.
- C1.9. The stand: a tuning set and a held-out set of requests of small children about animals and other things of the base, in Russian and English, and a report command that gives for each request the found entries, the selected template and entries, the time, and whether the right entry was found and was used.
- C1.10. `content/GUIDE.md`: how a fill agent adds a picture entry (the fields, the one style text, the size and the format, the build command and its faults), with one worked example. `kit/README.md`, `docs/voice-integration.md`, and `docs/tool-integration.md` describe the base, the index, the search, and `show`.
- C1.11. Until a fill agent adds animal pictures, the stand uses the 28 moved entries and 6 test pictures that the job makes with no paid call (plain drawn pictures are sufficient for the mechanics).

Tests:

- T1. Kit and build tests: the schema faults (each field), the id and folder rule, a deterministic index, a planned entry that stays out of the index, and the coverage counts.
- T2. A test of requirement "no code change": a new picture folder plus one build run makes the entry searchable and drawable in the kit tests and in one device test, with no other file changed.
- T3. The golden check for the scenes of today (`bun evidence/ready-plans/golden.js check`): each difference is only the new source of the catalog, and the drawings are equal.
- T4. Device tests on the phone size and the fold size: `show` with a photo and with a cut-out picture, the source line, a missing file (the entry is a name that the base does not have), and a stored screen of Alpha 26 with a library object that opens after the move.
- T5. The search tests of today with the new index, and the time test with 10,000 entries.
- T6. The model check: the stand sets and the held-out sets of Alpha 26 again, inside the stated budget. The held-out numbers of Alpha 26 hold.
- T7. Real pictures of `show` at both sizes and both themes, and of 4 scenes of today after the move.

## Job C2 (stage 2): sound, and the template `set`

- C2.1. First a test of a sound in a live talk (paid, with a stated budget): three sounds, played while the voice listens. The report says whether the voice stops or answers, and what the host must do (mute the microphone for the sound, or lower the sound). Read the test records of the missions worktree first.
- C2.2. The checks of a `sound` entry in the build command (format, length, loudness) and the play of a sound in the app: a button of a screen, and a spoken press of it.
- C2.3. The template `set`: 2 to 6 picture entries side by side, one selected, its caption, and a sound button for an entry that has a sound. It replaces the look of `items` for kinds of a thing when the base has their pictures.
- C2.4. `show` gets a sound button when its entry names a sound.
- C2.5. The guide gets the recipe of a sound (ElevenLabs), and the stand gets requests for sounds.
- Tests: the build checks of a sound, device tests of the play and of the spoken press, the layout of `set` at both sizes, the stand sets, and real pictures.

## Job C3 (stage 3): ready screens

- C3.1. A `screen` entry: a template file or an app file with its settings, checked by the build command with a clean compile and the behavior checker.
- C3.2. The model takes a screen entry as it is, or with changed lines that the kit merges by name. A screen entry with its own JavaScript is taken as it is.
- C3.3. A reused screen comes sooner than a written one of the same kind (a paired run of the stand).
- C3.4. The template prompt lists fewer templates in full where the search brings them as entries, with no loss on the held-out sets.
- C3.5. The guide gets the recipe of a screen, with three worked visualizations about animals.
- Tests: the build checks of a screen, kit tests of the take and of the merge, device tests of a taken screen, the stand, and real pictures.

## Job P4 (stage 4): the wide plan

- P4.1. `content/plan/sources.json`, `goals.json`, and `topics.json` in the shapes of spec section 9, seeded from the pack and widened with the programs of England, Canada, China, and others, for ages 3 to 10. Each goal has its locator and its link.
- P4.2. Planned entries for each topic of the ages 3 to 7: an `entry.json` with names, a line, words, and a recipe, and no file. The build command accepts them, and `coverage.md` counts them.
- P4.3. The guide is complete for the three kinds, with the order in which a fill agent walks the plan and the budget rule for paid calls.
- P4.4. A research report with the sources that it read and the choices that it made.
- The research part of P4 starts beside job C1. It writes outside the repository tree until job C1 is committed.

## Review focus

- An entry name or a topic name in a code file (a search of the diff finds it).
- A stored app of Alpha 26 that does not open after the move of the library.
- A slower first picture: a search that waits for the index load or for the vectors at the first request.
- A build command that changes a file when nothing changed.
- A picture that is cut in a wrong place by the cover rule: a head or the main thing outside the card.
