Make the first sounds of the Alphy content base. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens. A picture entry can name a sound entry. The screen of that picture then shows a button that plays the sound.
The base has no sound yet. You add 15 sound entries with their files, and you name each one in its picture. You change no app code.

## The branch

- Start a new branch `content/sounds-batch-1` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again.
- The generated files (`content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes) differ between the batches that run at the same time. After each rebase, write them again with the two build commands. Do not merge them by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`: the fields of an entry, and all of the section "Sound files" (the limits, the steps with the ElevenLabs sound effects API, the convert command, the build checks).
- `content/schema/entry.schema.json`: the fields of a sound entry.
- One picture entry as a model of the names, the lines, and the words: `content/entries/world/animals/cow/entry.json`.

## The task

1. Sound entries. For each of the 15 sounds of the list below, write `content/entries/world/sounds/NAME/entry.json` by the guide:
   - `kind` `sound`, `status` `planned`, `source.made` `sound model`, `source.credit` `ElevenLabs`.
   - `names`, `line`, and `words` in `ru` and `en`. Start from the names of the list.
   - `topics`: the topic ids of the list, with `_` in place of `-`. `ages`: the ages of its picture.
   - `recipe`: the text for the sound model. One clear sound of the thing, 2 to 4 seconds, with no music, no speech, no other sound behind it, and no long silence at the start. The sound is for a child of 3 to 5 years: a roar, a howl, and a siren are clear and soft, not frightening.
2. Sounds (paid calls). Make each sound by the steps of the guide, with the key from `ELEVENLABS_API_KEY`. Do not print the key, and do not write it in a file.
   The hard cap of this task is 25 calls of the sound effects API in all. Count each call in a file of `evidence/` before you send it. If the cap is reached, leave the entry `planned` and name it in the pull request.
3. Convert each reply with the command of the guide. Set `file`, `seconds`, and the status by the guide.
4. Name each sound in its picture: add the field `sound` with the id of the sound to the picture entry of the list. Change no other field of a picture.
5. Build. Run `bun content/build.js` and correct each fault that it prints.
6. Measure each final file with ffmpeg: the length, the integrated loudness, the true peak, and the silence at the start. A sound fails when its start silence is longer than 0.3 s, when most of the file is silence, or when the build names a fault. Make a failed sound again inside the cap.
   You cannot hear the sound. So write for each one what you asked for and what you measured. The owner listens to each sound before the merge.
7. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, and `bun test kit/test`. Each must pass. If a test fails because of the new content, stop and name it in the pull request.

## Limits

- Make only the 15 sounds of the list.
- Make no picture.
- Change only `content/entries/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`.
- Do not add an MP3 file or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add the first sounds of the content base". Its text gives:

- The count of entries: added, `checked`, and left `planned` with the reason for each.
- The count of calls of the sound effects API, and each sound that you made again with its reason.
- A table of the sounds: the id, the text that you sent, the length, the loudness, and the true peak.
- The last line of each of the four checks.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.

## The work list of this batch

Each record gives the id of the sound, its names, the picture that names it, and the topic ids.

```json
[
 {"id": "world.sounds.bear", "names": {"ru": "рёв медведя", "en": "bear growl"}, "picture": "world.animals.bear", "topics": ["arts.songs-listening-early"]},
 {"id": "world.sounds.bee", "names": {"ru": "жужжание пчелы", "en": "bee buzz"}, "picture": "world.animals.bee", "topics": ["world.birds-insects-fish"]},
 {"id": "world.sounds.car", "names": {"ru": "гудок машины", "en": "car horn"}, "picture": "world.transport.car", "topics": ["people.transport"]},
 {"id": "world.sounds.cat", "names": {"ru": "мяуканье кошки", "en": "cat meow"}, "picture": "world.animals.cat", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.chicken", "names": {"ru": "кудахтанье курицы", "en": "hen cluck"}, "picture": "world.animals.chicken", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.cow", "names": {"ru": "мычание коровы", "en": "cow moo"}, "picture": "world.animals.cow", "topics": ["language.speech-sounds", "world.pets-farm-animals", "body.senses-early"]},
 {"id": "world.sounds.dog", "names": {"ru": "лай собаки", "en": "dog bark"}, "picture": "world.animals.dog", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.duck", "names": {"ru": "кряканье утки", "en": "duck quack"}, "picture": "world.animals.duck", "topics": ["world.pets-farm-animals", "world.birds-insects-fish"]},
 {"id": "world.sounds.fire_engine", "names": {"ru": "сирена пожарной машины", "en": "fire engine siren"}, "picture": "world.transport.fire_engine", "topics": ["people.transport"]},
 {"id": "world.sounds.goat", "names": {"ru": "блеяние козы", "en": "goat bleat"}, "picture": "world.animals.goat", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.horse", "names": {"ru": "ржание лошади", "en": "horse neigh"}, "picture": "world.animals.horse", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.lion", "names": {"ru": "рык льва", "en": "lion roar"}, "picture": "world.animals.lion", "topics": ["world.wild-animals"]},
 {"id": "world.sounds.pig", "names": {"ru": "хрюканье свиньи", "en": "pig grunt"}, "picture": "world.animals.pig", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.sheep", "names": {"ru": "блеяние овцы", "en": "sheep bleat"}, "picture": "world.animals.sheep", "topics": ["world.pets-farm-animals"]},
 {"id": "world.sounds.wolf", "names": {"ru": "вой волка", "en": "wolf howl"}, "picture": "world.animals.wolf", "topics": ["world.wild-animals"]}
]
```
