Write ready game screens of the Alphy content base with the game templates `quiz` and `place`, for one age band. The result is one pull request to `main` of this repository, for the look of the owner.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens. A ready screen is a checked screen in the template language of the app. The model takes it whole for a request that it fits, so the child gets a tested screen.
The study of what a child can do (`content/plan/depth/`) lists the ready games worth writing: one or two for a topic. You write the ones of one age band. The work order (`content/plan/TASKS.md`) names the band of your run, and for the band `8-10` the tiles of your run.
You make no picture and no sound, and you change no app code.

## The branch

- Start a new branch `content/ready-games-BAND` from `origin/main`, with the band of your run in its name, and the tiles for the band `8-10`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`: the fields of an entry, and all of the sections "Planned screens" and "Screen files".
- `kit/README.md`: the templates `quiz` and `place`: the lines, the kinds, the levels, and the lines for right, wrong, and done. One fixture of each kind is your model.
- `content/plan/depth/kinds.json`: the record of each kind of this task (what the child does, what the screen checks, how the kind gets harder).
- `content/plan/depth/activities.json`: the activities of each topic, for the context of its game.

## The screens

- The bands `3-5` and `5-7`: take the records of `content/plan/depth/ready-screens.json` that have the band of your run, the template `quiz` or `place`, and one of these kinds: `pick`, `compare`, `odd`, `sort`, `order`, `pairs`. The band `3-5` has 30 such records, and the band `5-7` has 41.
- The band `8-10`: take the records of `content/plan/fill-8-10/ready-games.json` with the tiles of your run. 44 records have the tiles `picture`, and 57 have the tiles `text`. A text tile holds a word or a number, in the language of its block.
- Each record gives the topic, the kind, one line of what the child does, and its pictures. A kind can need more pictures than the record names: the wrong choices of a `pick`, the second group of a `sort`. Add checked picture entries of `main` for them.
- Write for each record `content/entries/AREA/TOPIC/NAME/entry.json` and `screen.plan` by the guide: `kind` `screen`, `source.made` `written`, `names`, `line`, and `words` in `ru` and `en`, `topics` (the topic of the record, with `_` in place of `-`), `ages` from the first age of the band to at most 10, and a `recipe` that names each picture by its id.
- Choose the id by the guide: the folder of the first picture, and a name of what the child does.
- `screen.plan` has one block for `ru` and one for `en`, with the same pictures and the same right answers.
- A record stays `planned` when a picture of it is not a checked entry of `main`, or when its template cannot make the task. Name it in the pull request with its reason.

## What makes a good ready game

- Each tap has one clear right answer. A wrong choice is clearly wrong for a child of that age, and it is a thing of the same family as the right one.
- Each fact is right. Check it before you write it: which animal lays eggs, which season follows which, what a plant needs. Do not write a fact that you did not check.
- Ages 3 to 5: the game needs no reading. It has 2 to 4 pictures, and the voice asks. It uses the first level of its kind.
- Ages 5 to 7: 3 to 6 pictures. A short label under a tile is right. It uses the second level of its kind where the pictures permit it.
- Ages 8 to 10: 4 to 6 tiles, at the hardest level of the kind that the tiles permit. The child reads the question and the tiles. A number on a tile has the decimal mark of the language of its block, and a date and a unit of measure are written as that language writes them.
- The say line is one short question of at most 90 characters. The lines for right, wrong, and done are kind. No line blames the child.
- The pictures of a game look like one set: the same kind of thing, and no picture that reads badly beside the others.
- No screen asks the voice to say one lone letter or sound.

## Steps

1. Write the entries and their `screen.plan` files.
2. Run `bun content/build.js` and correct each fault that it prints.
3. Play each game to its end one time on an emulator, in Russian: one wrong tap first, then the right taps. A game that cannot end has a fault.
4. The look check, on the emulator. For each game at the phone size, in Russian and the light theme: the start, after the wrong tap, and the end. The start of each game also at the fold size, in English, and in the dark theme. Look at each capture.
5. Put the captures on contact sheets with the id of the game over each picture, and attach the sheets to the pull request. The owner judges the games by these sheets.
6. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, `bun test kit/test`, and on the emulator `StageReadyScreenTest`. Each must pass. If a test fails because of the new content, stop and name it in the pull request.

## Limits

- Write only the games of the records of your band. Make no picture and no sound, and use no paid call.
- Change only `content/entries/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`. Change no picture entry.
- Do not add a capture or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add ready games for ages 3 to 5", with the ages of your band. For the band `8-10`, add "with picture tiles" or "with text tiles". Its text gives:

- The count of games by kind, and each record that stays `planned` with its reason.
- A table of the games: the id, the kind, the question, the pictures, and the right answer.
- Each fact that you checked, with where you checked it.
- The contact sheets, and each game that you are not sure of.
- The last line of each check.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
