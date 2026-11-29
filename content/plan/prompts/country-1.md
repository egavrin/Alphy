Add versions by country to the Alphy content base, and fill the first part of the version for Russia. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens. The model finds an entry by search at request time.
Some topics are different in each country: the flag, the capital, money, road signs, the emergency number, holidays, folk tales, folk crafts. The owner decided: the base holds ready content for a country as a version of that country, and the app gives a child the version of the country of the device. A new country adds folders and changes no file of another country. The first countries are Russia, the United States, the United Kingdom, and China. This task makes the mechanism and the first part of Russia.

## The branch

- Start a new branch `content/country-ru-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md` (all), `content/schema/entry.schema.json`, `content/build.js`.
- `app/src/main/java/com/alpha/assistant/semantic/ContentBase.kt` and `LibrarySearch.kt`, with `app/src/androidTest/java/com/alpha/assistant/semantic/LibrarySearchTest.kt` and `kit/test/content.test.js`.
- `kit/README.md`: the templates `scene` and `set`, and what a ready screen file is.
- Two ready screens as models: `content/entries/space/sky/day_parts/` and `content/entries/body/outside/five_senses/`.

## Part 1: the mechanism (code, with tests first)

1. An entry can have the field `country`: a lower-case ISO 3166-1 alpha-2 code, such as `"ru"`. An entry with no `country` is for each child, as today.
2. The id of a country entry starts with its country: `ru.symbols.flag` in `content/entries/ru/symbols/flag/`. The versions of other countries share the rest of the id (`us.symbols.flag`).
3. The build checks: the first segment of the id of a country entry is equal to `country`; an entry in a folder of two letters that is a country code needs `country`; a ready screen of a country names only entries of that country or of no country. The catalog keeps the field.
4. `content/countries/CODE.json` holds the names of the country in each language of the base, for the search: for `ru`, `{"ru": ["Россия", "российский", "русский"], "en": ["Russia", "Russian"]}`. A new country adds one file.
5. The search (`LibrarySearch`):
   - The country of the child is the region of the device (`Resources.getSystem().configuration.locales[0].country`, lower case). No permission and no location. A device with no region has no country.
   - A request names a country when it holds a stem of a name of that country from `content/countries/`.
   - An entry with no country always passes.
   - An entry of country C passes when the request names C, or when the request names no country and C is the country of the child.
   - An entry of country C also passes when one of its own names matches the request as a whole (a child of another country asks for a matryoshka by its name).
   - So "the flag of Japan" from a child in Russia gives no Russian flag. With no version of Japan, the model draws or tells, as today.
6. Tests first, and see each one fail before the code:
   - `kit/test/content.test.js`: the build accepts a country entry, and gives a fault for a wrong first segment, for a country folder with no `country`, and for a ready screen that names an entry of another country.
   - `LibrarySearchTest`: a child of Russia gets the Russian entry for a request with no country; a child of another region does not; a request that names Russia gives it to each child; a request that names another country removes it; a request by the own name of a thing gives it to each child. Do not fix the count of the matches of the shipped base in a test: ask for the first match.
7. Keep the change small: about 35 lines of product code. Change no template, no prompt text, and no screen code. Add one short section "Versions by country" to `content/GUIDE.md`.

## Part 2: the first entries of Russia

Each entry has `"country": "ru"`, and names its country in `names` and `line` («флаг России»), so that the word «флаг» alone does not match a wrong request.

1. Pictures of the image model (paid image calls). The people follow the look of `people.family.mother`, `people.jobs.doctor`, and `people.children.wave`: soft 3D figures. No text in a picture.
   - `ru.holidays.ded_moroz`: Дед Мороз, a kind old man with a long white beard, a long red coat with white fur, a staff, and a sack of gifts.
   - `ru.holidays.snegurochka`: Снегурочка, a girl in a long light blue coat with white fur and a fur hat, with a long braid.
   - `ru.tales.kolobok`: колобок, a round golden bun with a friendly face, of the folk tale.
   - `ru.tales.turnip`: репка, one large yellow turnip with green leaves, half in the ground.
   - `ru.tales.teremok`: теремок, a small wooden house of a tale with a carved roof and one window, with no animal.
   - `ru.crafts.dymkovo_toy`: дымковская игрушка, one clay toy of a lady or a horse, white with bright circles and stripes.
   - `ru.crafts.gorodets_board`: городецкая роспись, one wooden board with painted flowers and a horse in the Gorodets style.
   The hard cap is 12 image calls more than the call counter of your worktree (`evidence/content/picture-calls.json`, 0 if the file is not there): `bun content/pictures.js --limit 7 --cap COUNT_PLUS_12 ru.`. The key comes from `OPENAI_API_KEY`. Do not print it, and do not write it in a file.
   Look at each picture on a light, a dark, and a white ground, and make a failed one again inside the cap.
2. The flag of Russia as a ready screen `ru.symbols.flag_bands` (template `scene`, blocks `ru` and `en`): three equal bands from the top: white, blue, red, drawn with kit shapes, and three steps that mark one band each and say its color. Take the order, the colors, and the ratio from the law of the flag (Federal Constitutional Law of 25 December 2000 No. 1-FKZ). Open an official text of the law, and put its link in `source.link`. If no official page opens, name the page that opened in the pull request.
3. Two ready screens of tales, with the pictures of this task and of the base: `ru.tales.kolobok_road` (steps: the bun meets a hare, a wolf, a bear, and a fox; use `world.animals.*` of the base) and `ru.tales.turnip_pull` (steps: more helpers pull the turnip; use pictures of the base for the helpers that it has, and say which ones you used).
4. One ready screen `ru.holidays.new_year_set` (template `set`): Дед Мороз, Снегурочка, a New Year tree, and a gift, with one line each. Use `world.holidays.gift` of the base. If the base has no New Year tree, make the set of three.

## Not in this task

- No other country. No coin, note, coat of arms, map, photo, painting, road sign, emergency number, public holiday list, costume, or religious day. They wait for decisions of the owner and for checked sources.
- No sound.

## Checks at the end, one time each

- `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, `bun test kit/test`.
- On an emulator: `LibrarySearchTest`, `StageReadyScreenTest`, and the look check of the guide for the four ready screens at the phone size and the fold size, in Russian and English, light and dark.
- Each must pass. Name each test that you could not run.

## Limits

- Change only what Part 1 names, `content/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes.
- Do not add a PNG, a capture, or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line. Use two commits: the mechanism, then the entries.

## The pull request

Open one pull request to `main` with the title "Add versions by country and the first entries of Russia". Its text gives:

- The mechanism in five lines, and the count of product lines and test lines.
- The entries: added, `checked`, and left `planned` with the reason.
- The image call count before and after, and each picture that you made again.
- The source page of the flag facts.
- The last line of each check, and each test that you did not run.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
