# The content base: ready pictures, sounds, and screens, found at a request

Date: 2026-11-29. Base: `7f103f6` (Alpha 26). Status: approved by the owner on 2026-11-29 (stages 1 to 4). Build plan: `docs/superpowers/plans/2026-11-29-content-base.md`.

## 1. Intent

The owner wants a base of ready things that the app finds at the moment of a request and puts on the screen:
pictures (generated, or from Wikipedia or a search), sounds, and ready screens with code (a visualization, an animation, an interactive thing).
The base is inside the app for now, up to about 500 MB. Later it can live on his server.

His main requirement (2026-11-29): the base is extensible with no change of code.
A person or an agent adds files to a ready folder structure, with a description of each thing, and runs one command that updates the index.
A fill agent (Codex or a different one) can then walk a plan and fill the base, independent of how the app looks.

The first use is a test stand for small children: questions of preschool and primary school age.
The plan of what to fill is a general list of knowledge for ages 3 to 10. It follows no one country: it takes from the programs of Singapore, England, Canada, China, and others.
The main session builds the architecture, the screen templates, and the search. It does not spend its limit on the fill.

His rule for the format: a thing of the base is the same kind of thing that the app generates today. No new safety scheme.

## 2. Present state

- The library is inside the APK: 20 ready pictures and 8 vector figures (`kit/library/objects/AREA/NAME.json` with `NAME.webp`, 1.1 MB).
- `kit/build.js` writes the entries into the kit bundle (`kit/src/catalog.js`, 17 KB for 28 entries) and into the asset `library/catalog.json` for the search.
- At a request, `semantic/LibrarySearch.kt` ranks the entries with the embedding model of the phone (EmbeddingGemma, 768 numbers for each text). It gives the model at most 24 entries within 150 ms. The phone makes the vectors of the entries one time and keeps them.
- The model places an entry with `use(NAME, X, Y, SIZE)`. The canvas draws a picture only from the library assets.
- Each screen is a short text file that the kit compiles, or a definition with its own JavaScript that runs in the sandbox. The app can change a shown screen: the model writes only the changed lines.
- The app has no sound that a screen plays.
- Limits of today that stop a large base: each entry is in the kit bundle, the library allows 3 MB of pictures, and a new entry kind needs code.

Other work of the owner (read on 2026-11-29, not changed): the "prepared curriculum" of four other worktrees and its source pack `/Users/egavrin/Documents/alpha/outputs/alphy-preschool-35/`.

- The pack has 116 goals of two programs (the Russian preschool program and the Singapore framework "Nurturing Early Learners" 2022), all for ages 5 to 6, each with its locator and a link (`curriculum/goals.json`, `sources.json`).
- Its `crosswalk.json` has 25 own objectives with ids such as `math.count-objects`. Each one names the goals of both programs that it serves, how well they agree (shared, partial, specific), and how it is delivered (screen, adult, offline, planned).
- It has 31 ready games, about 180 pictures (WebP), and about 415 sound clips (WAV). A spoken request finds a game by its words, and the first picture came 1.2 to 2.9 s after the speech in its live check.
- Its limits against the requirement of this design: the request is matched by words and not by the embedding search, and each game has a code file of its own in the app.

## 3. Goals

- G1. To add a thing is to add files: one folder for each entry with one description file. No code changes, and no file outside that folder changes by hand.
- G2. One command checks the entries and writes the index. The app reads only the index and the files that it names.
- G3. One search over all kinds. The model gets the fitting pictures, sounds, and screens and decides what to show and in which configuration.
- G4. A fill agent needs only the content folder, its guide, and the plan. It needs no knowledge of the app code.
- G5. The plan of what to fill is data in the same folder: a tree of topics with planned entries. A report shows what is filled.
- G6. The size holds: 10,000 entries and 500 MB, with the search inside the wait of 150 ms.
- G7. The first picture of a screen comes no later than in Alpha 26.

Not part of this design: the server (the same folder and index go there later), the fill of the whole plan, and a screen that manages the base.
Anti-goals: a change of code for a new entry or a new topic, a catalog inside the kit bundle, and an entry format that depends on the look of one screen.

## 4. The content folder

```
content/
  GUIDE.md                      how to fill: one recipe for each kind, with the checks
  plan/tree.json                the topics: areas, topics, goals, ages
  entries/AREA/TOPIC/NAME/
    entry.json                  the description of the entry
    picture.webp | sound.ogg | screen.plan | screen.json
  index/                        written by the build command only
    catalog.json                the entries that passed the checks: search texts, files, sizes, hashes
    vectors.bin                 optional: the vectors of the search texts, with the signature of the model
    coverage.md                 the plan against the filled entries
```

`entry.json`, the same fields for each kind:

```json
{
  "id": "world.animals.lion",
  "kind": "picture",
  "status": "planned",
  "names": {"ru": ["лев"], "en": ["lion"]},
  "line": {"ru": "Лев, большая кошка саванны", "en": "A lion, the big cat of the savanna"},
  "words": {"ru": ["грива", "хищник", "Африка"], "en": ["mane", "predator", "Africa"]},
  "topics": ["world.animals"],
  "ages": [3, 10],
  "file": "picture.webp",
  "source": {"made": "image model", "credit": "", "link": ""},
  "recipe": "One lion, whole body, side view, on a plain background."
}
```

- `kind` is `picture`, `sound`, or `screen`. A kind adds only its own few fields: a picture can have `parts` (the points of a diagram), a sound has its length, and a screen has its `settings` (the names and ranges of the values that a control can set).
- `status` is `planned` (a description with no file), `filled`, or `checked`. Only a checked entry goes into the index.
- `names`, `line`, and `words` are the text of the search. Each language is optional.
- `topics` joins the entry to the plan. `recipe` tells a fill agent what to make.
- `source` holds the credit and the link of a picture or a sound from outside. The screen shows it.
- An entry of the library of today becomes such a folder, so the app has one library.

## 5. The index and the checks

One command (`bun content/build.js`) does this:

- It checks each entry against the schema and the limits of its kind: the picture format and size, the sound format, length, and loudness, and for a screen a clean compile and a run in the behavior checker of the kit.
- It writes `index/catalog.json` with each checked entry, the hash and the size of each file, and the format version.
- It writes review sheets (HTML pages) of the new pictures, sounds, and screens, so a person looks at sheets and not at single files.
- It writes `coverage.md`: for each topic of the plan, how many entries are planned, filled, and checked.
- It copies the index and the files into the assets of the app.

The vectors: the phone makes the vector of each entry text one time, as today, and keeps it. The index can also hold ready vectors with the signature of the model, and the phone then takes them. Assumption: a desktop run of the same model gives vectors that rank as the phone's vectors. A test of stage 0 decides it.

## 6. The path of a request

1. The host makes the vector of the request (as today) and ranks the index. It takes the best entries of each kind, such as 12 pictures, 4 sounds, and 8 screens.
2. The model gets them under the request as short lines: the id, the kind, the line, and for a screen its settings.
3. The model replies with a template of the dialogue (section 7) that names entries by id, or it takes a screen entry as it is or with changed lines, or it writes a new screen as today.
4. The host gives the kit the descriptions of only the named entries with each compile. The kit bundle holds no catalog.
5. The host draws a picture and plays a sound from the files of the index, by id. A file that is missing or faulty makes that entry a name that the base does not have, as today.

The model decides. The host adds no rule about which entry a request gets.

## 7. Templates of the dialogue that use entries

The templates stay ready plans (Alpha 25). The first set for the stand:

| Template | What it shows | Entries |
| --- | --- | --- |
| scene (today) | A drawing with objects, a control, a caption | Pictures as objects |
| show | One picture that fills the card, its source line under it, a caption | 1 picture, 0 or 1 sound |
| set | Some pictures side by side, one selected, its caption | 2 to 6 pictures, a sound for each |
| collect (today) | A counting task | A picture as the piece |
| a ready screen | A visualization from the base, as it is or with changed lines | 1 screen |
| read | The units of a word or a short sentence in tiles, the lit unit, a stepper, a caption | 0 or 1 picture |

The look of each new template needs a drawn sample that the owner selects before its build.

### 7.1 The reading frame

The owner ordered one frame for reading in every language, and he accepted its drawn sample (`evidence/content/read/sample.html`). The template `read` builds it (`kit/README.md`, section "The template read").

- The unit rule: the model writes each unit as a whole text, such as a letter, a letter group, a syllable, a character, or a word. The kit cuts no text and holds no table, word, or rule of a language. A width rule by Unicode ranges sets the text size for each script.
- The marks are the same for each script: the ring of the lit unit, up to 3 kinds as a color of the text or a colored chip with a legend, one accent mark over a unit, a small line over a unit (pinyin, a reading, a transcription), the direction of the row with an optional arrow, and joined units with a last step for the whole word.
- A tap on a tile, a step of the stepper, and the walk of the voice light a unit. Under the card there are the stepper and the caption only.
- The voice rule: each say line of a step is a syllable, a word, or a sentence. The voice never says one letter or one sound alone.
- Not in the frame: stroke order (it needs stroke data for each script), the sound of a unit, and a sound button.

## 8. Sound

- A sound entry is a short file (an animal, an instrument, a letter). A screen has a button that plays it, and the voice can ask for it.
- Risk: the phone plays the sound while the live voice listens, so the microphone hears it. The voice can take it for speech and stop or answer.
- Stage 0 tests this with three sounds in a live talk, before a plan depends on sound.

## 9. The plan of what to fill

The plan takes the three shapes of the source pack, because they already join more than one program:

- `plan/sources.json`: the programs (Russia, Singapore, and next England, Canada, China, and others), each with its title and link.
- `plan/goals.json`: the goals of each program as that program states them, with an id such as `SG.num-ksd.3.5`, an area, an age band, a locator, and a link.
- `plan/topics.json`: our own topics, which follow no one country. A topic has an id such as `world.animals`, a title, an age band inside 3 to 10, the goals of each program that it serves, and how it is delivered (screen, adult, offline). An entry names its topics.

- The seed is the 116 goals and 25 objectives of the pack (ages 5 to 6). A research step adds the other programs and the ages 3 to 10.
- Each topic gets planned entries: descriptions with recipes and no file. Their count is the size of the fill work.
- The first slice that is filled is "animals": about 30 entries (pictures, sounds, and 3 visualizations), and counting to 10 with the collect task.

## 10. The fill

- `content/GUIDE.md` has one recipe for each kind:
  - a picture: the one style text for all pictures, the size, the background, and the conversion to WebP (the OpenAI image API);
  - a sound: the length, the loudness, and the format (ElevenLabs);
  - a screen: a file in the format of the app, with its settings, that passes the checker.
- A fill agent takes a planned entry, makes its file, sets `filled`, and runs the build command. The command sets `checked` or gives the fault.
- Each paid batch has a budget that the owner states. No key is in any file.
- The games of the prepared curriculum are a separate work of the owner. This base does not use them (his decision of 2026-11-29). The pack is read only as the seed of the plan.

## 11. The stand

- A set of questions of small children (first: about animals and counting), as the model check sets of today.
- For each question the report gives: the entries that the search found, the template and the entries that the model selected, the time, and a picture of the screen.
- Two numbers gate a change: how often the right entry is among the found ones, and how often the screen uses it.

## 12. Stages

Each stage is a finished part with its own release.

- Stage 0, three tests: a sound in a live talk (the missions of the other worktree play sound clips in the live voice, so its test records are read first), the vectors of a desktop run against the phone, and the time of the search with 10,000 entries.
- Stage 1, the base: the content folder, the build command, the index, the search over kinds, the kit with no catalog inside, the library of today moved into the folder, and the template `show`. The animals pictures come from a fill agent. The stand reports.
- Stage 2, sound and `set`: sound entries, the play button, and the template `set`.
- Stage 3, ready screens: screen entries, the reuse with changed lines, and the first visualizations from a fill agent.
- Stage 4, the wide plan: the tree for ages 3 to 10 with planned entries, and the guide for the fill. The fill then runs with no change of code.
- Later: the server as a store with the same folder and index.

## 13. Decisions that stay open

- The look of `show` and `set`. It blocks their build. The owner selects each from a drawn sample.
- The budgets of the paid picture and sound batches.
- The licence rule for a picture from Wikipedia: which licences the base accepts, and the text of the credit line.

## 14. Left to the builder

- The names of the reply forms and of the code files.
- The limits of each kind (the pixels and bytes of a picture, the seconds of a sound).
- How the kit gets the descriptions of the named entries, and how the vector file is read.

## 15. Acceptance

- A new picture entry shows in the app after these steps only: add its folder, run the build command, build the app. No code file changes.
- A request of the stand for a thing with a picture entry shows that picture, on the fast path, at the phone size and the fold size.
- With 10,000 entries in the index, the search gives its candidates inside 150 ms on the test phone.
- With an empty content folder, each check of Alpha 26 still passes.
