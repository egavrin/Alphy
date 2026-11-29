# The content plan: topics to age 10

This folder holds the plan of the content base: what a child of 3 to 10 years learns, and what the base must hold for it.
A fill agent reads it with `content/GUIDE.md`. The app does not read these files.

## The files

| File | Content |
| --- | --- |
| `topics.json` | 276 topics in 8 areas. Each topic is in one age band: `3-5` (66), `5-7` (87), or `8-10` (123). |
| `goals.json` | 1499 headings of school and preschool programs, each with its source, its place in the source, a link, and a short text in our own words. |
| `sources.json` | 33 programs. 26 were read in the original, from 8 countries. `read: false` marks a program that was not read. |

## A topic

- `id`: `AREA.NAME`. An entry of the base writes it in its field `topics` with `_` in place of `-`.
- `area`: `language`, `numbers`, `world`, `people`, `body`, `arts`, `making`, or `feelings`.
- `band` and `ages`: the age band of the fill and the release, and the first and the last age of the topic.
- `title` and `title_ru`: the name of the topic in English and in Russian.
- `delivery`: `screen` (234 topics), `offline` (36, an activity with no screen), or `adult` (6, a talk with an adult).
- `goals`: the ids of the program headings that ask for this topic.
- `things`: what a screen of the topic shows or says. This list is a start for the pictures, the sounds, and the ready screens of the topic.
- `generic` and `needs`: a topic of reading, writing, or grammar holds no word of one language. The model writes the words in the language of the request.
  `needs` lists the script features that such a topic needs, such as `alphabet` or `letter-case`. An empty list fits each language.

## The basis and its limits

- Countries read: Australia, Canada, China, England, Japan, Russia, Singapore, and the United States.
- Canada is the kindergarten program only. Singapore is mathematics only.
- The China standards of 2022 are page scans. Their text comes from text recognition, and each number was compared with the page picture.
- The Russian preschool program was read from a copy in a legal database, because the official sites did not open.
- Each heading in `goals.json` has a topic, or it is one of 30 headings that no topic uses: 24 inquiry skills of the Australian humanities program, which are a method and not a topic, and 6 optional sport modules of the Russian program.
- One topic is a wish of the owner and not a subject of the programs: `numbers.board-games`. One program names chess, as an optional module.
- Arts for ages 5 to 10 rests on 4 countries. Three topics rest on one country: `numbers.roman-numerals`, `people.prehistory`, and `people.religious-cultures`.

## The work order

`TASKS.md` is the one work order for an agent that fills the base. It names each stage, what the stage needs, and its paid cap. The full task of a stage is a file in `prompts/`.

## More plans

| Folder | Content |
| --- | --- |
| `fill-5-7/` | The work list of the 71 screen topics of the band `5-7`, in the form of `fill-3-5/`: 100 new pictures (all on `main` now), 8 ready screens, 8 sounds. |
| `fill-8-10/` | The plan of the 109 screen topics of the band `8-10`. `plan.json` has one record for each topic: typical requests, 2 to 5 things that the child does (`activities`, with `check` when the screen itself says right or wrong), the pictures, the visualizations made with code (`tools`), the ready screens, the sounds, the country side, and the points that wait for the owner (`owner`). The field `waits` says what each item needs: the base of today (`now`), new pictures, a stage of the work order, or a kind that no stage builds. `pictures.json`: 112 new pictures in 3 batches. `tools.json`: 69 tools. `kinds.json`: the new kinds of the band. `ready-games.json`: 101 ready games. The records are a plan: no ready screen of it was compiled, and no build note was tested. |
| `more/` | A study of the kinds of ready material that cut across the topics, and that a plan by topics missed: backgrounds (`backgrounds.json`, 24 with the draft of their style text), simple notation and graphs (`math.json`), board games (`board.json`), and the weather (`weather.json`). `gaps.json` gives the counts of the requests, goals, and topics that need each kind, what the kit does today, and what is content only or needs code. `other.json` ranks the other kinds that a count shows. |
| `depth/` | A study of what a child can do in each of the 124 screen topics of ages 3 to 7: 377 activities of 23 kinds (`activities.json`), each kind with what the screen checks and how a template can build it (`kinds.json`), the visualizations made with code that topics share (`tools.json`), and 109 ready screens worth writing (`ready-screens.json`). |
| `country/CODE/` | The plan of the version of a country (`ru`, `us`, `gb`, `cn`): for each topic with a country side, the things of that country, how to make each one right (`kit`, `photo`, `image model`, `text`), the fact with its link, and what waits for a decision (`open`) or for a checked source (`todo`). `later.json` lists the topics of the band `8-10`. |

## The order of the fill

The base is filled and released by age band: `3-5` first, then `5-7`, then `8-10`.

## The work list of ages 3 to 5

`fill-3-5/` is the work list for the 53 screen topics of the band `3-5`.

| File | Content |
| --- | --- |
| `fill-3-5/plan.json` | One record for each topic: typical requests (`screens`) with the screen kind of each, the pictures that these screens need (`have`: an entry of the base, `new`: a picture to make), the ready screens and the sounds worth making, and what no screen kind can show yet (`gap`). |
| `fill-3-5/pictures.json` | Each new picture one time: its id, its names, one line of what it shows, the topics that use it, its priority, and its batch. |

- 150 new pictures in 4 batches: 43, 51, 42, and 14.
- Batch 1 completes the topics that have no picture today. It holds three pictures of people as a sample of their look: `people.family.mother`, `people.jobs.doctor`, and `people.children.wave`.
- Batch 4 holds 14 more pictures of people. It waits for a decision on the look of people. The pictures of people in batch 2 wait for it too.
- 6 new ready screens. Two need only pictures of the base and of batch 1: `space.sky.day_parts` and `body.outside.five_senses`.
- 25 sounds. The base has no sound and no sound generator yet, so no batch makes a sound.
- The `line` of a new picture is the start of its `recipe`. A fill agent writes the entry by `content/GUIDE.md`.
- The field `topics` of the entries before this plan holds topic ids of an earlier draft. A fill agent writes the ids of `topics.json` into each entry that it adds or that a record names under `have`.
- `screens[].kind` `read` is a reading screen that the app does not have yet. No ready screen uses it.
