Write five ready screens of the Alphy content base for ages 5 to 7. The result is one pull request to `main` of this repository.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The folder `content/` is its base of ready pictures, sounds, and ready screens. A ready screen is a checked screen in the template language of the app. The model takes it whole for a request that it fits, so the child gets a tested screen.
The base has 14 ready screens. Two of them are the models of this task: `content/entries/space/sky/day_parts/` and `content/entries/body/outside/five_senses/`.
You add five ready screens. You make no picture and no sound, and you change no app code.

## The branch

- Start a new branch `content/ready-screens-5-7` from `origin/main`. Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main` and run both build commands again.
- The generated files (`content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes) differ between the batches that run at the same time. After each rebase, write them again with the two build commands. Do not merge them by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`: the fields of an entry, and all of the sections "Planned screens" and "Screen files" (the entry, the file and its limits, the pictures of the base, the build and the look check, the three worked screens).
- `kit/README.md`: the templates `scene` and `set`, the steps and the choice of a scene, the say lines, the marks of the parts of a picture.
- The two model screens named above, with their `entry.json` and `screen.plan`.

## The task

1. For each of the five screens of the list below, write `content/entries/AREA/TOPIC/NAME/entry.json` and `screen.plan` by the guide:
   - `kind` `screen`, `source.made` `written`, `names`, `line`, and `words` in `ru` and `en`, `topics` (the topic ids of the list, with `_` in place of `-`), `ages` from 5 to at most 10, and a `recipe` that names each picture by its id.
   - `screen.plan` with one block for `ru` and one for `en`. Each block has the same steps and the same pictures.
2. What makes a good ready screen for a child of 5 to 7:
   - Each step or choice changes the picture clearly: a thing moves, appears, or gets a mark. A step that changes only the text is not a step.
   - The pictures of the base are large. A screen has at most 4 pictures in view at the same time.
   - Each say line is one short sentence that a child understands, at most 90 characters. It says what the child sees now.
   - The labels of the steps or of the choice are single words or two short words.
   - Each fact is right. Do not state a number or a rule of nature that you did not check.
   - Colors: use the palette colors of the template. A ground or a sky as a kit shape is fine, as in `day_parts`.
3. Build. Run `bun content/build.js` and correct each fault that it prints. A screen that the build refuses stays `planned`, and you name it with its fault in the pull request.
4. The look check of the guide, on an emulator: each screen at the phone size and the fold size, in Russian and in English, in the light and the dark theme, with each step or choice selected one time. Look at each capture. A screen fails when a picture is cut or covers another one, when a label is cut, when a step looks the same as the step before it, or when the selected choice and the picture disagree.
5. Checks at the end, one time each: `bun content/build.js`, `bun content/build.js --check`, `bun kit/build.js`, and `bun test kit/test`. Each must pass. If a test fails because of the new content, stop and name it in the pull request.

## Limits

- Write only the five screens of the list. Make no picture and no sound, and use no paid call.
- Change only `content/entries/`, `content/index/`, `app/src/main/assets/content/`, and the files that `bun kit/build.js` writes. Change no code, no test, no prompt text, and no file of `content/plan/`. Change no picture entry.
- Do not add a capture or a file of `evidence/` to Git.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add five ready screens for ages 5 to 7". Its text gives:

- The five screens with their status, and each one that stays `planned` with its reason.
- For each screen: its steps or its choice, and one line on what changes in the picture at each one.
- The count of captures that you looked at, and each screen that you are not sure of.
- The last line of each of the four checks.

A reviewer answers with one fix list as a comment. Correct that list in the same pull request.

## The list of the screens

```json
[
 {"id": "world.animals.body_covers", "template": "scene", "topics": ["world.animal-groups"], "what": "A choice of four covers of an animal body: fur, feathers, scales, and bare skin. Each choice shows one animal and marks its cover.", "pictures": ["world.animals.bear", "world.animals.owl", "world.animals.fish", "world.animals.frog"]},
 {"id": "world.animals.hot_cold_lands", "template": "scene", "topics": ["world.hot-cold-lands"], "what": "A choice of lands: desert, ice, tundra, forest of the north, and rainforest. Each choice shows a ground color of that land and one animal that lives there.", "pictures": ["world.animals.camel", "world.animals.polar_bear", "world.animals.reindeer", "world.animals.lynx", "world.animals.parrot"]},
 {"id": "world.animals.chicken_growth", "template": "scene", "topics": ["world.young-and-parents"], "what": "Steps of how a hen grows: an egg, a chick that hatches, a young chick, and a hen.", "pictures": ["world.food.egg", "world.animals.chick", "world.animals.chicken"]},
 {"id": "world.food.melt_or_freeze", "template": "scene", "topics": ["world.heating-cooling"], "what": "A choice of three things: ice, chocolate, and an egg. Each one has a cold state and a hot state, and a mark that says if the change goes back or not.", "pictures": ["world.food.ice_cube", "world.food.chocolate_bar", "world.food.egg", "world.food.boiled_egg"]},
 {"id": "space.sky.moon_phases", "template": "scene", "topics": ["world.sky-patterns"], "what": "Steps of the phases of the Moon: new moon, a thin crescent, a half, a full moon, and back. A dark shade covers the part of the Moon picture that we do not see.", "pictures": ["space.sky.moon", "space.sky.star"]}
]
```

Before you write a screen, check that each picture of its record is a checked entry of your tree. If a picture is not there, use the nearest picture of the base that is right for the fact, and say so in the pull request.
