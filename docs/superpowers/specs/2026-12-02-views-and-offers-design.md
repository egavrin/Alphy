# Views of a subject and spoken offers

Date: 2026-12-02. Status: approved by the owner on 2026-12-02 with my choice on each open point («Повністю твоє вибір»). Nothing is built.

Source labels: **Requirement** (the owner said it), **Implementation choice** (my choice inside the requirements),
**Assumption** (not proved, with its test), **Unresolved decision** (the owner decides).

## 1. Intent

The owner wants the voice mode to act as a guide with prepared material of good quality.
One subject has more than one view: a real photo from the web, a stored picture, a stored 3D scene, a ready screen, a drawn screen.
The app shows the view that fits the request. The assistant offers another view, and «да» shows it.

His scenario: «покажи, как выглядит планета из космоса» gives a photo. The assistant says that it showed a photo and asks whether
the person wants a 3D visualization. The person says «да», and the 3D scene shows.

His second aim is the interaction: the assistant must not only tell. It offers a view and helps to look at a thing from different sides.

## 2. Present state (read on 2026-12-02)

- The content base holds 495 pictures, 124 ready screens, and 37 sounds: 24 MB in the APK. Its kinds are `picture`, `sound`, `screen`
  (`content/schema/entry.schema.json`). It has no 3D kind.
- A search on the device finds entries for a request: vectors of the embedding model and a word match (`semantic/LibrarySearch.kt`).
  It starts with each spoken request. Only the screen call gets its result: 24 pictures and 8 ready screens.
- The app runs a three.js scene already (`tools/three/`, guide text `AppAgentGuide.threeScene`): an ES module with
  `export async function createScene(context)`, runtime `threejs-worker` version 1, textures bound by `context.bindTexture`, turn and zoom
  by `OrbitControls`, native controls that send `action` events. The voice stage shows such an app (`DialogueStage.kt`).
  Today a model writes each scene for one request. three.js is in the APK (about 0.8 MB).
- The choice of a view is split in three places: the routing text (`PHOTO_SCREEN_RULE`, the image text), the screen call (it picks from the
  search result), and the voice, which does not know the base.
- The voice says each text of the chat model word for word and adds no offer of its own (`docs/voice-integration.md`, "Exact speech").
  So the routing step writes each offer.
- A «да» takes its meaning from the last three request and reply pairs in the routing call.
- A ready screen opens only through the screen call, which answers `take("ID")`. The kit compiles `take("ID")` with no model.
- A spoken press reaches the controls of a kit screen. It does not reach a 3D scene on the stage: `ThreeScenePane` gets no press flow.
- The kit reads a strict subset of SVG into drawing commands (`kit/src/svg.js`). The base has no file type for it.

## 3. Goals

- G1 (**Requirement**). A 3D scene is a stored entry: its code, its textures, and its description. The embedding search finds it as it
  finds a picture. His words: «Полный комплект. Это код, текстуры, дескрипшены… через точно так же базу эмбеддингов ищем».
- G2. A spoken request that a stored view fits opens that view with no screen call. The view is visible at most 1.0 s after the routing
  reply arrives (median of 10 runs on an emulator).
- G3 (**Requirement**). The assistant offers another view with no pressure: once for a topic is enough, and a new topic can get a new
  offer. His words: «на топик, наверное, одного раза достаточно… ненавязчиво периодически спрашивать».
- G4 (**Requirement**). «Да» after an offer shows the offered view.
- G5. In a 3D scene the assistant names what the scene can show and runs it on a spoken request.
- G6 (**Requirement**, his standing rule). The model decides which view fits and whether to offer. No fixed rule picks a view.
- G8 (**Requirement**, added 2026-12-02: «нужно добавить»). A turn that the voice answers alone also gets a stored view and an offer.
  The follow call gets the views and can name a view and an offer (plan O8 and O9).
- G9 (**Requirement**, added 2026-12-02, no design yet). The visualization can go from one domain to the next for one thing, such as
  from biology to chemistry to physics: «то чего обычные учителя обычно не могут показать». The plan holds it as stage 4.
- G7 (**Requirement**). The scenes can live in their own repository later, filled by another person, and Alphy uses them as a library.
  So the scene format has a version and needs no app code.

## 4. Non-goals

- A separate repository, a download from a server, or the common search endpoint. The format permits them later.
- View chips on the stage. The owner chose the spoken offer.
- The typed chat.
- A new 3D engine, or a viewer kind for model files.
- More content than the first set of section 9.

## 5. Anti-goals

- An offer of a view that does not exist or does not open.
- An offer in each answer, or a repeat after a refusal.
- A scene with an empty or broken first frame on the phone.
- A slower answer: the median time of the routing step must not grow by more than 0.2 s.
- A view that a score limit picks with no model.

## 6. Approaches

1. **Stored views as a list in the routing step (chosen).** The search result goes to the routing step as a short list. The routing step
   answers, names the view to show, and can add one offer. A named stored view opens with no screen call. No new call.
2. **The same, plus a fast «да» (chosen as the optimization step).** While an offer waits, the voice classifier catches «да», and the
   app opens the view with no routing step. Gain: the time of one routing call. Risk: a false «да».
3. **The same, plus view chips on the stage.** Not chosen: it adds a control row.
4. **Fixed rules with no model.** Dropped: it breaks G6.

The owner chose 1 with 2: «давай то, что ты рекомендуешь, вариант 1… Да, с оптимизацией».

Storage (**Implementation choice**): scenes start as a new kind in the present base. A separate repository is also permitted (G7),
and the format does not change then.

## 7. Design

### 7.1 A scene entry

Folder `content/entries/AREA/TOPIC/NAME/`, as each other entry:

```
entry.json        the description
scene.js          the code: an ES module with createScene(context)
textures/*.webp   the pictures of its textures, if any
```

New fields of `entry.json` for the kind `scene`:

| Field | Meaning |
| --- | --- |
| `kind` | `scene` |
| `file` | `scene.js` |
| `contract` | `1`: the version of the scene contract (runtime `threejs-worker` version 1). |
| `textures` | A list of `{slot, file, source}`. `slot` is the name that `scene.js` gives to `context.bindTexture`. `source` has `made`, `credit`, `link`, as a picture has. |
| `actions` | A list of `{id, names, line}`: a thing that the scene can show, such as the night side. `names` and `line` have `ru` and `en`. |
| `opener` | One short sentence in `ru` and `en` that the voice says when the scene opens with no model call (stage 3). |

The fields `id`, `names`, `line`, `words`, `topics`, `ages`, `status`, and `source` keep their present meaning.

Rules of `scene.js` (the present contract, with no change):

- It uses only `context`: `THREE`, `addons`, `canvas`, `input`, `state`, `viewport`, `bindTexture`. No DOM, no `fetch`, no `import`, no URL.
- It draws its first frame before `createScene` returns. The host refuses a first frame that shows only the background.
- The finger turns and zooms the scene (`OrbitControls`). With no touch, the scene turns slowly.
- `event(e)` gets an `action` event with the `id` of an action of `entry.json`.

Limits (**Implementation choice**, from the owner's size estimate): `scene.js` at most 64 KB. One texture at most 400 KB and
2048 x 1024 pixels. One scene at most 1 MB. The build fails an entry over a limit.

The build (`content/build.js`) checks the fields, the files, the limits, that each `slot` of `scene.js` has a texture, and that
`scene.js` parses as a module that exports `createScene`. It copies a checked scene to the assets and writes it to the catalog.
The build has no WebGL, so a device test checks the first frame of each shipped scene.

`content/GUIDE.md` gets a section "A scene" with this contract and one example scene, so a fill agent needs no app knowledge.

### 7.2 The search

- `LibraryEntry.kind` gets `scene`. The search ranks scenes with the same vectors and word match.
- The text of the search is the request and the title of the screen on the stage (**Implementation choice**). So «а в 3D есть?»
  finds the views of the shown subject. Today the text is the request only.
- The views of a request are at most 3 scenes and 3 ready screens.
- A stored picture is no view of its own in stages 1 to 3 (**Implementation choice**, see U3). It shows as today: the screen call
  picks it from its candidates and draws a screen with it. The owner named stored pictures as a kind, so this is a limit, not a cut.
- The screen call gets no scene among its candidates: `ShellViewModel.candidates` removes them, since a template cannot hold a scene.
- The pseudo view `photos` is in the list when the photo search is ready (search on and an Exa key).
- The routing step waits at most 150 ms for the search (`LIBRARY_WAIT_MS`). A later result gives the routing step no stored view.
- A device that cannot run a three.js scene (`ThreeSceneWebView.available()` is false) lists no scene.

The base gets no link field between the views of one subject in the first stages (**Implementation choice**). The search finds them.
Add a link only when the live check shows that an offer misses a view of the shown subject.

### 7.3 The routing step

Only the routing step of a spoken request gets the views and the new keys. The follow call and the typed chat do not change.
A talk is one run of the voice mode, from its start to its end.

Input, as host lines after the present text:

- The views: one line for each, with its id, its kind, its one line, and the names of the actions of a scene.
- The offers of this talk: the names of the views that the assistant offered before.
- The offer that waits, if any: its id and its name.

Output: three more string keys of the decision.

| Key | Meaning |
| --- | --- |
| `view` | The id of a listed view to show, or empty. Only the kind `screen` can have it. |
| `offer` | The id of a listed view that the assistant offers, or empty. |
| `offer_text` | The one sentence of the offer, or empty. |

The host builds the spoken text: `text`, then `offer_text` only when `offer` names a listed view that was not offered before.
So an offer of a view that does not exist never reaches the voice. The text of the answer itself holds no offer.

The routing text (the system prompt change) states these rules. The words are the builder's, and a model check of section 10 proves them.

- Pick the view that fits what the person wants. A real look of a thing: web photos, as today. To turn a thing, to see it from each
  side, in space, or in motion: a listed 3D scene. A lesson: a listed ready screen. Else a drawn screen, as today.
- A direct request for a view («покажи Землю в 3D») shows it at once.
- Offer at most one view, only a listed one, only when it adds something to what the person got now.
- The offer is one short sentence with a light question, such as «Хочешь покрутить её в 3D?».
- The model reads the offers of this talk and gives no second offer for the same topic. A new topic can get an offer.
- No offer after a refusal in the turn before, during a task screen, during a walk through steps, or during a phone action.
- «Да» to the offer that waits gives `view` with its id.
- When a 3D scene opens, the answer can name at most two actions of the scene: «Крути пальцем. Могу показать ночную сторону.».
- A stored scene has no spoken change of its code (**Implementation choice**). A request to change it gets an action of the scene,
  an answer, or a new screen. Change this when the owner asks for changes of a stored scene by voice.
- `view` with the value `photos` is a request for the photo screen. The host runs the present screen call for it and gives the
  photo grant also when the base has a picture of the thing (**Implementation choice**). Today such a request gets no web photos:
  `ShellViewModel.startPhotos` refuses the grant when `LibrarySearch.hasPicture` is true, and the base has the Earth, the Moon, and
  the Sun. Without this change the owner's scenario (a photo, then the 3D scene) cannot start for the first scenes.
  The photo search can start at the routing reply, earlier than today.

Host limits beside the model (**Implementation choice**): the host never passes an offer of the same view twice in one talk,
and at most one offer in one answer. The model judges what one topic is (G6).

### 7.4 Opening a stored view

- **A scene.** The host builds the app that the contract needs from the entry: the title (the name of the entry in the language of
  the talk), the source (`scene.js`), the textures (put into the scene asset store one time, by the hash of the file), the actions,
  and the runtime. It stores the app in the chat as each other app, and the stage shows it by the present path.
  The scene side of the texture contract does not change: the worker gets a list of approved textures (`target`, `id`, `mime`, `wrap`),
  and `bindTexture` reads from it. Today the host makes that list only from generated images. It gets the textures of an entry as a
  second source.
  The actions have no buttons (**Implementation choice**, see U4): the routing step gets them as the controls of the shown screen, and
  the host sends the `action` event. The owner said before that he wants no more controls.
  The stored app keeps a copy of the code and the textures, with the id and the hash of its entry (**Implementation choice**).
  When the base has a newer checked version of that entry, the next open takes it. So a fix of a scene reaches an old chat, and a
  removed entry leaves the last copy.
  A language with no name in the entry uses `en`.
  The code runs in the present sandbox of a generated scene. So code from another repository gets no more access than a scene that a
  model writes today.
- **A ready screen.** The host compiles `take("ID", lang="xx")` with no model call.
- **Web photos.** As today, through the screen call.
- **A failure.** A scene whose first frame fails does not show. The host runs the present screen call for the request, writes one log
  line with the id of the entry and the failure code, and does not list that scene again in this app run.

### 7.5 The voice

- The voice says the answer and the valid offer word for word, as each other text.
- The offer goes out when the view of its answer is visible, as a second text, not with the answer (**Implementation choice**).
  The answer of a screen is said at the start of the screen, and photos came 4.4 to 6.6 s later in the runs of 2026-12-02. So an
  offer with the answer would sound before the photos show. When the person starts a new turn first, the offer is dropped and
  does not count as made.
- A question that the voice answers alone, with no hand-off, is covered in stage 2 (G8): the follow call gets the views, and the host
  sends its offer after the answer of the voice ends.
- The bridge keeps the offer that waits. A new screen, a turn that is not about the offer, and the end of the mode remove it.
- Scene actions: the stage gives the press flow to a 3D scene, so the routing kind `press` runs an action of the scene. The data of the
  shown screen that the routing step gets holds the actions of the scene as its controls.
- The fast «да» (stage 3): while an offer waits, the classifier question `user_command` has the value `accept`. At the end of a phrase
  with `accept` at a confidence of at least 0.6, the host opens the view and the voice says its `opener`. No routing call runs.

### 7.6 Vector pictures

The owner named stored vector pictures as one kind of view. The kit reader of SVG exists. A later stage adds a second file type
of the kind `picture` that this reader converts at build time. It is not in stages 1 to 3 (see U3).

## 8. Stages

Each stage is a finished component with its own release.

1. **Stored scenes.** The kind `scene`, the build checks, the guide section, the search kind, `view` in the routing step, the direct
   open of a scene and of a ready screen, spoken actions of a scene, and the first set of scenes. After it: «Покажи Землю в 3D» opens
   the stored scene at once, and «покажи ночную сторону» works.
2. **Offers.** The views list rules, `offer` and `offer_text`, the offers of the talk, the offer that waits, «да», and the view
   `photos` with its grant (U5). After it: the owner's scenario works from the photo to the scene.
3. **The fast «да».** First a measure of «да» to a visible view in stage 2. Then the classifier value and the `opener`.

## 9. First content

**Implementation choice**, from the owner's words («планет… Солнечной системы… нашей планеты»): three scenes.

| Scene | Actions |
| --- | --- |
| Earth | Night side, clouds on and off, where we are. |
| Moon | Near side, far side. |
| Solar System | Orbits on and off, stop and go, to one planet. |

One Codex job writes the scenes from the guide section. I review each one, and the owner sees each one before the release
(pictures at the phone size and the fold size, in both themes, and one short recording of a turn).

## 10. Checks

- Free, kit and build: a scene entry with each fault stays `filled`. A good one becomes `checked` and is in the catalog.
- Free, device rehearsal with scripted replies: a `view` opens the stored scene with no screen call. An unknown `view` id runs the
  present screen call. An `offer` of an unlisted or repeated view gives no offer text. «Да» opens the view that waits.
  A spoken press runs a scene action. Each shipped scene passes the first frame check at the phone size and the fold size.
- Paid, model check of the routing text: 40 requests, 20 with a listed view that fits and 20 with none, two runs each.
  Pass: it names a listed view for a direct request in 18 of 20. It never names an unlisted id. It gives at most one offer.
  It gives no offer when no view is listed.
- Paid, in the app: two talks of six turns with a scripted voice and the real chat model, and one talk with the real voice at the end
  of stage 2.
- Time: G2, and the routing time before and after on 15 paired questions (section 5).
- Budget: at most 200 model requests for each stage, and one talk with the real voice for stage 2 and one for stage 3.

## 11. Left to the builder

- The state fields that a scene app needs, inside the present contract.
- The exact words of the routing text and of the views lines.
- Where the offers of a talk and the offer that waits live in the bridge.
- How the scene asset store takes a file of the base.

## 12. Assumptions

- A1 (measured once, 2026-12-02). One routing call took 4.1 s in a live run of «Покажи вомбата» on Alpha 41 (the record of the
  release session: the routing call ran from 1.97 to 6.07 s, and the first frame of the drawn screen came at 6.69 s). My first value
  of about 2 s was too low. What follows:
  - A stored view that the routing step names shows about as early as the first frame of a drawn screen. Its gain is that it is
    whole at once and of prepared quality, not a shorter wait for the first question.
  - The start of the photo search at the routing reply (7.3) gains about 0.6 s in that run, not about 2 s.
  - «Да» through the routing step costs about 4 s. So the fast «да» of stage 3 matters more than planned, and a walk along a path
    depends on it.
  Test: the jobs measure the routing time on 15 questions.
- A2 (checked on 2026-12-02). Real maps exist with a licence that permits use in the app. The planet maps of Solar System Scope
  are under CC BY 4.0, also for commercial use: 2K maps of the Earth (day, night, clouds), the Moon, the Sun, the eight planets, and
  the ring of Saturn. Its page says that some areas are filled with invented terrain. NASA material is not under copyright in the
  United States, with no NASA logo and no sign of endorsement. CC BY 4.0 needs a visible credit, and the app has no licence list.
  So stage 1 adds one plain row «Лицензии» in the settings (**Implementation choice**, plan R8).
- A3. The search finds the scene of a subject for a follow-up request when the text has the title of the shown screen.
  Test: the rehearsal of section 10 and the live talks.
- A4. A stored scene draws its first frame in less than 1 s after it opens, so G2 holds. Basis: none yet, the start time of the
  scene WebView is not measured. Test: stage 1 measures it on an emulator and on the owner's phone. When it fails, the owner
  decides on the limit of G2.
- A5. The first set adds at most 3 MB to the APK (three scenes of at most 1 MB). Test: the size of the release APK of stage 1.

## 13. Decisions (were unresolved; the owner gave each to my choice on 2026-12-02)

Decided: U1 real maps for real bodies, when their licence permits it (A2). U2 the three scenes of section 9. U3 a later stage.
U4 spoken only, no buttons. U5 the routing step can pick web photos for a thing that the base has as a picture.
The text below is the record of each question.

- U1. The look of the textures: real maps (the Earth as it is) or pictures of the image model in the one style of the library.
  It changes how each scene looks. My choice: real maps for real bodies.
- U2. The first set: are the three scenes of section 9 the right ones?
- U3. Stored pictures and vector pictures as views that open with no model call: is a later stage right, and which come first?
- U4. The actions of a scene: spoken only (my choice), or also a row of buttons under the scene.

```
A: spoken only (my choice)        B: with buttons
+------------------------+        +------------------------+
| Земля                  |        | Земля                  |
|                        |        |                        |
|      (3D scene)        |        |      (3D scene)        |
|                        |        |                        |
|                        |        | [Ночь] [Облака] [Мы]   |
+------------------------+        +------------------------+
| «Крути пальцем. Могу   |        | «Крути пальцем. Могу   |
|  показать ночную       |        |  показать ночную       |
|  сторону.»             |        |  сторону.»             |
+------------------------+        +------------------------+
```

- U5. Web photos for a thing that the base has as a picture (section 7.3): today the stored picture blocks the web photos.
  My choice: the routing step can pick web photos for such a thing. It needs his word, since it changes what «Как выглядит Земля?» shows.
