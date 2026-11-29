Fill batch 4 of the Alphy content base for ages 3 to 5. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures and ready screens. The model finds an entry by search at request time. You add entries and their files. You change no app code.
Batch 1 is on `main`: 43 pictures and 2 ready screens. Use its entries as the model of the form and of the look.

## The branch

- Start a new branch `content/fill-3-5-batch-4` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again.
- The generated files (`content/index/`, `app/src/main/assets/content/catalog.json`, and the files that `bun kit/build.js` writes) differ between the batches. After each rebase, write them again with the two build commands. Do not merge them by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`, all of it: the fields of an entry, the one style text, the generator, the parts, the ready screens, the build.
- `content/plan/README.md`, then `content/plan/fill-3-5/pictures.json` (the pictures with `"batch": 4`) and the records of `content/plan/fill-3-5/plan.json` that use them.
- Entries of batch 1 as a model: `content/entries/world/household/cup/entry.json`, and `content/entries/world/transport/car/entry.json` for `parts`.

## The task

1. Picture entries. For each of the 14 pictures with `"batch": 4`, write `content/entries/AREA/TOPIC/NAME/entry.json` by the guide:
   - `status` `planned`, `kind` `picture`, `source.made` `image model`.
   - `names`, `line`, and `words` in `ru` and `en`. Start from the names of the work list. Put the word that a small child says first.
   - `topics`: the topic ids of the work list, with `_` in place of `-`.
   - `ages`: from 3 to the last age at which the picture is useful, at most 10.
   - `recipe`: start from the `line` of the work list. Name the whole thing, its view, and the parts that must be in view. A picture has one thing, no text, no letter, no digit, and no logo.
   - `people.jobs.police_officer` has a plain uniform with no text and no badge sign. `people.jobs.firefighter`, `people.jobs.driver`, and `people.jobs.teacher` have no text and no letters.
   - `people.family.baby` is a baby of about 1 year that sits.
2. Pictures of people. Each of the 14 pictures of this batch is a person: 6 of a family, 7 jobs, and `people.children.child_back`. The owner accepted the look of the three people of batch 1 (`people.family.mother`, `people.jobs.doctor`, `people.children.wave`). Open these three pictures first. Each new person follows them: a soft 3D figure in the style of the base, the whole figure in view, a front view, friendly, plain clothes with no text. The members of the family look like one family with `people.family.mother`. A job shows its clothes and one tool of the work list.
3. Dry run. Run `bun content/pictures.js --dry` and read each prompt. It makes no call.
4. Pictures (paid image calls). Read the call counter `evidence/content/picture-calls.json` of your worktree. If the file is not there, the count is 0.
   The hard cap of this task is 20 calls more than that count. Run `bun content/pictures.js --limit 14 --cap COUNT_PLUS_20`.
   The script reads `OPENAI_API_KEY` from the environment. Do not print the key, and do not write it in a file.
5. Build. Run `bun content/build.js` and correct each fault that it prints.
6. Look at each picture on a light, a dark, and a white ground. The picture set draws each picture on a white tile. A picture fails when the thing is cut, when it shows more than one thing, when it has text, when it is the wrong thing, when it does not read on one of the three grounds, when a hand or a foot has not exactly five fingers or toes, or when it is not right for a child of 3 to 5 years. Make a failed picture again by the guide, inside the cap. If the cap is reached, set the entry back to `planned` and name it in the pull request.
7. Parts. `people.children.child_back` needs the parts left hand and right hand. Add `parts` with a label point and a ring for each, by the section "Parts" of the guide.
8. Ready screens. Write no ready screen in this batch, and start no emulator.
9. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, and `bun test kit/test`.
   Each must pass. If a test fails because of the new content, stop and name it in the pull request.

## Limits

- Make only the 14 pictures of batch 4.
- Make no sound.
- Change only `content/entries/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`. Change no entry of batch 1.
- Do not add a PNG file or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Fill batch 4 of the content base for ages 3 to 5". Its text gives:

- The count of entries: added, `checked`, and left `planned` with the reason for each.
- The call count before and after, and each picture that you made again with its reason.
- Each picture that you are not sure of.
- The last line of each of the four checks.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
