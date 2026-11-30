# One style: drawn scenes and controls in the style of the ready pictures

Date: 2026-11-30. Base: `65b242d9` (Alpha 30 and the picture rule). Status: the owner approved rules 1 to 7 on 2026-11-30 («agree, давай сделаем») and added rule 8 («Еще кнопки в стиль не попадают»).

## 1. Intent

The owner, in his words: «сгенерированные визуализации и готовые картинки должны быть в одном едином стиле».
He chose "Pictures are the reference": the drawings of the kit copy the style of the ready pictures of the content base, not the other way.
The style text of the base (`content/GUIDE.md`, "The one style text") is the source: soft 3D, matte, light from the upper left, soft highlights, rounded forms, no outline.

The target sheets (a real capture beside the same plan lines with the proposed defaults: bees, snow, tree in light and dark, sprout) are in `evidence/style-target-2026-11-30` with their generator `mock.py`.
His four target pictures (`evidence/design-target-2026-11-22`) are the source for the controls.

## 2. The rules (Requirement: the owner, 2026-11-30)

1. The ready pictures set the style: soft 3D, light from the upper left, no outlines, rounded forms.
2. When code draws a real-world object (a stem, a leaf, a seed), the app adds the light and a soft shadow by itself. The model does not have to ask for them.
3. Ground and sky get soft gradients, a light edge, and a gentle hill. The painted backgrounds of Codex stages 27 and 28 replace them later.
4. A ready picture that stands on the ground gets a soft shadow under it, so the oak does not float.
5. Diagram parts (arrows, cells, labels) stay flat but soft: thick, rounded, in the same colors, with a light shadow. Math figures stay flat.
6. No emoji in a drawn picture. The picture rule of `65b242d9` already does this.
7. In the dark theme, ground and sky turn dark, and the ready pictures stay as they are.
8. Buttons and controls take the style of his target pictures: a selector is a soft rounded tray with the selected option as a filled pill, the main button is filled, a second button is light or outlined, all forms are rounded.

## 3. Present state

- A template screen is a plan that the kit compiles (`kit/src/form-base.js`, the scene box is 300 x 300) into drawing commands (`kit/src/draw.js`: `painted()`, `commandsOfShape()`, `commandsOf()`).
- The host validates the commands (`GraphicsContract.kt`) and draws them with the Android Canvas (`tools/SurfaceDrawing.kt`).
- A command can have a linear or a radial gradient (`gradient=`, `radial=`). No command has a shadow.
- The world tones (`water`, `land`, `sun`, `sand`, `wood` in `kit/src/core.js` TONES) are fixed hex colors. They do not change with the theme. The role tones (`ink`, `muted`, `accent`, the status tones, `surface`) come from the theme of the host (`NativeToolUi.drawingRoles`).
- Over 51 scene plans of 2026-11-30 the model drew grounds 31 times, arrows 33 times, text labels 28 times, suns 6 times, and placed base pictures 108 times.
- The controls of a generated screen are Material 3 controls in the palette scheme of the screen (`ToolPalettes.kt`, `NativePreset`): an outlined segmented row with a check mark, outlined choice cells (`NativeSceneChoices`), and Material buttons.

## 4. Approach

Approaches considered:

- (A) The kit adds the style to the commands of a template scene, and the host only learns to draw a shadow and the dark tones. One place decides the style, and the kit tests can prove it with no device.
- (B) The host guesses the style from the commands. The host cannot tell a ground from a diagram cell, and every client of the commands changes.
- (C) The prompt asks the model for gradients and shadows. It costs tokens and paid checks, and the model forgets.

Implementation choice: (A). The plan text of the model and the prompt do not change, so no paid model check is necessary.

## 5. Design

The style pass sorts each drawn shape of a styled form by its kind, its color, and its size. Measured over 51 scene plans of 2026-11-30 (`.superpowers/sdd/pictures-live/classify.py`): 18 grounds (2 of water), 32 object fills, 9 object strokes, 24 pictures on a ground, 84 pictures in the air, 61 diagram fills, 54 diagram lines, 28 arrows, 23 texts, and 10 elements. Example, the tree plan: the `land-1` rect is the ground, the `wood` circle is the seed, the open `land-2` and `sand+2` paths are the stem and the roots, the closed `land` paths are the leaves, and the oak picture stands on the ground.

Which forms take the style (fix round of 2026-11-30, the owner: «Лучше системно исправить»): each form head is styled unless one table names it flat. The table is `FORMS` in `kit/src/soft.js`, and `kit/test/soft.test.js` pins its keys to `templateHead` of `app/src/main/assets/appfile/prompt.json`. So a new head, such as a game form of pull request 16, fails a test until it has a class.

| Head | Class | Reason |
| --- | --- | --- |
| `scene` | styled | The free shapes, the elements, and the pictures of a scene. |
| `predict` | styled | The free shapes of the experiment of a task. |
| `items` | styled | A sign and a label: texts, which stay flat. |
| `collect` | styled | The pieces to count and their places. |
| `show` | styled | One picture of the base. |
| `set` | styled | Pictures in tiles. |
| `read` | styled | The tiles of the units of a word, and its picture. |
| `cells` | flat | A count of cells with its share in percent: a number visual. |
| `compare`, `table`, `chart`, `nodata` | flat | Data visuals with no drawing of things. |

The shapes that the model writes (`scene`, `predict`: the line table entry with `ownStyle`) take every rule below. The drawing that the kit writes for a form (`collect`, `show`, `set`, `read`) takes the rules of a shape, also inside `each(...)`, and a picture gets the lift shadow. It gets no sky and no ground, because a card of tiles is not a scene. A styled source over the cap of an app compiles with its plain shapes. Over 1866 styled plans of 2026-11-30 this happened 0 times.

Style of a styled form (kit):

- A ground: a rect, a polygon, or a closed path in a world tone that reaches the left and right edges of the box, ends at its bottom, and starts below its upper part. It gets a vertical gradient from its own color, a light top edge, and a gentle hill. The hill stays within 3 scene units of the plan line at the center, so things on the ground still stand on it. A water ground gets no hill. When a scene has two grounds (a lake on the land), only the upper one gets the hill.
- A thing: each opaque filled shape (a circle, a rect, a polygon, or a closed path) of 8 units or more each way that is not a ground, in any tone (fix round of 2026-11-30: the cart of a predict screen is an `accent` body on `ink` wheels). It is filled (a closed path with a width today draws only its outline, and the outline of a leaf is not the style), and it gets a shading from the upper left (lighter) to the lower right (darker) from its own color, and a soft shadow. A role tone writes the shading as a gradient of its own tone steps, so the host mixes it in the theme. The dark theme makes `ink`, `accent`, and the status tones light, so their gradient ends one step darker than the color (dark look sheets of 2026-11-30: the wheels were flat white disks). A shape with its own `gradient=` keeps its gradient and gets the shadow. A shape whose size is a formula is a thing.
- An object stroke: an open path, a line, or an arc in a world tone (a stem, a root). It gets a minimum width, round ends, and a soft shadow.
- A sky: the area of the card behind the scene gets a soft vertical gradient, lighter at the top, from the color that the card shows today.
- A ready picture whose bottom is within 14 scene units of the top of a ground gets a soft contact shadow under it: a flat ellipse with a radial gradient, which the kit can already draw. A picture in the air (a cloud, a snowflake) gets a light lift shadow.
- A diagram part: a line or an outline in a role tone (`ink`, `muted`, `accent`, the status tones, `surface`) gets a minimum width and round ends. A box of a role tone gets rounded corners and the shading of a thing, as the honey cells of the target. A solid arrow, a filled dot under 8 units, and a filled shape of a role tone with a part alpha get a light shadow only (a shading made a pale spot in the shaft of the predict arrow). Text, faint and see-through shapes, and a shape that covers the box (a sky of the plan) stay as they are. The elements `cell_block`, `flow`, `straight_arrow`, and `force_arrow` take the look of the target sheet (rounded tiles with a light gloss, thick round chevrons). Text stays flat.
- Math figures stay flat: a drawn object of the library keeps its own look, and the chart, number, and table forms are flat in `FORMS`.
- The style pass adds no color name to the prompt. `kit/prompt.js` builds the prompt color list from `TONES`, so `TONES` stays as it is, and the prompt hash does not change.

Limits of one reply (`LIMITS` in `draw.js`, checked again by the host): 512 commands, 32768 bytes, 512 path segments, and 128 gradient stops. A plan with nine gloss tiles, a sky, a ground, and shaded objects can pass 128 stops. The job measures the worst stand plan. If a limit is too small, the job raises it in the kit and in the host together.

Host:

- A command gets an optional shadow property. `GraphicsContract` validates it, and `SurfaceDrawing` draws it. The first step of the job is a small device proof that the shadow of a picture (`setShadowLayer` on a bitmap, or a different method) draws on this path. If it does not, the picture shadow is a drawn shape of the kit.
- A shadow layer on a paint with a gradient takes the colors of the gradient, so a light shaded shape cast a light glow on a dark card (look sheets of 2026-11-30). A shaded shape casts its shadow from a solid copy in the shadow color, under the shape. On a dark card a shadow takes 2.5 times its alpha (`DARK_SHADOW`), because the same alpha moved the card by only 4 levels.
- The style pass marks the ground and the sky commands as backdrop. In the dark theme, the host mixes the colors of a backdrop command toward the dark color of the card. The mock values in `mock.py` are the target (`land` ground about `#3F6B2A`, sky about `#22302A`). Other commands and pictures do not change.

Controls (rule 8), on template screens only (the screens that kit forms compile, also in the chat). The job finds the mark that the host already has for these screens, or adds one. The controls of other generated apps do not change in this stage:

- A single-choice row (the segmented row, the inline choice, the stepper, and the speed chip where it applies) is a fully rounded tray in a light container of the palette. The selected option is a filled pill in the primary color with the on-primary text color. The pill has no check mark: the fit rule of a row loses the room of the check, so more labels fit on one row.
- Choice cells and option rows are rounded (16 dp), with a soft outline, and the selected one is filled.
- The main button is filled in the primary color, a second button is tonal or outlined, all fully rounded.
- Each control keeps its touch target of 48 dp, its semantics (role, selected state, label), and the other wrap rules of today (cells when the labels do not fit a row, a smaller font down to 10 sp).

## 6. Non-goals

- The chat shell (message field, voice bar, the graphite colors of the shell, a warm cream surface). His target pictures show a cream surface, but a change of the shell is a separate decision.
- The canvases and the controls of free `app(...)` files, games, artifacts, and courses (`kit/src/run.js`, `emit.js`). They draw through the same host renderer, so they are a later stage, not a silent exclusion. The game templates of pull request 16 are kit form heads: the `FORMS` test fails until each one is styled or flat.
- Painted backgrounds (Codex stages 27 and 28) and new pictures.
- A change of the prompt or of the plan format.

## 7. Acceptance

- Kit tests prove each rule of section 5 on fixed plans, and the stand plans stay inside the limits of one reply (`LIMITS` in `draw.js`: 512 commands, 32768 bytes).
- Host tests prove the shadow property, its validation, and the dark tones.
- Device control tests keep their present checks (touch targets, wrap rules, semantics) and pass with the new look.
- Look sheets: the same saved plans before and after (bees, snow, tree, sprout, a ready screen of the base, a task screen with buttons, a compare form, a parts walk), at phone width and at a fold width, in light and dark, drawn on a test emulator.
- The owner sees the sheets before a release.
