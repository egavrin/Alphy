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
- A child gets simple notation only. No ready screen shows a formula with letters, a root, or a graph of a function. They are for older children.
- The template prompt has one budget for all stages. The baseline is the prompt of `main` before the first game stage. All stages together add at most 900 input tokens to it. Each stage that changes the prompt reports the total against this baseline. If a stage would pass the budget, stop and report it.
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
| 13 | `prompts/tools-2.md` | 8 more ready screens with a control: a dice, a hundred square, a bar model, rows and columns, a jug, a ramp, a compass, a scale of feelings. | nothing | none |
| 14 | `prompts/ready-tasks-1.md` | 10 ready tasks that the screen checks, with the templates `collect` and `predict`. | stage 1 merged | none |
| 15 | `prompts/ready-games-1.md`, the band `3-5` | 30 ready games for ages 3 to 5 with the templates `quiz` and `place`. | stages 1 and 7 merged | none |
| 16 | `prompts/ready-games-1.md`, the band `5-7` | 41 ready games for ages 5 to 7 with the templates `quiz` and `place`. | stages 1 and 7 merged | none |
| 17 | `prompts/fill-8-10-pictures.md` | 112 pictures for ages 8 to 10, in three batches. | nothing | 70, 60, and 12 image calls |
| 18 | this file, "Stage 18" | 4 sounds of instruments for ages 8 to 10. | stage 17 merged | 8 sound calls |
| 19 | `prompts/tools-3.md` | 24 ready screens with a control for the numbers of ages 8 to 10, in two pull requests. | nothing | none |
| 20 | this file, "Stage 20" | 18 ready screens of the world, the body, space, and making for ages 8 to 10. | stage 17 merged | none |
| 21 | `prompts/games-2.md` | Tiles with a word or a number in `quiz` and `place`, and the kind `situation`, as code with tests. | stage 7 merged | 400 model check calls |
| 22 | `prompts/games-3.md` | The task template `type`, as code with tests: a number that the child types with keys of the screen, and written sums in columns. | stage 21 merged | 400 model check calls |
| 23 | `prompts/games-4.md` | Three small tasks, as code with tests: a question on a chart (`graph`), cells to shade (`shade`), and units to mark on the reading screen (`mark`). | stage 22 merged, and the template `read` on `main` | 400 model check calls |
| 24 | `prompts/ready-games-1.md`, the band `8-10`, the tiles `picture` | 44 ready games for ages 8 to 10 with picture tiles. | stages 7 and 17 merged | none |
| 25 | `prompts/ready-games-1.md`, the band `8-10`, the tiles `text` | 57 ready games for ages 8 to 10 with tiles of words and numbers. | stages 17 and 21 merged | none |
| 26 | `prompts/math-screens-1.md` | 5 ready screens of simple notation and graphs for ages 7 to 10: a fraction, a mixed number, a square number, a pie chart, a line of points. | nothing | none |
| 27 | `prompts/backgrounds-1.md` | 3 sample backgrounds for the look of the owner, with the style text of a background and scenes that show them. | nothing | 6 image calls |
| 28 | `prompts/backgrounds-2.md` | The other 21 backgrounds, and the kit change that lets a background fill the card, as code with tests. | stage 27 merged, and the owner accepted the look of the samples | 26 image calls and 200 model check calls |
| 29 | `prompts/weather-1.md` | 7 weather pictures and 6 ready screens of the weather. | stage 17 merged | 10 image calls |
| 30 | `prompts/board-1.md` | The first lessons of chess and checkers: 2 boards and the pieces as vector pictures, and 9 ready screens. | nothing | none |

Stages 1 to 7 and the stages 13, 17, 19, 26, 27, and 30 can start now. The stages 6, 7, 12, 21, 22, 23, and 28 change code. Do the code stages one after the other, and not at the same time as each other.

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

## Stage 18: the sounds of ages 8 to 10

Follow `prompts/sounds-1.md` in each point, with these changes:

- The branch is `content/sounds-batch-4`.
- The sounds are the 4 records under `sounds` in `content/plan/fill-8-10/plan.json`: a cello, a balalaika, a djembe, and bagpipes. Take each id, its names, and its picture from that file. The topics are the topics of the record that holds the sound.
- Each sound is one instrument alone: a short phrase of 3 to 6 seconds, with no other instrument and no voice.
- The cap is 8 calls of the sound effects API.

## Stage 20: the ready screens of ages 8 to 10

Follow `prompts/ready-screens-1.md` in each point, with these changes:

- The branch is `content/ready-screens-8-10`.
- The screens are the 18 records under `ready_screens` in `content/plan/fill-8-10/plan.json` whose id does not start with `math.tools.`. Take the template, the line, the pictures, and the tool of each from that file.
- Five records use the template `predict`. Follow the section "What makes a good ready task" of `prompts/ready-tasks-1.md` for them.
- `ages`: from the first age of the topic in `content/plan/topics.json` to 10.
- Each fact comes from a source that you opened: the order of the planets, the path of food in the body, the steps of the water cycle, the links of a food chain. Give the link in `source.link`.
- The records are a plan. No one compiled them. A screen that the templates of today cannot make stays `planned`, with the fault of the build in the pull request.
- A screen of the body or of safety says no step of first aid and no rule of medicine. It names what the picture shows.

## Not in this file yet

These parts wait for a decision of the owner or for checked facts. Do not start them.

- The next game templates and kinds of the two studies (`content/plan/depth/kinds.json` and `content/plan/fill-8-10/kinds.json`): `spot` (find a part on a picture), a value to set on a drawing, the shadow of a thing, what is missing, two equal cards, a count with pictures, a path to trace, a key with yes and no, a row of command blocks, and a rhythm.
- The ready screens of the first study that need one of those templates or kinds (`content/plan/depth/ready-screens.json`): 28 records.
- A tool inside a task, such as an order on a time line or a point on a grid of coordinates. 77 activities of ages 8 to 10 wait for one (`waits` with `tool:` in `content/plan/fill-8-10/plan.json`).
- A change of the host that loads the run-time of the kit one time, so that a stored screen holds only its plan. The game stages measure the room under the source limit, and they report when a template does not fit.
- A track in the voice mode, and a button or a setting that stops the track.
- A board that takes taps: a task where the child taps the right square, and a game that two people or the app play. The lessons of stage 30 need neither.
- A card of the present weather forecast with real data. The app answers the present weather as text today.
- An element that the model fills for a pie chart, and one for points on axes with numbers. A graph of a function and a root are for older children.
- A ready screen of the base that gets a background in place of its ground of flat shapes.
- The other kinds of material that the study counted (`content/plan/more/other.json`): photos, maps of an invented place, a time line, and a music staff.
- A thing of a country that the decisions of the owner leave out: a picture of a day with a military side or of a religious day, a person or a coat of arms on money, a map with borders, folk costumes, a painting with a religious building. `prompts/country-2.md` lists the decisions.
- The things of ages 8 to 10 that the field `owner` of `content/plan/fill-8-10/plan.json` names: a real person, a real work of art or building, a map with borders, a thing of a religion, music longer than a sound entry, a text or a voice of the child that the app keeps, and each screen of wellbeing or safety past the common rule to tell a trusted adult.
- Long division in columns, and the layouts of a written sum of other countries.

## At the end of each stage

Write in the pull request what the stage file asks for. Then go to the next stage that can start. When no stage can start, stop and say which merges or decisions you wait for.
