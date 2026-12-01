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
  the next stage.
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
- A label past its cap is cut after a whole word when the words keep half of the cap, else inside its word.
- A point label of a chart and a series name of a plot keep 32 characters. The prompt still asks the model for the shorter caps.

## Checks

- Each known fault is a red case before its fix: the eight-bar chart, the cut legend, a label on an ellipse in the dark theme, and a
  text on a text in a scene.
- A baseline of the faults of the present tree, with no paid call: the fixed plans, the plans of the plot work, and the saved screens
  of the science probe, by fault kind and by who placed the text.
- The same count after the change, and pictures of ten plans before and after.

## Open

- What a chart shows when its labels fit in no arrangement: the owner sees the choice as a picture.
- The faults of model-drawn labels: counted here, and their fix is the next stage.
