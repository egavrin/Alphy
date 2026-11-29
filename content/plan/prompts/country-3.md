Fill the versions of the United States, the United Kingdom, and China in the Alphy content base. The result is one pull request to `main` for each country.

## Context

Stage 6 (`prompts/country-1.md`) made the versions by country, and stage 10 (`prompts/country-2.md`) filled Russia. This stage does the same for three more countries: `us`, `gb`, and `cn`. A new country adds its folders and its names file, and changes no file of another country.
The plans are `content/plan/country/us/plan.json`, `content/plan/country/gb/plan.json`, and `content/plan/country/cn/plan.json`. They are less sure than the plan of Russia: many facts have a `todo`, because no official page opened when the plan was written.

## The branch

- For each country, start a new branch `content/country-CODE` from `origin/main`, after stage 6 is merged. Use a worktree of your own.
- Before you open a pull request, fetch. If `main` moved, rebase on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`, `content/GUIDE.md` (all, with the section on versions by country), `content/plan/README.md`, the plan of the country, and `prompts/country-2.md` (the decisions of the owner and the rules of the facts and of a photo: they hold here too).
- The entries and the ready screens of Russia in `content/entries/ru/` as the model.

## Step 1: check the facts first

For each thing of the plan that states a fact: open an official page of that country (a law, a page of the government, the mint or the central bank, a state museum). Write for each thing: the page that you opened and what it says. A thing whose fact you cannot confirm on an official page is not made. Do this before you make any entry, and put the result into the pull request.

## Step 2: make what is confirmed

Follow `prompts/country-2.md` for the way to make each kind of thing (a kit drawing inside a ready screen, a photo with a free licence, a picture of the image model, text with no entry), with these points:

- `content/countries/CODE.json` with the names of the country in `ru` and `en`.
- Each entry has `"country": "CODE"`, an id that starts with `CODE.`, and the name of its country in `names` and `line`.
- The flag as a ready screen from kit shapes, by the law of the flag. If the flag is too fine for kit shapes at the size of the screen (many stars), draw what reads clearly and say what you made simpler, or leave the screen out.
- Money: kit drawings with the value only. No person, no monarch, and no coat of arms on a coin or a note.
- The emergency number of the country, as a ready screen with steps of what a child says in a call.
- One landmark with no religious building in view, as a photo with a free licence.
- Public holidays: one ready screen with the dates and the names. A day with a military side, a religious day, and a day named for a person are a date and a name only.
- Folk tales: no entry. The model tells the tale.
- No map with borders. No folk costumes. No head of state and no other real person.
- Each thing of the plan with `open` that these points do not settle is left out. Name it in the pull request.

The cap is 10 image calls for each country, more than the call counter of your worktree.

## Checks, limits, and the pull request

As in `prompts/country-2.md`, with `content/entries/CODE/` and `content/countries/CODE.json` as the files that you change. The title is "Fill the version of COUNTRY". The text of the pull request starts with the table of step 1.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
