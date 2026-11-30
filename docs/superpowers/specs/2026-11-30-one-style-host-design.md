# One style, one place: the style rules move into the drawing part of the app

Status: active again since 2026-11-30 evening, as stage 5 of `2026-11-30-style-system-design.md`. The owner: «да, лучше сразу в 32, пока мы помним». Only section 5 of this document is the work. The look of a drawing is the look of the target pictures, which the Alpha 31 rules drew: so R1 still holds, and R2 changed.

Date: 2026-11-30. Base: `554cd12a` (Alpha 31). This document replaces the mechanism of sections 4 and 5 of `2026-11-30-one-style-design.md`. The eight look rules of that document stay.

## 1. Intent

The owner saw Alpha 31 and gave three directions on 2026-11-30:

- «Время не проблема. Главное унификация и отсутствие дублирования»: one copy of each style rule, for every screen.
- «А еще не увидел что таблички или другие части тоже изменили стиль»: tables and the other data parts must take the style too.
- «И такие картинки очень примитивны», then «Мы можем поиграть с промптами и просить более красивую детализацию»: drawn things need more detail, and the prompt is the first tool to try.

Anti-goals: a second copy of a rule, a screen kind that silently keeps the old look, and a slower first screen with no measurement.

## 2. Present state (Alpha 31)

- The style rules are in the kit (`kit/src/soft.js`, 221 lines). They run when a template plan compiles and write `soft=N` codes into the shape lines.
- The run-time inside each app (`kit/src/draw.js` `SOFT`, `SHADOWS`, `painted`) turns the codes into `gradient`, `shadow`, `cap`, and `backdrop` properties of the drawing commands.
- The app draws the commands (`SurfaceDrawing.kt`). It already draws shadows through groups, picture shadows, the dark ground mix, and stronger shadows on a dark card.
- Only template forms get the style. Free `app(...)` files, games, JS screens, and course scenes send commands with no style.
- A styled source that passes the cap of 65536 bytes compiles plain. The largest game fixture of pull request 16 uses 65420 bytes.
- Tables, comparison rows, charts, cards, and lists are Compose controls (`NativeToolUi.kt`), not drawings. Rule 8 styles only the controls of template screens (`LocalKitForm`).
- A saved screen keeps its compiled source with its own run-time. A screen made in Alpha 31 emits the style properties itself.

## 3. Approaches

1. Restyle the data parts, and add a second rule set in the app for the screens that the kit pass does not reach. Two copies of the rules.
2. Run the kit pass for app files too, and a host pass for JS screens. Three places, and large games fall back to plain.
3. Move every rule into the app, as one pass over the drawing commands. One copy, no source bytes, every producer covered.

The owner chose 3. The cost is a rework of what Alpha 31 shipped, with a proof that template screens keep their look.

## 4. Stages

The stages of the whole work are in `2026-11-30-style-system-design.md`, section 5. This document is its stage 5. Sections 6 and 7 below are history.

## 5. Stage 1: the style pass in the app

### 5.1 Design

- One pure function in the app (a new file beside `SurfaceDrawing.kt`) takes the commands of one surface and returns commands with style properties. It adds no color of the theme: the drawer still resolves role tones, the dark ground mix, and the dark shadow strength.
- The drawer and its vocabulary do not change: `gradient`, `shadow`, `cap`, `backdrop`.
- The pass runs where a surface is drawn, after a glide mixes two frames, behind a cache on the identity of the command array. A static screen pays one time.
- The kit keeps no style rule. `soft.js` rules, `SOFT`, `SHADOWS`, the shading of `painted`, the `soft=` codes of `elements.js`, and the second compile after a cap fault go away. Each app source gets smaller.

Marks that a producer may write (facts, not rules):

- A surface has an optional `style`: `"scene"` (sky, ground with a hill, shapes, pictures), `"shapes"` (shapes and pictures only, for a card of tiles), or `"flat"` (no style). With no `style`, the pass uses the scene rules with no sky and no hill, because an app draws on the page of the shell and a floor of a game must stay level.
- The kit writes the surface style from one table of form heads (`FORMS`). The test that pins the table to `templateHead` stays, so a new head fails until it has a class.
- A command or a group may have `flat: true`. The pass leaves it and its children. The kit writes it for a drawn object of the library and for a shape with `glow`.
- A command that already has `shadow`, `cap`, or `backdrop` is styled. The pass leaves it. So the pass gives the same result when it runs two times, and a screen saved in Alpha 31 draws as before, with no compatibility code.

Rules that change because the pass sees real numbers at each frame:

- Volume is one rule with a share. A filled opaque shape of 8 units or more each way has full shading and the soft shadow. At 5 units or less it has the light shadow only. Between 5 and 8 units the shading and the shadow change evenly, so a bar that grows has no jump.
- A shape, a ground, or a picture whose place or size is a formula takes its class from its real box. In Alpha 31 such a picture was always in the air, and such a shape was always a thing.
- Lengths of the rules are in units of a box of 300. On a surface of a different size they scale with its shorter side.

Draw paths: the stage surface and its glide, the draft preview, and course scenes are styled. The reference render of the behavior checker (`observeSurfaceGeometry`) and the 2D drawing of the 3D pane stay plain.

### 5.2 Requirements and their tests

Write each test before its code.

| # | Requirement | Test |
| --- | --- | --- |
| R1 | Template screens keep the Alpha 31 look. | Before a code change, save the plain and the styled commands of Alpha 31 for the 13 look plans and the 124 ready screens, at each control value. The pass over the plain commands equals the styled commands (numbers within 0.01), except the named differences of 5.3. Count of other differences: 0. |
| R2 | The same, in pixels. | The job builds the tree one time before the move and one time after it, and takes the 13 look plans at phone size, light and dark, in both builds: at most 1.0 % of pixels change by more than 12 levels, or a named difference explains the screen. |
| R3 | The pass is stable. | The pass over its own output changes nothing. The styled commands of Alpha 31 pass through unchanged. |
| R4 | The kit holds no style rule. | A kit test: no command of any form or element has `shadow`, `cap`, or `backdrop`. `FORMS` keys equal `templateHead`. |
| R5 | Each rule of the pass is proven. | Device tests of the pure function, one per rule: ground, hill, edge, water, sky, own sky, volume share at 4, 6.5, and 8 units, thing line, diagram line, round box, arrow, picture in the air, picture on a ground, `flat`, surface `style` values, scale on a surface of 600. |
| R6 | No class jumps while a screen runs. | Over the ready screens and fixtures, at each control value and five times of a run: list each command whose class changes. Each one is fixed or explained in the report. |
| R7 | Apps, games, JS screens, and courses take the style. | Before-and-after sheets of two kit apps with drawings, two games, one JS screen, and one course scene, at phone and fold size, light and dark. Counts of each class on these fixtures in the report. |
| R8 | A game stays fast. | Draw time of a frame on a game fixture with 100 or more shapes, before and after, median of 200 frames on one emulator. Report both. Above 2 times the time before, stop and report with the measured cause. |
| R9 | The checker and the 3D pane are not disturbed. | Their present device tests pass. |
| R10 | Nothing else breaks. | Kit `bun test`, `bun kit/build.js --check`, and one run at the end of the device classes that own the changed code. |
| R11 | A dark part of a drawing stays visible on the dark stage. | In the dark theme the drawer makes a hex color lighter when its contrast with the stage is under 1.6 to 1, until it reaches 1.6 to 1. A shape that covers the box is exempt. Device test with a near-black line on the dark stage, and a picture of the glue gun plan (`evidence/design-system-2026-11-30/gun.plan`) in dark. |

### 5.3 Named differences from Alpha 31

- D1: shapes between 5 and 8 units have part of the volume.
- D2: a shape or a picture with a formula in its place or size takes its class from its real box.
- D3: an element of the library (`cell_block`, `flow`, the arrows) takes the rules. A change of its look is listed with a picture.
- D4: no screen compiles plain because of the source cap.

Each other difference goes into the report with a picture, for a ruling.

### 5.4 Rulings of the build (2026-11-30)

The build gave these rulings. Each one has a device test in `SurfaceStyleRulesTest` or a kit test.

- Styled already: the pass tests the whole frame, not each command. A frame in which one command has `shadow`, `cap`, or `backdrop` passes unchanged.
- Shadow budget (R8): a frame draws at most 24 commands with a shadow (`SHADOW_BUDGET`). A surface that goes over the budget one time draws no shadow and no contact mark for its life on the screen, so a game has no flicker. Its shading stays. Measured on the software emulator, a game frame of 117 shapes took 6.3 ms before and 9.5 to 10.9 ms after.
- A text on the bare card, on the sky of the pass, or on a ground gets the `backdrop` mark. In the dark theme the drawer lifts such a text until it reads at 4.5 to 1 on the lightest color that its backdrop can have. A text on a thing keeps the color that its producer gave it.
- A frame with its own cover (a filled shape over the whole box) is lit by that cover, not by the card. It gets a sky, no `backdrop` mark, and no lift of R11.
- A surface with no `style` (an app, a game, a JS screen, a course scene) gets no sky. It draws on the page of the shell, which has no card to light: in the dark theme the sky showed there as a card in the page, against the one surface of the stage.
- The colors of the style (the four shadows, the whitening of the sky, the contact mark) are values of the one style sheet (`AlphaStyle`), so `StyleSheetTest` holds for the pass.
- The color of a text in a shape has two owners. The kit writes one color for both themes (`draw.js` `commandsOf`): black or white on a hex shape, the surface role on an ink role, its own color on a light tone (`+2`, `+3`), and a shape with a gradient counts with its plain color. A role changes its lightness with the theme, so the drawer has the last word (`SurfaceDrawing.kt` `readableOn`): a text whose whole box lies in a filled box, disk, or polygon, where the text or the shape has a role color, takes the ink or the surface of the theme when it reads under 4.5 to 1. A hex text on a hex shape is the choice of its producer and stays. The rule works on each surface, with or without a style. Basis: the dark scheme sheets of 2026-11-30, where the light label of an `accent-1` box read at 2.9 to 1.

Known limits: a thing is its bounding box for the text mark. No golden frame has a text on the sky of the pass, so only the rule test proves that mark. The time of a frame has no measure on a phone.

## 6. Stage 2: data parts and controls (outline)

- Tables, comparison rows, charts, cards, and lists get the look of his target pictures: soft trays, a quiet marked row in both themes, bars with volume, signs from base pictures where the base has them and no emoji.
- The controls of rule 8 go to every generated screen. The `LocalKitForm` gate goes away, which is less code.
- Gate: target pictures of a table, a comparison, and a chart, in light and dark, that he has seen. Then requirements with tests, as in stage 1.

## 7. Stage 3: more detail in drawn things (outline)

- Facts: a scene has at most 20 shape lines, and each line costs time before the first screen. The 103 ready scenes draw 616 boxes and 312 circles.
- Method: a fixed set of 12 requests whose main thing has no picture in the base. Three prompt variants: the present prompt, a detail rule, and a detail rule with one worked example.
- Measures for each variant: sheets in light and dark, time to the first line and to the full screen against Alpha 31, checker pass rate, count of shape lines.
- Paid budget: at most 150 model check calls for the experiment. A change that he picks then needs the usual model check of the stand sets.
- Pull request 16 edits the same prompt files. An adopted change waits for a clear order with that pull request.
- Ready pictures stay the first choice where the base has one. New pictures for experiments remain a content stage for Codex.

## 8. Non-goals

- The chat shell.
- New pictures and painted backgrounds.
- A prompt change in stage 1 or stage 2.
