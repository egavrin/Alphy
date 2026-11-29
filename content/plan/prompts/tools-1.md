Write the first visualizations made with code for the Alphy content base: ready screens with a control that a child moves. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. A ready screen is a checked screen in the template language of the app. The model takes it whole for a request that it fits.
Many topics of numbers and measures need a thing that a child can change: a number line, a clock, a balance. A picture cannot do that. Today the model draws such a screen from free shapes at request time, which is slow and differs from request to request.
You write 14 such screens as ready screens. Each one uses a template of today (`scene`, `collect`, `predict`) with a slider, a choice, or steps, and shapes that follow the control by a formula. You change no app code.

## The branch

- Start a new branch `content/tools-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`: the fields of an entry, and all of "Planned screens" and "Screen files".
- `kit/README.md`: the template `scene` (a slider, a choice, steps, shapes that read `$/v` and `$/t`, motion), the task templates `collect` and `predict`, the shapes of a drawing, the formulas, the budget of one reply.
- Two ready screens as models: `content/entries/space/sky/day_parts/` (a ground and a sky from kit shapes, things that move by step) and `content/entries/body/outside/five_senses/`.
- `content/plan/topics.json` and `content/plan/goals.json`: the topics and the goals that each screen serves.

## The screens

Each id is `math.tools.NAME`. Each screen has blocks for `ru` and `en`. Each one serves the topics of its row (write them in `topics` with `_` in place of `-`).

| Name | Template | What the child changes, and what the screen shows | Topics |
| --- | --- | --- | --- |
| `number_line_10` | `scene`, slider 0 to 10 | A point jumps along a line of 0 to 10. The number under the point is large, and that many dots stand above the line. | `numbers.counting-to-10`, `numbers.more-fewer` |
| `number_line_20` | `scene`, slider 0 to 20 | The same line to 20, with the ten marked, and the dots in two rows of ten. | `numbers.counting-to-20`, `numbers.add-subtract-20` |
| `ten_frame` | `collect` | The child fills a frame of ten places to a given count. | `numbers.counting-to-10`, `numbers.number-bonds` |
| `number_bonds` | `scene`, slider 0 to 10 | Ten balls in a row. The slider moves the cut: the balls left of it have one color and the balls right of it another, with both counts large. | `numbers.number-parts-early`, `numbers.number-bonds` |
| `tens_ones` | `scene`, slider 10 to 99 | Rods of ten and single cubes for the number of the slider, with the number in digits. | `numbers.numbers-to-100` |
| `clock_hours` | `scene`, slider of whole and half hours | A round clock face with 12 marks. The two hands follow the slider. | `numbers.clock-calendar` |
| `week_days` | `scene`, steps | Seven boxes in a row for the days of a week. The step marks one day, and the say line names it with the day before and after. | `numbers.clock-calendar`, `numbers.time-of-day` |
| `halves_quarters` | `scene`, choice | A circle and a square: whole, two halves, four quarters. One part is marked. | `numbers.halves-quarters` |
| `ruler` | `scene`, slider | A pencil lies on a ruler with whole units. The slider changes the length of the pencil, and its end stands at a number. | `numbers.measuring`, `numbers.compare-size` |
| `balance` | `scene`, slider | A balance with a fixed weight on the left pan. The slider changes the weight on the right pan, and the beam tilts to the heavy side or stands level. | `numbers.measuring`, `numbers.more-fewer` |
| `shapes_2d` | `scene`, choice | Circle, square, triangle, rectangle. The choice shows one shape large and marks its sides and its corners with their counts. | `numbers.shapes-early`, `numbers.shapes-2d-3d` |
| `turns` | `scene`, choice | An arrow on a round base: a quarter turn, a half turn, a whole turn, to the left or to the right. The arrow moves to its new place. | `numbers.directions-turns`, `numbers.position-words` |
| `pattern_next` | `predict` | A row of colored shapes with a rule (two or three shapes in turn). The child picks the shape that comes next, and the run shows it. | `numbers.patterns-early`, `numbers.patterns-sequences` |
| `thermometer` | `scene`, slider | A thermometer whose column follows the slider, with a ground that is snow, grass, or hot sand for the cold, the mild, and the hot part. No number of a country scale is needed: marks only. | `world.weather-seasons`, `world.heating-cooling` |

## What makes a good screen

- The thing that the child moves changes the picture at once and clearly. A number that changes is large.
- The say line of the screen is one short sentence that a child understands, at most 90 characters. No screen asks the voice to say one lone letter or sound.
- Words in a picture: digits and the names of the days are right for these screens. Each word of a block is in the language of that block.
- Each fact is right: a clock has 12 marks, a week has 7 days, a square has 4 sides and 4 corners.
- The colors come from the palette of the template. The screen reads in the light and the dark theme.
- A screen stays inside the budget of one reply (`kit/README.md`, "Budget and colors"). If a screen passes it, make it simpler.

## Steps

1. Write the 14 entries and their `screen.plan` files by the guide.
2. Run `bun content/build.js` and correct each fault. A screen that the templates of today cannot make stays `planned`: name it in the pull request, and say what is missing.
3. Do the look check of the guide on an emulator: each screen at the phone size and the fold size, in Russian and English, in the light and the dark theme, with the control at its first value, its last value, and one value between. Look at each capture.
4. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, `bun test kit/test`, and on the emulator `StageReadyScreenTest`. Each must pass.

## Limits

- No paid call. No picture and no sound.
- Change only `content/entries/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`.
- Do not add a capture or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add ready screens with a control for numbers and measures". Its text gives the 14 screens with their status, what the control changes in each, each screen that stays `planned` with its reason, the count of captures that you looked at, and the last line of each check.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
