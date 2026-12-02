# Paths across domains, and the content of the demo

Date: 2026-12-02. Status: approved by the owner on 2026-12-02 («Approve all»), with U6 (true 3D molecules) and U7 (the fast «да» before the video) by my choice. Nothing is built. It extends `2026-12-02-views-and-offers-design.md` (goal G9).

## 1. Intent

The owner wants a promo video of the voice mode. The offer of another view is not enough for it. His words:
«нужно еще показать как визуализация может идти от например биологии к химии физике и тд - то чего обычные учителя обычно не могут показать».

His choices of 2026-12-02:

- Path A starts at the Milky Way, goes to the Solar System and the Earth («почему небо голубое»), comes down to a leaf, then to its
  molecule and the light.
- Path B is a breath: the lungs, oxygen in the blood, why gas moves.
- The two paths meet at the ring that chlorophyll and heme share.
- The views of the demo are prepared ahead as SVG and 3D.
- He records on his phone. ElevenLabs speaks the lines of the person, the voice mode answers and shows, and Claude edits the video.

## 2. Present state

- A stored 3D scene and the spoken offer are stages 1 and 2 of `plan.md`. Stage 1 is in build.
- The kit draws an SVG picture with steps and a spoken sentence for each step (the template head `picture`, since Alpha 32).
  No stored screen uses this head: the 124 stored screens use `scene`, `predict`, `set`, `collect`, and `cells`.
- The store has the ready screen `body.human.breath_lungs` (the lungs grow and shrink), and pictures of the galaxy, the Earth, three
  leaves, a water molecule, the lungs, and the heart.
- A scene cannot load other code. Each scene entry holds its whole code.
- PubChem has the atoms and the bonds of chlorophyll a and of heme, with flat places only. It has no 3D model of a molecule with a
  metal. Both records are downloaded (the owner permitted it).

## 3. Goals

- P1. A path is a stored entry: a chain of stops across domains. Each stop names a stored view and the sentence that leads to the next stop.
- P2. At a stop, the assistant can offer the next stop. «Да» or «дальше» opens it with no model call for its screen.
- P3. Two paths can cross: a stop of one path can lead to a stop of the other.
- P4. The two paths of the demo exist as prepared views of good quality (section 5).
- P5. The demo runs on the owner's phone with a release build.

## 4. Non-goals

- A path that the model invents for any thing. That stays as today: a drawn screen for each step.
- One unbroken zoom from the galaxy to the molecule. Each stop is its own view, with a short move between two stops.
- Paths for other subjects than the two of the demo.

## 5. The stops of the demo

| Path | Stop | Domain | View | State |
| --- | --- | --- | --- | --- |
| A | The Milky Way, with our place in it | Astronomy | 3D scene | New |
| A | The Solar System | Astronomy | 3D scene | Stage 1 |
| A | The Earth | Astronomy | 3D scene | Stage 1 |
| A | Why the sky is blue | Physics | SVG with steps | New |
| A | A leaf, cut through | Biology | Rendered picture with steps | New |
| A | A leaf cell with its green grains | Biology | 3D scene | New |
| A | The chlorophyll molecule | Chemistry | 3D scene | New |
| A | Which light the leaf takes | Physics | SVG chart with steps | New |
| B | The lungs in a breath | Biology | Ready screen | In the store |
| B | Oxygen goes into the blood | Biology | 3D scene | New |
| B | The heme that holds oxygen | Chemistry | 3D scene | New |
| B | Why gas moves | Physics | 3D scene | New |
| A and B | The two rings side by side | Chemistry | 3D scene | New |

Changes against the first draft, both from rules that the owner set before:

- "A leaf, cut through" is a rendered picture with steps, not SVG. His rule of 2026-11-23: a thing of the world is a ready image, and
  a figure or a diagram part is vector.
- "The lungs in a breath" exists as a ready screen. It needs a look check, not a new build.

New views: 7 scenes (three of them are molecules on one shared code), 2 SVG screens, 1 picture screen, and 2 path entries.

## 6. Design

### 6.1 The path entry

A new kind `path` with the file `path.json`:

- `stops`: a list in order. Each stop has an `id`, the `entry` that it shows, its `domain`, and a `bridge`: the one sentence that
  offers the next stop, in `ru` and `en`, such as «Хочешь спуститься ближе, к Солнечной системе?».
- `crosses`: a list of links to a stop of another path, each with its own bridge sentence.

### 6.2 A path at run time

- When the stage shows the entry of a stop, the views that the routing step and the follow call get (design 7.2) also hold the next
  stop and the cross link, each with its bridge sentence.
- The model decides whether to offer it (G6). When it offers a stop and gives no offer sentence, the host uses the bridge sentence.
- A next stop is a new topic for the offer rule, so each stop can get one offer.
- «Да» opens the stop by stage 2. With the fast «да» of stage 3, «дальше» also opens it with no routing call.
- A stop opens with the `opener` sentence of its entry when no model call ran.

### 6.3 The move between two stops

One stage animation, only for a move along a path: the old view grows and fades, and the new view fades in, in 400 ms (**Implementation
choice**). It gives the sense of coming closer without one shared 3D world.

### 6.4 A stored SVG view

A stored SVG view is a ready screen whose plan uses the head `picture`: an SVG block, a steps control, and one sentence for each
step. The kit has all of it. The build of the store must accept this head in a stored plan (to check in the build stage).

### 6.5 Shared scene code

A scene entry can take its code from another scene entry (`code: ID`) and bring its own data file, which the code reads as an asset
(**Implementation choice**). The three molecule views need it now: one molecule code, three data files. Without it the same code
stands in three entries. This is the first, small form of the code library of the store.

### 6.6 The molecule data

The ring of both molecules is flat in nature, so the flat places of PubChem are right for the ring. The long tail of chlorophyll is
not flat. Two ways (**Unresolved decision**, U6):

- True 3D places from the ligand files of the Protein Data Bank (a second download, two small files, free data).
- The flat ring, with the tail drawn in a simple curve.

## 7. The making of the video

- I write the lines of the person for both paths, after the views exist.
- ElevenLabs speaks them. The owner picks the voice from two or three samples.
- The owner plays the lines to his phone with a release build and records the screen with the sound of the device.
- I edit with ffmpeg: I cut the waits, put the clean ElevenLabs sound under the lines of the person, and add titles.
- Paid: the ElevenLabs lines and the real voice talk of each take on his own key.

## 8. Stages

- 4a, the mechanism: the kind `path`, the next stop among the views, the move, the `code` reference of a scene, the head `picture` in
  a stored plan. About 1200 changed lines. It needs stage 2.
- 4b, the content: 10 new views and 2 paths. About 3000 lines of scene code, SVG, and plans. The scenes need only stage 1, so this job
  can run beside stage 2.
- 4c, the video: the lines, the voice samples, the recording by the owner, and the edit.

## 9. Checks

- Free: the build accepts a good path and refuses a path with an unknown entry or a missing bridge. A rehearsal walks path A from the
  first stop to the last with «да» and «дальше», with no screen call. A cross link opens the two rings.
- Device: each new scene passes the first frame check at the phone size and the fold size. Each SVG screen passes the text check.
- Look gate: the owner sees each new view on device pictures before it ships.
- Live: one walk of each path with a scripted voice and the real chat model, then the owner's own take.

## 10. Decisions (the owner approved my choice on each, 2026-12-02)

The true 3D files are downloaded from the Protein Data Bank (CC0 1.0): `CLA_ideal.sdf` (chlorophyll a, 137 atoms, 145 bonds) and
`HEM_ideal.sdf` (heme, 75 atoms, 82 bonds), beside the flat PubChem records, in the work folder of the build, outside the repository. The metal symbols
are in capitals there (MG, FE).


- U6. The molecule places: true 3D from the Protein Data Bank, or the flat ring with a drawn tail. My choice: true 3D.
- U7. The fast «да» of stage 3 before the video. My choice: yes. Each stop of a path waits for one routing call without it.
