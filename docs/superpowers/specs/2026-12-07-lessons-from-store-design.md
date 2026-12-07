# Talk and lessons from the Content Store: design of the prototype

Date: 2026-12-07. Status: waits for the approval of the owner.
Code base: Alpha 59 (`d720d544`), work copy `/Users/egavrin/Documents/alpha/alphy-lessons`.
Source of the task: the brief of the owner "ТЗ на PoC Alphy: уроки, которые собираются из базы на лету" (four examples; this design covers the first, "Путь света", and names what the second needs).

## Intent

Prove one hypothesis: the app takes knowledge from one base at question time, fast, in two modes on one infrastructure.
- Live mode: in the voice talk, a question gets its answer from the base at once: a view on the screen and an explanation by voice. A follow-up question leads to the next subject the same way.
- Lesson mode: on request, the app builds a lesson of several steps ahead from the same data.
The base holds checked facts, typed links between concepts, pictures, and interactive scenes.
The base holds no lesson route. The app selects the start, the scenes, and the words between them at question time.
A scene owns its physics, its mechanics, and the right answer. The model owns none of them.

## Goals

- G1. Live: the question «Почему небо голубое?» opens the sky view and tells its steps; the view is on the screen before the first spoken word.
- G2. Live: the question «Откуда у листа энергия?» opens the leaf, and a follow-up question leads to the chloroplast.
- G3. Lesson: only the broad request «Покажи весь путь от галактики до листа» gives the route of six subjects: Milky Way, Solar System, Earth, blue sky, leaf, chloroplast.
- G4. When the source of the link "sky to leaf" is removed from the base, no lesson and no offer contains that move.
- G5. At the leaf, the lesson waits until the learner turns the light off and on in the scene.
- G6. Each lesson ends with a new task, and the app records the route, the source ids, the scenes, and the answer.

## Non-goals of this proof

- The ship, the climate chart, and the expression tree (examples 2 to 4). The ship is the next proof.
- A fill of the whole map. The base gets six subjects.
- A public or remote store. The store stays on the Mac of the owner.

## Anti-goals

- A route, an order of frames, or a scene name in app code or in a prompt for one lesson (rule "no hardcoded behavior").
- A move between frames that no stored link with a source supports.
- A sentence of the lesson that no stored card supports.

## Words of the owner (2026-12-07, second round)

- No prepared lessons. The map is filled; the demo part of it gets real content: explanations, pictures, 3D, interactive scenes. The map grows when the demo needs more.
- Both modes run on one infrastructure. The live mode shows speed. The lesson mode shows a lesson built from the data of the base.
- An explanation is a telling for its listener: narrative, by steps, interesting and useful. Creative writing of the explanation is wanted. The prompts must hold these rules. Papermorph is a source of such rules.
- The fill of the base goes through Cortex.
- The store address is on the home network now and a server later.

## Approaches

1. **One stored form for both modes (chosen): an explanation is a list of teaching steps.** The store keeps each subject as steps. The live mode tells the steps of the found subject. The lesson mode joins the steps of several subjects along stored links. The model writes no facts at question time.
2. A model plans and writes each lesson from cards at question time. It is slow (a long call before the first picture) and gives two code paths.
3. Code walks the links with no model. The route logic is then code: the hardcode that the owner does not want.

## Two layers of text (answer to "creative rewriting")

- **Cards are exact.** A card is one claim with a word-for-word quote and its source. The quote check stays as it is. A model that rewrites a quote loses the card.
- **Steps are free.** A step is the telling: own words, examples, comparisons, a question to the learner. Each step names the cards that support it, and a check compares the step with those cards. Creative writing lives here.

## The stored form: teaching steps

Each subject has 3 to 7 steps. A step has:
- `idea`: the one new thought of the step, in one sentence;
- `text`: the telling of that thought, written for the ear;
- `cards`: the ids of the cards that support it;
- `show`: a view of the subject and, for a scene, the action that the step triggers (the picture carries the explanation);
- optional `ask`: a question to the learner about what the steps before taught, with the expected answer and the card that proves it. A scene step may wait for an action of the learner in place of a spoken answer.

The last step of a subject is a short wrap: what to remember.

### Rules of the step writer (Sentinel text stage prompt)

From the telling rules of the app (kit/prompt.md, "Telling") and from Papermorph (`references/lessons/authoring.md`, `lessons.md`):
- The direct answer to the main question of the subject is the first step.
- One new thought in a step. Each step says what carries over from the step before.
- Explain why, not only how. The change on the picture is the argument: name what the eye watches and what changes.
- Open on the subject: the first words name the thing on the screen.
- Write what the sources teach, not their wording: own explanations and own examples.
- A check comes only after the steps that teach its content, and a teaching step stands between two checks.
- The same word names the same thing in all steps of a subject.
- Never bend a fact to make a sentence simpler: leave a detail out.
- One text for all ages (decision of the owner, earlier). The app fits the listener at speak time with its own listener rules.

## What the two modes do

### Live mode
1. The spoken question goes to the store beside the present routing: `POST /api/lesson/pack`.
2. When the pack has a subject above the match limit, the app opens the view of its first step at once, with no model call.
3. The voice tells the steps: the chat model retells the stored `text` of each step for the listener, with the stored text as its only source, and the walk triggers the `show` of each step.
4. The offer after the answer comes from the typed links of the subject, not from free ideas.
5. With no match, the app behaves as today.

### Lesson mode
1. On a request for a lesson or a broad request, the app asks the model for a route only: a list of 2 to 6 subjects of the pack, each joined to the one before by a stored link.
2. The app checks the route: each subject and each link is in the pack. One fault gives one repair call; a second fault gives the live mode.
3. The walk plays the stored steps of each subject in the order of the route, with the checks, and ends with a wrap and a new task.
4. A question in the middle is a live-mode turn; «Продолжай» returns to the same step of the lesson.

## What exists (Alpha 59 and the store)

- Stored 3D scenes with actions, opened with no model call: `StoredScene` (`tools/three/StoredScene.kt`), contract in `content/GUIDE.md` "A scene". A spoken press reaches a scene as an action event.
- The bundled catalog already has the scenes of this lesson: `space.sky.milky_way_scene`, `space.scenes.solar_system`, `space.scenes.earth`, `world.weather.sky_blue_scene`, `world.plants.leaf_light_scene`, `world.plants.leaf_cell_scene`, `chem.molecules.chlorophyll_scene`.
- A walk by steps with exact sentences: `StageNarrator` speaks `sayK` lines as written, stops on speech, and continues on «Продолжай».
- An external lookup pattern: `ExaSearch` with `CloudHttp`, `CloudFailure`, and a loopback base for tests.
- The profile of interests (`InterestProfile`) and the offer of a next step.
- The store: subjects, claim cards with quotes and sources, views with files by hash, a scene host, search by meaning, and map subjects with "requires" links.

## What is missing

- Typed links between subjects, each with its proving card.
- A request that gives the pack of a question.
- Access to the store from a phone: the store listens only on the Mac, and the app forbids HTTP outside the phone.
- A walk across several views. Today a walk is the steps of one ready screen, and a 3D scene has no walk.
- A wait for an action of the learner inside a scene.

## Design

### Store

- **Typed links.** A new record: `{from, to, kind, claim}`. `kind` is one of `inside` (находится внутри), `explains` (объясняет явление), `feeds` (даёт энергию для процесса), `needs` (the present "requires"). `claim` is the id of a checked card of the `from` or the `to` subject. The store refuses a link whose card is absent or not checked. When a card leaves the store, its links leave with it (G4).
- **Views with actions.** A scene view keeps the action list of the app contract (`id`, names, line) and one optional field `waits`: the name of a field of the scene snapshot that tells that the learner did the action (for the leaf: the light was off and is on again).
- **Pack request.** `POST /api/lesson/pack` with `{q, lang, limit}` answers:
  - `subjects`: the nearest subjects of the question by the present search, then each subject one or two links away, at most `limit` (default 12);
  - `steps` of those subjects, and the `cards` that the steps name: `{id, subject, text, source}` (checked cards only);
  - `links` between those subjects;
  - `views` of those subjects: `{id, subject, kind, actions, waits, files}`.
- **Read-only side.** `serve --lan` makes the store listen on the local network. A request from another machine may use only `GET` of pages, files, scenes, and `POST /api/lesson/pack` and `/api/search`. Every write stays for the Mac itself.
- **Scene format.** The store takes the scene format of the app (`contract: 1`) as it is, so that one scene file runs in the store site and in the app.

### Data

- Six subjects: the Milky Way, the Solar System, the Earth, the blue sky (scattering), the leaf, the chloroplast and photosynthesis.
- Sentinel fills their cards from real sources in the new way "by source": it reads each source one time and makes the cards for all subjects that the source feeds. This is also the trial of that way.
- Sentinel writes the steps of each subject through Cortex by the rules of the step writer. The card stage is measured on Cortex against Flash: Cortex rewrote quotes in the intake test (484 items lost against 309 on Flash), so the card stage stays on the model that keeps more cards.
- Links with their cards: `inside` for galaxy, system, and planet; `explains` for scattering and the sky; `feeds` for sunlight and photosynthesis; one link for the two paths of light after the atmosphere (part scatters, part reaches the leaf).
- The seven scenes come from the content base of the app into the store as views. `leaf_light_scene` gets the light switch and the `waits` field if it has none.
- Two fixed checks of meaning become test cases: blue light scatters more, and not only blue light scatters; photosynthesis needs light, not the sky.

### App

- **Setting.** Settings gets the field «Адрес хранилища» (empty by default). An empty field means no store and today's behavior.
- **Client.** `ContentStoreClient` follows the `ExaSearch` pattern: `pack(question, lang)`, file by hash with a disk cache, timeout 6 s. A failure or a timeout gives today's behavior with no error on the stage.
- **Network rule.** The app permits HTTP only to the address of the setting, and only when that address is a private one (10.x, 172.16 to 172.31, 192.168.x, or the emulator host 10.0.2.2). See "Decisions of the owner", D1.
- **Live turn and route call.** See "What the two modes do". The route call is a new routing kind `lesson` that returns only subject ids and link ids.
- **Check in the app.** `RouteCheck` accepts a route only when each subject and each link is in the pack and each link joins its two subjects.
- **Walk.** `StoreWalk` plays stored steps in both modes: it opens the view of a step (a stored scene or picture from store files, with no model call), tells the step through the present narrator, triggers the action of the step, and at a step that waits holds until the snapshot field changes or the learner says to continue. A question of the learner stops the walk as today; «Продолжай» continues from the same step.
- **New task.** The last frame asks one task that the pack supports (a card that the lesson did not say). The answer of the learner goes through the present talk. The app does not grade it in this proof; it records it.
- **Record.** Each lesson writes one record: question, frames with subject, view, link, card ids, source ids, the wait result, the task, and the answer. Settings → Голос → Проверка shows the last record, like the block of the last walk.

## Tests

- Store: links refuse a missing or unchecked card; a removed card removes its links; the pack of the three questions holds the expected subjects; a write from a non-loopback address is refused.
- App, free (scripted voice, scripted chat, a fake store on loopback): the check refuses each fault kind; a valid plan walks its frames in order with exact sentences; a `wait` frame holds and continues; a question stops and «Продолжай» resumes at the same sentence; no setting gives today's behavior; a store timeout gives today's behavior.
- App, paid (the real chat model, the real store with the six subjects, no voice cost): G1 to G4 as a table of routes for the three questions, 3 runs each, and the same after the removal of the link source. Budget: at most 60 model calls.
- On the phone of the owner: one spoken run of each question, with the record.

## Stages

1. Store: links, pack, read-only side, scene format, tests. Data: six subjects, links, seven scenes.
2. App: setting, client, network rule, plan kind, check, walk, record, tests. Release on the word of the owner.

## Decisions of the owner

- D1. A release build today forbids all plain HTTP. The address setting needs plain HTTP to one private address. The other way is a debug build for this proof only, with no change of the release. Recommended: the private-address rule, because the owner tests releases on his phone.
- D2. The retelling and the route call use the chat model of the app with the key of the owner (paid, like each spoken answer). The recommended budget of the paid check is 60 calls.
- D3. The lesson appears only when the store address is set. With no address, the app behaves as Alpha 59.

## Limits known before the build

- Live mode: the view opens after the store answer (target under 0.3 s on the home network, measured in stage 2). The first spoken words wait for the retelling call, like a spoken answer today.
- Lesson mode: one short route call before the first step (expected 2 to 5 s, measured in stage 2).
- The camera moves only by the actions that a scene has. A scene with no fitting action shows its default view.
- The emulators of the test rig have no WebView that runs 3D, so free tests use ready screens as views; 3D runs only on the phone.
- The app does not check that a sentence means what its card says; it checks only that the card exists. The meaning check stays in the store fill (Sentinel).
