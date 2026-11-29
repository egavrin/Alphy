# The work order of the content base

This file is the one prompt for an agent that fills the Alphy content base and builds its game templates.
Do the stages below in their order. Each stage has its own file in `content/plan/prompts/` with the full task. Read that file before you start the stage, and follow it.

## What Alphy is

Alphy is an Android app with a voice mode for children of 3 to 10 years. A child asks or talks, and the model answers with a screen in 1 to 4 seconds. The folder `content/` is the base of ready pictures, sounds, and ready screens that the model finds by search. `content/plan/` says what the base must hold: the topics to age 10, the work list of each age band, and the plans of the country versions (`content/plan/README.md`).

## Rules for each stage

- One stage is one branch and one pull request to `main`. Use a worktree of your own. Start from `origin/main`.
- Before you open a pull request, fetch. If `main` moved, rebase on `origin/main` and run `bun content/build.js` and `bun kit/build.js` again. Do not merge a generated file by hand.
- Stages that do not need each other can run at the same time. The table says what each stage needs.
- Each paid call has a hard cap in its stage file. Count the calls before you send them. At the cap, stop that part, leave the entry `planned`, and name it in the pull request. The keys come from the environment (`OPENAI_API_KEY`, `ELEVENLABS_API_KEY`). Do not print a key, and do not write one in a file.
- Change only the files that the stage file permits. A content stage changes no code.
- Look at each picture on a light, a dark, and a white ground. Look at each screen on an emulator as its stage file says.
- Each fact of a country comes from an official page that you opened. A fact with no such page is not used.
- The voice of Alphy says syllables, words, and sentences. No screen asks it for one lone letter or sound.
- Do not add a PNG, an MP3, a capture, or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.
- The checks of the stage file must pass before the pull request. If a check fails because of your change, correct it. If you cannot, stop and name it in the pull request.
- A reviewer answers each pull request with one fix list as a comment. Correct that list in the same pull request. The owner decides on each merge. Do not merge.
- When a stage waits for a merge or for the owner, go on with the next stage that can start.

## The stages

| Stage | File | What it makes | Needs | Paid cap |
| --- | --- | --- | --- | --- |
| 1 | `prompts/fill-3-5-batch-2.md`, `-3.md`, `-4.md` | 107 pictures and 3 ready screens for ages 3 to 5. One pull request for the three batches is fine, with one commit for each batch. | nothing | 65, 52, and 20 image calls |
| 2 | `prompts/sounds-1.md` | 15 sounds: animals, a car, a fire engine. | nothing | 25 sound calls |
| 3 | `prompts/sounds-2.md` | 8 sounds for ages 5 to 7: instruments, a parrot, thunder, a tractor. | nothing | 18 sound calls |
| 4 | `prompts/ready-screens-1.md` | 5 ready screens for ages 5 to 7. | nothing | none |
| 5 | `prompts/tools-1.md` | 14 ready screens with a control: a number line, a clock, a balance, and others. | nothing | none |
| 6 | `prompts/country-1.md` | Versions by country (code with tests), and the first entries of Russia. | nothing | 12 image calls |
| 7 | `prompts/games-1.md` | The game templates `quiz` (tap the right tile) and `place` (put a picture into a place: groups, an order, pairs), as code with tests, a paid model check, and look sheets. | nothing | 400 model check calls |
| 8 | this file, "Stage 8" | 10 sounds of ages 3 to 5 whose pictures come with stage 1. | stage 1 merged | 18 sound calls |
| 9 | this file, "Stage 9" | The 4 planned ready screens that wait for pictures of stage 1. | stage 1 merged | none |
| 10 | `prompts/country-2.md` | The rest of the version of Russia: money and road signs as kit drawings, the emergency number, places and paintings as photos with a free licence, the holiday list. | stage 6 merged | 4 image calls |
| 11 | `prompts/country-3.md` | The versions of the United States, the United Kingdom, and China, one pull request for each. Each fact is checked on an official page first. | stage 6 merged | 10 image calls for each country |
| 12 | `prompts/game-sounds-1.md` | The sounds of the games, as content and code with tests: four effect sounds in each game, and one background track for a game with no voice mode. | stage 7 merged | 12 sound calls and 6 track calls |

Stages 1 to 7 can start now. Stages 6 and 7 change code. Do them one after the other, and not at the same time as each other. Stage 12 changes code too.

## Stage 8: the sounds that wait for stage 1

Follow `prompts/sounds-1.md` in each point, with these changes:

- The branch is `content/sounds-batch-3`.
- The sounds are the records under `sounds` in `content/plan/fill-3-5/plan.json` whose picture was not on `main` before stage 1: the ambulance, the bell, the bicycle bell, the crow, the drum, the plane, the rain, the ship, the sparrow, and the train. Take each id, its names, its picture, and its topics from that file.
- The cap is 18 calls of the sound effects API.

## Stage 9: the ready screens that wait for stage 1

Follow `prompts/ready-screens-1.md` in each point, with these changes:

- The branch is `content/ready-screens-2`.
- The screens are the records under `ready_screens` in `content/plan/fill-3-5/plan.json` and `content/plan/fill-5-7/plan.json` that have no entry on `main` after stage 1: `world.plants.birch_seasons`, `world.plants.seed_travel`, `world.things.made_of`, and `world.food.bread_path`. Stage 1 writes `body.outside.body_parts`, `body.outside.wash_hands`, and `world.transport.road_crossing`. Take the template, the line, and the pictures of each from those files.
- `world.plants.birch_seasons` needs four pictures of one birch. If the four trees differ in shape, leave that screen `planned` and say so.
- A screen that its template cannot make stays `planned`, with the fault of the build in the pull request.

## Not in this file yet

These parts wait for a decision of the owner or for checked facts. Do not start them.

- The next game templates and kinds of the study in `content/plan/depth/kinds.json`: `spot` (find a part on a picture), the shadow of a thing, what is missing, two equal cards, a count with pictures, and a path to trace. They come after the owner accepted the look of stage 7.
- The ready screens of the study that need the new game templates (`content/plan/depth/ready-screens.json`).
- A track in the voice mode, and a button or a setting that stops the track.
- A thing of a country that the decisions of the owner leave out: a picture of a day with a military side or of a religious day, a person or a coat of arms on money, a map with borders, folk costumes, a painting with a religious building. `prompts/country-2.md` lists the decisions.
- The work list of ages 8 to 10.

## At the end of each stage

Write in the pull request what the stage file asks for. Then go to the next stage that can start. When no stage can start, stop and say which merges or decisions you wait for.
