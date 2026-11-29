Make three sample backgrounds for the Alphy content base, for the look of the owner. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens.
Each picture of the base is one thing on a clear ground. The base has no scene to put the things on, so a ready screen draws its ground from flat shapes: a green band for grass, a gray band for a road. The owner wants background pictures.
A background is a new kind of picture with a new look. So this stage makes three samples and shows them in real scenes. The other backgrounds wait for the word of the owner on these three.

## The branch

- Start a new branch `content/backgrounds-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`, all of it: the entry, the one style text, a cut-out and a photo, the generator, the build.
- `content/plan/more/backgrounds.json`: the 24 backgrounds, the draft of the style text of a background (`style_draft`), the rules, and the notes on the light and the dark theme.
- `content/plan/more/gaps.json`, the record `backgrounds`: what the kit does with a picture in a scene today.
- `content/pictures.js` and `kit/test/pictures.test.js`: the generator asks for a clear ground today.
- A ready screen with a ground of flat shapes as the model of a scene: `content/entries/space/sky/day_parts/`.

## The task

1. The style text of a background. Add a section "Backgrounds" to `content/GUIDE.md` with a second style text. Start from `style_draft`. A background is soft and low in contrast. It has no main thing, no animal, no person, no text, no letter, no digit, no sign, and no flag. Its middle and its lower middle stay calm, because a scene puts its things there.
2. The generator. A background has no clear ground. Give `content/pictures.js` a way to make a picture with an opaque ground and the style text of a background, and to convert it with the command of the guide for a picture with no alpha. Write the test first in `kit/test/pictures.test.js`. Change nothing for a cut-out.
3. The entries. Write three picture entries by the guide, in `content/entries/world/backgrounds/NAME/`: `world.backgrounds.forest_floor`, `world.backgrounds.desert`, and `world.backgrounds.winter`. Take the names, the line, and the topics of each from `backgrounds.json`. `ages` are from 3 to 10.
4. The pictures (paid image calls). The hard cap is 6 calls of the image API in all. Count each call before you send it. The key comes from `OPENAI_API_KEY`. Do not print it, and do not write it in a file.
5. Build. Run `bun content/build.js` and correct each fault that it prints. If the build refuses a picture with no alpha, correct the check with a test, and say so in the pull request.
6. The look, on an emulator. For each background, write one scene as a plan file outside Git: the background as the first shape at the full size of the drawing, bands of a near color past its sides where the card is wider, and two cut-outs of the base in its calm place. Use these pairs: a hedgehog and a fox on the forest floor, a camel on the desert, and a snowman and a hare on the winter scene. If a picture is not in the base, use one that fits.
   - Capture each scene at the phone size and the fold size, in the light and the dark theme.
   - In the dark theme, capture two forms: the background as it is, and the background under a veil in the surface color of the theme (`backgrounds.json`, `on_the_theme`).
   - Put the captures on one contact sheet with the name over each picture, and attach it to the pull request.
7. Look at each capture. A background fails when a cut-out does not read on it, when it has a main thing of its own, when it holds a text or a sign, when the seam to the side bands shows clearly, or when it is brighter than the card in the dark theme. Make a failed background again inside the cap.
8. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, and `bun test kit/test`. Each must pass.

## Limits

- Make only the three backgrounds. Write no ready screen entry.
- Change `content/entries/world/backgrounds/`, `content/GUIDE.md`, `content/pictures.js`, `content/build.js` if the build needs it, `kit/test/pictures.test.js`, the content test if the build changes, and the files that the two build commands write. Change no kit code, no prompt text, and no file of `content/plan/`.
- Do not add a PNG file, a capture, or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add three sample backgrounds". Its text gives:

- The style text of a background, and what you changed from the draft.
- The count of image calls, and each background that you made again with its reason.
- The contact sheet, and one line for each background on how the cut-outs read on it in each theme.
- Your view of the two dark forms: as it is, or under a veil.
- The seam to the side bands: where it shows.
- The last line of each of the four checks.

The owner judges the look by the contact sheet. A reviewer answers with one fix list as a comment. Correct that list in the same pull request. Do not make more backgrounds before the owner accepted these three.
