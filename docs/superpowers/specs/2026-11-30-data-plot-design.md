# Science questions and data from the web: the data form plot

Date: 2026-11-30. Status: prototype, built and checked on an emulator. No release.

## Intent

The owner asks science questions in the voice mode and wants the answer as a picture of the data, also for data that the app finds
on the web. After Alpha 32 such questions gave "no data", wrong numbers, or a slow screen with a chart too small to read. He asked
for dozens of question sessions, a list of the faults, and a finished prototype with pictures of the solved cases.

## Evidence

A probe put 55 spoken science questions through the app with the real chat model (11 talks of 5 questions, a scripted voice) and 5
through the real voice. Each question ended in a screen, and no request failed with an error. The faults, by cause:

| # | What the person saw | Cause |
|---|---|---|
| A1 | The masses of the planets as eight equal bars with the labels on top of each other | The kit clamped a number of a row to 2^53 |
| A2 | A value label such as "1.0792528488E9" | No number format for a large value |
| A3 | Two of three bars with no height (the speeds of light, sound, and a plane) | A linear scale for values six orders apart |
| A4 | A label that breaks inside a word | The label wrap of the chart |
| A5 | A curve with a wrong form (a period by length 0.25, 0.5, 1, 2, 4 m at equal steps) | The x of a line chart is a label, not a number |
| B1 | A series of 100 years with 2 or 3 points | The search read the data of its source and wrote only the first and the last value |
| B2 | A whole app with a hand-made chart after 8 to 62 s, with labels too small to read | The chart form holds one series of 8 labeled points, so the data call answered `outside` |
| B3 | "No exact data: the sources do not hold the value IEA [1]" | The host check read the digit of a citation mark as a value |
| B4 | A searched screen after 19 to 33 s | The search call is 60 to 70 % of that time |
| C1 | "Not enough data" for a table that is a simple product (video memory for a count of parameters) | The values rule of the data prompt |

Not solved here: a formula whose pieces lie apart in a scene, a formula or a label on a curve, a scale or a chronology shown as a
table, the results of a paper as text lines in a picture. A typed request gets no template screen at all.

## Goals

- A value on a screen is the value that the model wrote or that a source holds. No screen shows a clamped number or an exponent form.
- A series from the web has its points: the search carries the series, and one form shows up to 40 points for each series.
- Two or three series, a function, and a scatter have a ready form, so no such request goes the slow way of a whole app.
- The time to a searched screen does not grow, and the search itself gets faster.

## Non-goals

- A timeline form and a scale ladder: 3 of 40 questions, and a table shows them.
- Screens for a typed request.
- A change of the free scenes and pictures (the open tuning of "poor visualization").

## Approaches

1. More kinds of the present chart form (a second series, a log flag, more points). It keeps one form, but its lines are a label
   with a value, so a function still needs a point list from the model, and the x axis stays a row of labels.
2. A new data form `plot` with two number axes (chosen). One part answers the wrong curve form, the series from the web, several
   series, the scatter, and the function. A function is one line with a formula that the kit samples, so it costs few tokens and the
   screen stays fast. The cost is a second form for the model to choose from, which the model check measures.
3. Leave these requests to the whole-app path and make its charts better. It keeps the 8 to 62 s of that path, which breaks the
   speed limit of the voice mode.

## Design

### The form plot

```
plot(TITLE, lang=CODE, palette=PALETTE, x=XTITLE, y=YTITLE)     optional: scale="log" (the y axis), xscale="log"
s1 = line(NAME, [[X, Y], ...])        points joined by a line, 2 to 40 points
s2 = dots(NAME, [[X, Y], ...])        points with no line
s3 = curve(NAME, EXPR, FROM, TO)      a function of x that the kit samples
n1 = note(X, Y, TEXT)                 a short label at a point, at most 6
card = card(TITLE, TEXT)
```

One to three series. The app draws both axes with ticks at round numbers, the axis titles with their units, a legend for two or
three series, and the notes with no overlap. The host check of a searched plot holds each number of a `line`, of `dots`, and of a note
against the source excerpts. A `curve` is a formula and has no check.

### Numbers

A number of a data form keeps its value. A point label and a tick use a short form in the language of the screen (words for millions
to trillions, a power of ten beyond), and no text on a screen has the exponent form with "E". A table cell and the range line of a
chart keep their exact digits. A chart whose values are all above zero and 1000 times apart draws on a log scale and says so.

### The search

- The search call asks for the values of a series, a ranking, or a list as a table of at most 20 rows under the paragraph of their
  source. The search plan call asks for the whole series of the time when the request is about a change over time.
- The search of a spoken request uses the low reasoning level and the priority tier.
- An excerpt keeps each line of the reply (commit of the evening before), so the rows reach the data call and the host check.

### The prompt

The section "Template data" names the form plot, says when a chart and when a plot fits, allows a value that a simple calculation
gives from stated numbers, and forbids a source mark in a cell.

## Rulings of the build

- The values of a chart of a data form stand in its node, as finite doubles. The state of the app keeps a copy inside 2^53, because the
  rule of the state did not change.
- The short number form has 3 significant digits and a word for millions to trillions in Russian and English, 2 digits and a power of
  ten beyond, and whole digits in each other language.
- A plot has no mark and no control: a tap on a point does nothing.
- `sin` and `cos` take degrees, as everywhere in the plan language. A formula may divide by x or by pi: the plan language reads "/ pi" as
  a field, and a curve reads that field as a division.
- The host check of a searched form reads a number of an excerpt with its scale: a word (million, млрд) or a letter straight after the
  number (340M, 1.5B, 1T). The form may then write the whole number.
- A date inside a year is X as the year with its passed share (2001.67), and the check reads such an X as its year.
- A whole year on the X axis inside the span of the years of the excerpts has no check, because a source that names a range and its
  values in their order writes no year between. Each Y stays checked.
- A citation mark in a value is no value for the host check, and the prompt asks for no mark in a value.
- When a point label of a chart fits no cell, the labels stand in two rows. A value label that would stand on another is left out.
- One value of named things, such as the mass of each planet, stays a bar chart, and its log scale comes by itself.
- The line of the voice in the task of a data call is no source. A measured dependency that the model knows well has values. When a
  source holds a related value in place of the asked one, the screen shows that value under its own name.
- The low reasoning level applies to the search of a spoken request only. The search of a typed answer and of a course keeps the
  default level, because no check measured those.
- The search plan call stays a call of its own: its instruction takes the search terms from the request of the person only.

## Checks

- Kit tests: 950 pass, 1 skipped. Host JVM tests pass (the style sheet test and the number format table that the kit and the host share).
- Device tests on an emulator, final tree: 283 tests of the changed code in one run, 282 pass, and the one failure (a live canvas resume
  test) passes alone. The chart and plot classes ran again after the last cleanup: 10 pass.
- Model check of the data call (the exact call of the app, 4 copies of each case):
  - the five requests that went `outside` before give a plot in 4 of 4 each, and the video memory table 4 of 4 (3 of 4 before);
  - a dependency that a formula gives: 11 of 12 forms, from 6 of 12;
  - known measured values (solubility, boiling point): 8 of 8 and 4 of 4, after a fall to 2 of 4 with the first plot prompt;
  - the masses of the planets as a bar chart: 8 of 8 (1 of 4 before the plot prompt, where 3 of 4 were `outside`);
  - a related value of a source (error rates for an asked accuracy): 4 of 4 forms, from 0 of 4, none refused by the host check;
  - controls with no change: a rate with no source stays "no data" in 8 of 8, and a searched dependency writes only source values in 8 of 8.
- Search call: table rows in 0 of 3 replies before the series sentence, and 21, 23, and 7 rows after; median time 16.3 s with the
  default reasoning level and 10.6 s with the low level (9 calls each side, the same rows).
- Probe in the app (spoken requests by a scripted voice, the real chat model): 60 steps before the build and 132 steps on the builds of
  the prototype. On the final builds each searched series shows its points with its source line, in 15 to 31 s (19 to 62 s before).
- The real voice (GPT-Live socket, recorded speech): 5 of 5 steps with a screen before and after. After: a temperature plot, two curves,
  the planet masses as a log bar chart, the model sizes as a plot with notes.
- Pictures: three before and after sheets of 22 cases, and the sheets of 10 plan files in light and dark at three widths.
- Not run: a phone, the typed chat, a talk where the person speaks into the wait of a search, the full device suite.

## Open

- The real voice sometimes speaks the service word of an exact wording aloud (1 of 5 steps of the real voice run).
- A picture of the content base (a flute) covers less of its frame than the bar of its test.
- The owner's own error on the question about the data for a model of 4 billion parameters did not show in 6 app runs, 12 data
  calls on the release prompt, and 1 real voice run.
