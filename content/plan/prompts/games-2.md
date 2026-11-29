Give the game templates `quiz` and `place` tiles with a text: a word or a number in place of a picture. Add the kind `situation` to `quiz`. The result is one pull request to `main` of this repository, for the look of the owner.

Follow `content/plan/prompts/games-1.md` in each point: what to read first, the rules for both templates, the hard limits of the build, tests first, the model check, the look sheets, the checks at the end, the limits, and the form of the pull request. This file gives only the changes.

## Context

A child of 8 to 10 reads. Most tasks of that age have words and numbers, not pictures: put centuries in order, sort words into parts of speech, join a fraction to its decimal.
The plan of the band (`content/plan/fill-8-10/plan.json`) has 120 activities in 72 topics that wait for a text tile. With the game templates of today, 16 of the 109 topics of the band have two tasks that the screen checks. With text tiles the count is 61.

## The branch

Start a new branch `games-2` from `origin/main`, after the merge of the game templates.

## Read first, more

- `content/plan/fill-8-10/kinds.json`: the form `text-tiles` and the kind `situation`. Their build notes are not tested: prove each one with a test.
- `content/plan/fill-8-10/plan.json`: the activities whose `waits` holds `kind:text-tiles` or `kind:situation`.
- The game templates on `main`: `kit/templates/quiz.*` and `place.*`, with their tests and their section of `kit/README.md`.

## What to build

1. A text tile. An item line of `quiz` and of `place` takes a short text in place of the id of a picture. The tile draws the text in the middle, in a size that fits the tile.
   - A text has at most 16 characters, and at most 12 with 5 or 6 tiles. A longer text is a fault that a repair call can correct.
   - One screen can mix picture tiles and text tiles.
   - A group, a place of an order, and a partner of a pair can have a text too.
   - Each kind of both templates works with text tiles: `pick`, `odd`, `compare`, `next`, `sort`, `order`, and `pairs`.
   - A text from right to left and a text of wide characters fit their tile. Use the width rule of the reading screen if it is on `main` (`unitWidth`), and the rule of the name chips if it is not.
2. The kind `situation` of `quiz`. The child hears a short situation and taps one of 2 or 3 actions, each a text tile.
   - Each action has its own reply. The caption shows the reply of the tapped action.
   - The screen has a safe action or none. With a safe action, that tile gets the mark of a right answer. With none, no tile gets a mark of right or wrong.
   - No reply blames the child. A reply of a risk names a trusted adult.
3. The prompt: at most 150 more input tokens. Prove with a paired run that the first picture of a request of another kind does not come later.

## Hard limits, more

- Measure the largest compiled fixture of each template with text tiles against the source limit of 65536 bytes. Report the bytes of the run-time, of the largest plan, and the room that is left.
- No sound in this stage.

## Tests first, more

- A fixture of each kind with text tiles at two levels, in Russian and English, and one fixture in a script from right to left.
- The faults of a text tile: a text that is too long, an empty text, two tiles with one text.
- `situation`: a screen with a safe action and a screen with none, a tap on each action, the reply of each.
- Device: a real finger on a text tile of `quiz` and a full round of `place` with text tiles, at the phone size and the fold size.

## The model check (paid)

- A request set of about 24 requests of ages 8 to 10 from the plan of the band: 16 that must give a game with text tiles or a situation, and 8 that must not.
- The sets of the game templates must hold with the final prompt.
- Budget: at most 400 calls of `kit/modelcheck.js` in all, with `STOP_AT` set.

## The pull request

Open one pull request to `main` with the title "Add text tiles and situations to the game templates".
