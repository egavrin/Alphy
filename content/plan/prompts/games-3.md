Build the task template `type`: the child types a number with keys of the screen, and the screen checks it. The result is one pull request to `main` of this repository, for the look of the owner.

Follow `content/plan/prompts/games-1.md` in each point: what to read first, the hard limits of the build, tests first, the model check, the look sheets, the checks at the end, the limits, and the form of the pull request. This file gives only the changes.

## Context

A child of 8 to 10 calculates. No template of today takes a typed number: `collect` shows a ring for each place of its count, and `predict` gives 2 to 4 ready answers.
The plan of the band (`content/plan/fill-8-10/plan.json`) has 32 activities in 26 topics that wait for a typed answer: times tables, a written sum, a price, a perimeter, a fraction, a negative number.

## The branch

Start a new branch `games-3` from `origin/main`, after the merge of the text tiles (`prompts/games-2.md`).

## Read first, more

- `content/plan/fill-8-10/kinds.json`: the kind `type`, with its evidence and its unknowns. The build note is not tested.
- `content/plan/fill-8-10/plan.json`: the activities of the kind `type`.
- `kit/src/core.js` and `kit/src/parts.js`: the nodes, the formulas, and the actions that a keypad can use.

## What to build

1. The keys are drawn on the screen: the digits, a minus sign, a decimal mark, a clear key, and a check button. The soft keyboard of the phone does not open, so the picture and the question stay in view.
2. The model writes the question, the expression of the answer, and the lines for right and wrong. The kit calculates the answer from the expression. A wrong sum of the model must not become the right answer.
   - The expression takes whole numbers, negative numbers, decimals, and the four operations with brackets.
   - A fraction answer has two fields: the top and the bottom.
   - The typed text is equal to the answer with a point or with a comma as the decimal mark.
3. A wrong answer keeps the typed number and lets the child try again. No line blames the child.
4. A row of questions: 2 to 6 questions on one screen, one after the other, with the count of right answers at the end. This form serves the times tables.
5. The column form: a written addition, subtraction, or multiplication in columns. The child fills one digit in each place from right to left, and each carry. The kit calculates each digit and each carry. Long division is not in this stage.
6. A screen reader and a spoken press reach each key and the check button.
7. The prompt: at most 200 more input tokens. Prove with a paired run that the first picture of a request of another kind does not come later.

## Hard limits, more

- A screen with twelve keys and a column form writes many lines of the plan. Measure the largest compiled fixture against the source limit of 65536 bytes, and report the bytes of the run-time, of the largest plan, and the room that is left. If the column form does not fit, leave it out, and report the bytes.
- The layout of a written sum differs by country. Build the layout of the fixtures only, and name each other layout in the pull request.

## Tests first, more

- Fixtures: one question with a whole number, with a negative number, with a decimal, and with a fraction; a row of six questions; a column addition with two carries, a column subtraction with a borrow, and a column multiplication by one digit. Each in Russian and English.
- The faults that a repair call can correct: an expression that the kit cannot calculate, a division by zero, an answer with more digits than the field holds.
- A right answer, a wrong answer and then the right one, the clear key, a comma and a point as the decimal mark.
- Device: a real finger on the keys for one question and for one column sum, at the phone size and the fold size.

## The model check (paid)

- A request set of about 24 requests of ages 8 to 10: 16 that must give `type`, and 8 that must not.
- The sets of the earlier game stages must hold with the final prompt.
- Budget: at most 400 calls of `kit/modelcheck.js` in all, with `STOP_AT` set.

## The pull request

Open one pull request to `main` with the title "Add the task template type".
