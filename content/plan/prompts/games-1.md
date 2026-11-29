Build the first mini-games of Alphy: a family of game templates that the model fills in a few lines. The result is one pull request to `main` of this repository, for the look of the owner.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. A child asks or talks, and the model answers with a screen from a ready template in 1 to 4 seconds.
The base of pictures is large now. What a child can do with it is small: of the typical requests of ages 3 to 7, under 10% give a task with a check, and most topics have no task (`content/plan/README.md`). The work lists name what is missing most (`gap_tags` in `content/plan/fill-3-5/plan.json` and `content/plan/fill-5-7/plan.json`): sort into groups, pick the right one, put in order, join pairs.
The owner wants a generator of mini-games: ready frames for different situations that the model fills with pictures of the base. His wishes: bright, harder than two or three buttons, also for small children, with logic and with the recognition of shapes and images.
This stage builds the frame and the first two kinds. The next kinds come after the owner accepted the look.

## The branch

- Start a new branch `games-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main`, run `bun kit/build.js` and `bun content/build.js` again, and run the checks again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`: one behavior checker, scenarios bound to real controls, named games only in regression fixtures.
- `kit/README.md`: the ready plans and the line tables, the task templates `collect` and `predict` (how a screen checks a thing today), the template `set` (tiles of pictures, the tap regions of a drawing), the template `read` if it is on `main`, the preview rule, the template prompt, the budget.
- `kit/templates/set.js`, `set.plan`, `collect.js`, `predict.js`, `kit/src/drag.js` (a tap in a region sets a value), `kit/prompt.md`, `kit/modelcheck.js` (how a paid check runs), `kit/test/set.test.js`, and `app/src/androidTest/java/com/alpha/assistant/ui/StageSetTest.kt` (a real finger on a tile).
- `content/plan/fill-3-5/plan.json` and `content/plan/fill-5-7/plan.json`: the requests and the gaps that the games must serve.

## The two kinds of this stage

1. `pick`: find the right picture. 3 to 6 pictures of the base in tiles, and one question. The child taps a tile. A right tap marks the tile and ends the round. A wrong tap marks the tile softly, and the child tries again. It serves "which one is the …", "which one does not belong" (the odd one out), and "find the one that …".
2. `sort`: put pictures into groups. 4 to 8 pictures of the base and 2 or 3 groups with a name and a color. The child taps a picture and then a group. A right place keeps the picture in the group. A wrong place sends it back softly. The round ends when each picture is in its group.

For both kinds:

- The model writes few lines: the first line with the title, one line for each picture with its entry id and its short label, the groups or the right answer, the say line, and the lines that the voice or the caption gives for right, wrong, and done. Follow the form of `set`, `collect`, and `predict`.
- A level makes one kind harder with no new code: more pictures, closer pictures, a rule of two features. The model chooses the level from the age in the request.
- A child of 3 to 5 cannot read. The game works with pictures, colors, taps, and the voice. A label under a tile is optional.
- The end of a round is bright with what the kit has: the colors of the palette, large pictures, a clear mark of a right answer, and a short motion of a reward (stars or a jump of the tiles). No screen blames a wrong tap.
- A screen reader and a spoken press must reach each choice. Keep a control beside the tap, as `set` keeps its choice, or state how the voice plays the game.
- The voice says syllables, words, and sentences, never one lone letter or sound.
- Nothing in the kit or in the prompt text is of one language.

## Hard limits of the build

- The run-time text of the kit must not grow. It is in the source of each stored screen, and the largest test screen has about 344 bytes of room under the source limit of 65536 bytes (`kit/test/budget.test.js`). Build the kinds as ready plans and line tables on what the run-time has: the tap regions of a drawing, formulas, `visible=`, actions of a field, the check of `collect` and `predict`. If a kind cannot work so, stop that kind, and report the smallest run-time change with its bytes and one way to make room. Do not raise a limit.
- No host code change is expected. If one is necessary, report it with its size before you build it. Cap: 60 lines.
- No sound and no music in this stage. In a voice talk a sound from the speaker closes the microphone for its time, and the choice between effect sounds and music is with the owner.
- The prompt grows as little as possible: at most 300 more input tokens for both kinds. The first picture of a request of another kind must not come later: prove it with a paired run of set A of `kit/modelcheck.js`, at most 0.1 s.

## Tests first

- Kit: fixtures for each kind at two levels, in Russian and English. Tests: the compile with no fault; each fault that a repair call can correct (no picture, one picture only, an id that the base lacks, a right answer that is no picture of the list, a picture with no group); a right tap, a wrong tap, a tap after the end; the end state; no tile moves when a later line of the reply comes (`test/template-grow.test.js`); the budget.
- Device: a new test class with a real finger, as `StageSetTest`: a right and a wrong tap of `pick`; a full round of `sort`; the layout at the phone size and the fold size.
- The golden check of the stored test screens: record it before your change, and explain each difference at the end. No screen of another template may change.

## The model check (paid)

- A new request set of about 28 requests: 20 that must give a game (Russian and English, ages 3 to 7, from the requests and the gaps of the two work lists), and 8 that must not (a picture set, a scene, a count, a reading request).
- Pass: the right kind for each request, no fault at the first call for 90% of the game replies, and each picture id of a reply is an entry of the search result.
- Run the held-out sets A and B with the final prompt too: no fall of the kind and of the entry use.
- Budget: at most 400 calls of `kit/modelcheck.js` in all. Set `STOP_AT` to the count of the call counter of your worktree plus 400. The key comes from `OPENAI_API_KEY`. Do not print it, and do not write it in a file.

## Look sheets, for the owner

- On an emulator: each fixture at the start, after a wrong tap, after a right tap, and at the end, at the phone size and the fold size, in the light theme; the end of each kind in the dark theme. Put them on contact sheets with the file name over each picture, and attach the sheets to the pull request. Look at each one, and correct each fault first.
- The owner judges the games by these sheets. A game that looks like a form with buttons fails.

## Checks at the end, one time each

`bun test kit/test`, `bun content/build.js --check`, `bun kit/build.js --check`, the golden check, and on the emulator the new class, `StageSetTest`, `StageReadyScreenTest`, `StageTemplateWorkflowTest`, `AppFileProofTest`, and `AppFileLookTest`. Each must pass. Run a failed test alone one time before you examine it, and write the load of the computer beside a test with a time limit.

## Limits

- Change the kit (`kit/`), its written files (`app/src/main/assets/appfile/`, the test assets that `bun kit/build.js` writes), the new device test class, and the documents `kit/README.md` and `kit/prompt.md`. Change no file of `content/`.
- No compatibility code for earlier versions. No deletion of stored data of a person.
- Documents and comments in the plain English of the repository documents. No name of this task in a comment.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add the game templates pick and sort". Its text gives:

- What the model writes for each kind, with one example each.
- The run-time bytes before and after, the prompt tokens before and after, and the times of the paired run.
- The result of the model check: each set with its numbers and the calls used.
- The test numbers, and each test that you did not run.
- The look sheets.
- Each thing that you could not build inside the limits, with its reason.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request. Do not start the next kinds before the owner accepted this pull request.
