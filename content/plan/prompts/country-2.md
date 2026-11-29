Fill the rest of the version of Russia in the Alphy content base. The result is one pull request to `main` of this repository.

## Context

Stage 6 (`prompts/country-1.md`) made the versions by country: an entry with `"country": "ru"`, an id that starts with `ru.`, and a search that gives a child the version of the country of the device. It also made the first entries of Russia.
This stage makes the other things of Russia that the plan names: `content/plan/country/ru/plan.json`. Take the id, the names, the line, the fact, and the link of each thing from that file.

## The branch

- Start a new branch `content/country-ru-2` from `origin/main`, after stage 6 is merged. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`, `content/GUIDE.md` (all, with the section on versions by country), `content/plan/README.md`, and `content/plan/country/ru/plan.json`.
- The entries and the ready screens of stage 6 in `content/entries/ru/` as the model.

## The decisions of the owner

The owner chose the careful way for each open point. They bind this stage.

- A day with a military side and a religious day: the date and the name only, as text of a screen. No picture and no entry of its own.
- Money: drawings of the kit with the value only. No person and no coat of arms on a coin or a note.
- The coat of arms: in words only. No picture.
- No map with borders.
- The Kremlin: a view of its walls and towers.
- No folk costumes of peoples for now.
- A painting with a religious building is left out.
- Each thing of the plan with `open` that this list does not settle is left out. Name it in the pull request.

## The facts

Each fact comes from an official page that you opened: a law, a page of a state body, the central bank, a state museum. Put the link in `source.link` of the entry. If no official page opens, do not make the thing, and name it in the pull request with the pages that you tried. A fact from memory is not used.

## What to make

1. Things of the kit. A thing with `"how": "kit"` is drawn with kit shapes inside its ready screen. Make no entry of its own for it.
   - `ru.money.coins_set` and `ru.money.make_price`: coins of 1, 2, 5, and 10 roubles as plain round drawings with the value, and a price that the child makes from them. Take the values of the coins in use from the central bank.
   - `ru.safety.call_112`: the emergency number, with steps of what a child says in a call.
   - `ru.roads.signs`: the signs "pedestrian crossing", "children", and "footpath", drawn by the rules of the road signs.
   - `ru.waste.bin_colours`, the address card, and the leaf of a calendar, as the plan describes them. If the plan marks a fact of one with no source, leave that screen out.
2. Photos. A thing with `"how": "photo"` is a photo with a free licence.
   - `ru.places.moscow_kremlin` (walls and towers), `ru.places.lake_baikal`, `ru.art.morning_pine_forest`, and `ru.art.golden_autumn`.
   - Take each photo from Wikimedia Commons. Open the page of the file, and use it only when its licence is public domain, CC0, CC BY, or CC BY-SA. Put the author and the licence in `source.credit` and the page in `source.link`. For a painting, the author of the painting died more than 70 years ago, and the photo is a plain copy of the painting.
   - Convert each one by the guide (a photo has no alpha). Do not add the file that you downloaded to Git.
3. Pictures of the image model, for a thing with no one exact look: `ru.school.first_day` (a first-year pupil with a bouquet). Cap: 4 image calls more than the call counter of your worktree.
4. Ready screens with the things above and of stage 6: `ru.places.landmarks_set`, `ru.art.paintings_set`, `ru.crafts.patterns_set`, `ru.tales.heroes_set`, and `ru.holidays.calendar` (the public holidays as a list of dates and names, from the labour code). A screen whose things are not all there is left out.
5. Text things (`"how": "text"`) need no entry. The model writes them at request time.

## Checks at the end, one time each

`bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, `bun test kit/test`, and on an emulator `LibrarySearchTest`, `StageReadyScreenTest`, and the look check of the guide for each new ready screen at the phone size and the fold size, in Russian and English, light and dark. Each must pass.

## Limits

- Russia only. No sound.
- Change only `content/entries/ru/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`.
- Do not add a download, a PNG, a capture, or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Fill the version of Russia". Its text gives: each thing with its status; for each fact, the official page that you opened; for each photo, its author, its licence, and its page; each thing that you left out with its reason; the image calls used; and the last line of each check.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
