Build three small tasks for ages 8 to 10: a question on a chart or a table (`graph`), cells of a grid to shade (`shade`), and units to mark on the reading screen (`mark`). The result is one pull request to `main` of this repository, for the look of the owner.

Follow `content/plan/prompts/games-1.md` in each point: what to read first, the hard limits of the build, tests first, the model check, the look sheets, the checks at the end, the limits, and the form of the pull request. This file gives only the changes.

## Context

The plan of the band (`content/plan/fill-8-10/plan.json`) has 13 activities that read a chart, 10 that shade cells, and 11 that mark the parts of a word or of a sentence. Each kind uses a screen that the app has, and adds an answer and a check to it.

## The branch

Start a new branch `games-4` from `origin/main`, after the merge of the template `type` (`prompts/games-3.md`). The kind `mark` needs the template `read` on `main`. If `read` is not on `main`, build `graph` and `shade`, and say so.

## Read first, more

- `content/plan/fill-8-10/kinds.json`: the kinds `graph`, `shade`, and `mark`, each with its evidence and its unknowns. No build note is tested.
- `content/plan/fill-8-10/plan.json`: the activities of these three kinds.
- `kit/README.md`: the data forms `chart` and `table`, the template `cells`, and the template `read`.

## What to build

1. `graph`: the child reads a bar chart, a line graph, or a table, and taps the bar, the point, or the row that answers a question.
   - The line tables of `chart` and `table` take an answer line and the lines for right and wrong.
   - A right tap marks the bar or the row. A wrong tap marks it softly, and the child tries again.
   - The answer line names the label of the answer. It can also ask for the highest or the lowest value. The kit then finds the label from the numbers of the reply, so a wrong reading of the model does not become the right answer.
2. `shade`: the child taps cells of a grid of at most 10 by 10 to color or to clear them, and presses a check button.
   - The check is a count (12 squares, 3 of 8, 35 of 100), or a set that the kit calculates from a rule: the mirror image of a shape, a shape after a move, the multiples of a number on a hundred square.
   - A cell is large enough for a finger at the phone size. If a grid of 10 by 10 is not, lower the cap, and report it.
   - A wrong grid shows which cells are too many and which are missing.
3. `mark`: on the reading screen the child taps each unit that fits a rule, and presses a check button: the root of a word, the subject and the predicate, each noun, the stressed syllable.
   - It is a task form of `read`: an answer line, a check button, and no stepper.
   - A unit of a wrong tap gets a soft ring. A unit that the child missed gets a different ring.
   - The kit holds no word and no rule of a language. The model writes the units and the answer.
4. A screen reader and a spoken press reach each bar, each cell, and each unit, or a control beside the drawing does.
5. The prompt: at most 250 more input tokens for the three kinds. Prove with a paired run that the first picture of a request of another kind does not come later.

## Hard limits, more

- Measure the largest compiled fixture of each kind against the source limit of 65536 bytes, and report the room that is left. A grid of 100 cells with a tap region for each is the largest.
- The voice says syllables, words, and sentences. No line of `mark` asks the voice for one lone letter or sound.

## Tests first, more

- Fixtures of each kind at two levels, in Russian and English, and one `mark` fixture in a script from right to left.
- `graph`: a right tap, a wrong tap and then the right one, an answer that the kit calculates, an answer that is no label of the chart (a fault).
- `shade`: a count check, a set check of a mirror image, a clear, a grid that is too large (a fault).
- `mark`: one unit, two units of two kinds, a missed unit, a wrong unit.
- Device: a real finger for one task of each kind, at the phone size and the fold size.

## The model check (paid)

- A request set of about 27 requests of ages 8 to 10: 6 for each kind that must give it, and 9 that must not.
- The sets of the earlier game stages must hold with the final prompt.
- Budget: at most 400 calls of `kit/modelcheck.js` in all, with `STOP_AT` set.

## The pull request

Open one pull request to `main` with the title "Add the tasks graph, shade, and mark".
