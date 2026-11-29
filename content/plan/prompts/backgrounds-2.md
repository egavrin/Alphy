Make the other 21 backgrounds of the Alphy content base, and let a background fill the card of a scene. The result is one pull request to `main` of this repository.

Do this stage only after the owner accepted the look of the three sample backgrounds (`content/plan/prompts/backgrounds-1.md`). Follow his decisions on the look and on the dark theme. They are in the comments of that pull request.

## Read first

- `content/plan/prompts/backgrounds-1.md`, and the pull request of the three samples with its comments.
- `content/GUIDE.md`, the section "Backgrounds".
- `content/plan/more/backgrounds.json`: the 24 backgrounds with the ready screens and the topics that use each.
- `content/plan/more/gaps.json`, the record `backgrounds`: a picture in a scene has a size of at most 300 today, so it covers only the middle box of a wide card.
- `kit/src/library.js` (`useFault`, `useShapes`, `pictureBox`), `kit/templates/scene.js`, `kit/prompt.md`, and `content/plan/prompts/games-1.md` for the rules of a kit change: the hard limits, tests first, the paired run, the checks.

## Part 1: a background fills the card (kit, tests first)

1. A picture entry with no alpha is a background. A scene can draw it as its first shape at a size that covers the whole card, at the phone size and the fold size. A cut-out keeps its cap of today.
2. The line of a background in the list under a request says that it is a background. The model uses a background only as the first shape of a scene, and never in `show` or in `set` as a thing to look at.
3. The dark theme follows the decision of the owner on the samples: the background as it is, or under a veil.
4. The prompt grows by at most 30 input tokens. Prove with a paired run that the first picture of a request with no background does not come later. Keep the total budget of prompt tokens of `content/plan/TASKS.md`.
5. The run-time text of the kit must not grow.
6. Tests first: a kit test of a scene with a background at the phone and the fold proportions, a fault for a background in `show` and in `set`, and a device test with one capture in each theme.
7. The model check (paid): about 16 requests, 10 that must use a background of the list and 6 that must not. At most 200 calls of `kit/modelcheck.js` in all, with `STOP_AT` set.

## Part 2: the 21 backgrounds (content, paid image calls)

1. Write the entries of the 21 backgrounds of `backgrounds.json` that are not on `main`, by the guide.
2. The hard cap is 26 calls of the image API in all. Count each call before you send it.
3. Look at each background in a scene with two cut-outs of the base, in both themes, as in the stage of the samples. Put the captures on contact sheets and attach them.
4. Four backgrounds are the four seasons of one place: `spring`, `summer`, `autumn`, and `winter`. Make the three new ones so that they read as the same place as the winter sample.
5. Change no ready screen of the base in this stage. A ready screen that gets a background is a new task.

## Checks at the end, one time each

`bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js --check`, `bun test kit/test`, and on the emulator the new test, `StageReadyScreenTest`, and `StageTemplateWorkflowTest`. Each must pass.

## The pull request

Open one pull request to `main` with the title "Add the backgrounds and let a background fill the card". Its text gives the count of image calls, the contact sheets, the prompt tokens before and after with the total against the budget, the times of the paired run, the result of the model check, the test numbers, and each thing that you could not build inside the limits.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
