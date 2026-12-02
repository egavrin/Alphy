# One text check for every screen, and one placement module for the parts that the app draws

Date: 2026-12-01. Status: built and checked on an emulator.

## Intent

A person saw texts that lie on each other, a cut name, a word broken in its middle, and a light label on a pale part. Each such fault
was found by eye, after a release or in a probe: the labels of an eight-bar chart, the legend of a plot, the note of a point under the
dot of its neighbor, a word on a narrow button, a label of an SVG picture. The owner chose a system change in place of one more fix of
each case: «Давай сделаем 2ю, она проще».

## Evidence

- Alpha 33 has known faults of this class: the labels of a bar chart with eight long labels stand over each other, the legend of a
  plot cuts a long series name, and a note can cover a piece of its line.
- Alpha 32 states that 2 of 7 voice pictures and 5 of 7 chat pictures have a label fault that the app cannot see.
- The kit has a check of this kind (`kit/src/neat.js`), but only for the forms scene and predict, at the time of generation, in the
  units of the drawing, and with an estimated text width. No check reads the texts of a chart, a plot, a table, a button, or an SVG
  picture as the screen shows them.

## Goals

- One check reads each text of a screen as the app draws it, in the light and the dark theme, at each width, and names each fault.
- The check runs by itself: on the fixed screens of the tests, where a fault fails the test, and on each step of a recorded talk,
  where the record holds the faults.
- A text that the app places (a chart, a plot, a legend) has no fault of the check.
- A screen with no fault today draws the same after the change.

## Non-goals

- A change of the labels that a model draws in a scene or a picture. This stage counts their faults by kind, and the count decides
  the next stage. Stage S4 of `docs/superpowers/plans/2026-12-01-system-fixes.md` moves them (section "S4: the host places model labels").
- A new look of a chart or a plot beyond the placement of its texts.
- A check of the shell (the drawer, the chat list, the settings).

## Approaches

1. A check in the kit for more forms. It runs before the screen exists, so it sees no real font, no theme, no width, and no part that
   the host draws. It would also add a repair call, which costs seconds in the voice mode.
2. A check of the pixels of a screenshot. It needs no hook, but it cannot tell a text from a shape, and it names no text.
3. A check in the host on the real layout (chosen). The host knows each text, its box, its color, and the color under it. Compose
   texts come from the semantics tree, and canvas texts from the few places that draw them. It sees every part and every theme, and it
   costs nothing when it is off.

## Design

### The check

A fault is one of four kinds:

- **on a text**: the ink boxes of two texts overlap by more than the margin;
- **cut**: a text ends in "…", is clipped, or leaves the canvas that draws it;
- **broken**: a line of a text ends inside a word;
- **faint**: the contrast of a canvas text with the color under it is below the limit.

The margins and the contrast limit are the values of `kit/src/neat.js` (NEAT), so the kit check and the host check hold one rule. A
test on each side holds the values equal, as the number format of the data parts does.

A text that is cut by design is exempt by a name in the code, and the list of these names is short and stated. The check reads the
content of a screen, not the shell around it, and it reads a settled frame.

### Where it runs

- A device test draws each fixed plan of the tests and each saved model screen of the fixtures, in both themes and at three widths,
  and fails on a fault of a text that the app places.
- The talk recorder writes the faults of each step to `replay.json`, to the sheet, and to the result line of the run. A live talk does
  not fail on a fault: it reports the count.

### Placement

One module holds the placement of the texts that the app draws on a data part: the labels along an axis and the note of a point. A
label never lies on another label and never breaks inside a word. When no arrangement holds every label, the module leaves a label out
or shortens it at a word, and the description of the part for a screen reader keeps every label.

### The color of a line on no one shape

The kit gives a text the surface role for the shape under its anchor alone. A small shape under the middle of a line, such as a planet on
its orbit, made the whole line light on the pale stage (the owner's picture of 2026-12-01). The kit run-time has no room for a wider rule,
and a kit rule does not reach a stored screen, so the host decides: a text in the surface role on no one shape takes the color that reads on
the ground under most of its letters. In the whole of a shape it keeps the surface color.

## Result

- On 1902 drawn screens (318 plans, two themes, three widths) the faults of texts that the app places went from 242 to 30 in the last full
  survey. 24 of the 30 are cuts that old saved screens hold in their own text. The other 6, signs of item cards, got their fix after that
  survey, and the fixed gate shows none.
- The faults of drawings of a model: 55 before and 57 after. This stage counts them.
- The fixed gate draws 444 screens: no fault of a text that the app places.
- Designed cuts, each a name in the code: the title of an app on the stage, a chart label shortened at a word, and a label that the kit cut
  at its cap.
- A label past its cap is cut after a whole word when the words keep half of the cap, else inside its word. S4 changed this rule: a label is
  never cut inside a word.
- A point label of a chart and a series name of a plot keep 32 characters. The prompt still asks the model for the shorter caps.

## Checks

- Each known fault is a red case before its fix: the eight-bar chart, the cut legend, a label on an ellipse in the dark theme, and a
  text on a text in a scene.
- A baseline of the faults of the present tree, with no paid call: the fixed plans, the plans of the plot work, and the saved screens
  of the science probe, by fault kind and by who placed the text.
- The same count after the change, and pictures of ten plans before and after.

## S4: the host places model labels

Stage S4 of `docs/superpowers/plans/2026-12-01-system-fixes.md` moves the labels that a model draws, by the rules of the texts of the host.

- One pass (`SurfaceLabels.kt`) runs on each frame of a drawing, after the one style, at the one call in `drawSurfaceLayers`. It reads the
  texts, the lines, and the arrows of the frame, and a cache on the identity of the commands makes a still screen pay one time.
- A text of the top level moves when its ink lies on an earlier text, when a line or an arrow crosses it, or when it leaves the drawing.
  The later text of two moves. A text of a ready thing (a group) and a text in a box of a scheme stay. A chip of a kit mark moves with
  its text.
- A move takes the nearest free place: shifts of half a row up to three rows, and of a quarter of its width up to the other side. A
  free place meets no earlier text, no line by any part of its width, and no mark in part: an opaque dot, disk, box, polygon, or run of a
  free form (the chip of the label is no mark). It keeps the spacing limits of S4 from each line: 10 units from a straight line and 15 from
  a curve, for a 12-unit label, scaled by its size. On a curve that goes down, the label goes above it, and on a curve that goes up, below
  it. With no free place, the label keeps the place of the model.
- Texts of the top with one anchor, alignment, and size, each at most three rows below the one before, are a column, such as the values
  of a chart. When one of them has a fault, the whole column moves by one near offset at which each of them is free, or it stays.
- When no place near has the limits, the nearest place off the line wins, closer than the limits. A place further away gets a leader line
  from the anchor of the label. A thin model line of the top that leads to a label that moves, or that underlines it and bends away to its
  thing, goes with the old place, and the host draws a leader from its thing to the new place. A straight line along a label, such as a
  grid line, is no underline. A leader of a ready thing or an arrow stays: it gets a line from its end, and it never runs into its label at
  the new place. A thin model line that stops short of a label within its size stays, and the line to a far place goes on from its end.
- The width table of the kit (`kit/src/neat.js` WIDTHS, with its Cyrillic letters) gives the room of a label. A character of another script
  takes the width of the font itself. A label wider than the drawing is cut after a whole word.
- A label that the check calls faint takes a color that reads on the ground under most of its letters: a gray label takes the ink of the
  theme, a colored label keeps its hue, and the color mixes toward white or black to 4.5 to 1. S4 adds no edge and no halo. Hex on hex
  is no longer the choice of the model. The dark captions of template-scene-caps4 and template-steps-caps4 take the ink of the theme on their blue band.
- The kit cuts a label past its cap after a whole word only. A first word longer than the cap stays whole.
- The check counts a text that a line or an arrow crosses ("on a line", "on an arrow"). A line that ends at the text and stops there is its
  leader. A grid line that ends at a label after it runs through it is no leader. A ready thing holds its own pairs. An opaque box or
  disk drawn after a line hides it under a text that it holds whole, such as a chip of a part name, as kit/src/neat.js reads it. A label
  inside the spacing limits with no crossing is no fault.
- The pass places each frame by itself. A frame of a game with no label at the top costs nothing, and the cache never keeps a frame alive.
- A text with an opaque pixel of a picture (an image or a bitmap command) under its letters stands on a plate: a pill in the surface color
  under the text in the accent color, the size of the name chip of the kit (`LABEL`: height 20 and padding 6 at size 12). No one color reads
  on all the colors of a picture (the owner's galaxy of 2026-12-02). A clear pixel of a picture, such as a corner around a round thing,
  needs no plate. The check counts a text on a picture with no plate ("on a picture").
- The texts of a drawing take Nunito, the font of the screen, at the weight of its small text (600). The width table of weight 800 stays
  on the wide side of it (AlphaFontTest).
- Result on the 131 stored plans with a drawing, two themes: 70 faults of drawings at 411dp with the pass off (8 on a text, 52 on a line, 2
  cut, 8 faint), and 4 with it on at each of 360dp, 411dp, and the fold (411dp measured again after the marks, the columns, and the
  underlines). The 4 are «6 протонов» and «6 нейтронов» of sci-z-s8-step-5: the
  labels are wider than the nucleus that holds them, and its outline and two rings leave no free place near.

## Open

- What a chart shows when its labels fit in no arrangement: the owner sees the choice as a picture.
- The arrow limits of S4 (5 units clear of the source, 11 short of the target) and the least height of a box with text (font × 3, and
  font × 1.5 for each next line) shape the drawing, not the labels: S4 builds no change of shapes.
- A label beside a line that moves (a play, a run, or a glide between steps) can jump between frames: the pass reads one frame. The animated
  plans of the survey have no such label.
- A mark is its bounds: a free form or a turned box blocks its whole bounds, and a polygon or a free form hides no line under a text.
- A column with no common free offset near stays whole, with its fault.
