# Science questions and data from the web: the data form plot

Date: 2026-11-30. Status: prototype, built and checked on an emulator. No release.

## Intent

The owner asks science questions in the voice mode and wants the answer as a picture of the data, also for data that the app finds
on the web. After Alpha 32 such questions gave "no data", wrong numbers, or a slow screen with a chart too small to read. He asked
for dozens of question sessions, a list of the faults, and a finished prototype with pictures of the solved cases.

## Evidence

A probe put 55 spoken science questions through the app with the real chat model (11 talks of 5 questions, a scripted voice) and 5
through the real voice. Most questions ended in a screen. Two did not: one wording of the owner's question about the training data
of a model got a spoken answer with no screen in 3 of 3 runs, and one searched question failed with an error (B5). The faults, by
cause:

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
| B5 | "Search returned no usable sources. Retry the search or ask without web sources.", and the same after a retry | The provider cited a page of a file as `file.pdf#page=16`, the source list of the model named `file.pdf`, and the exact match kept no source |
| B6 | "No exact data: the sources do not hold the value 2015" for a source that wrote its dates as 2015.9 | The host check read the year of each date with a fraction, also when the source wrote that date itself |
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
- A source of the model list takes the excerpts of a cited address that differs only by its fragment, such as `#page=16` of a file.
  An address that differs by more is still no match.

### The prompt

The section "Template data" names the form plot, says when a chart and when a plot fits, allows a value that a simple calculation
gives from stated numbers, and forbids a source mark in a cell.

## Rulings of the build

- The values of a chart of a data form stand in its node, as finite doubles. The state of the app keeps a copy inside 2^53, because the
  rule of the state did not change.
- The short number form has 3 significant digits and a word for millions to trillions in Russian and English, 2 digits and a power of
  ten beyond, and whole digits in each other language.
- A plot has no mark and no control: a tap on a point does nothing.
- The text of a note stands beside its dot. A row that would leave the plot area moves to the edge of the area, so the note of a
  point at the top or the bottom stays on the row of its dot. A note on a point of a dots series draws no dot of its own, so the
  point keeps the color of its series. The dark dot of a note marks a place on a line. A note that a line or the note of a neighbor
  pushed off the row of its dot gets a thin line to its dot.
- `sin` and `cos` take degrees, as everywhere in the plan language. A formula may divide by x or by pi: the plan language reads "/ pi" as
  a field, and a curve reads that field as a division.
- The host check of a searched form holds each number of a cell, a point, and a note against the source excerpts. It has four
  exemptions, and each one makes the check weaker in a known way:
  1. A number of an excerpt counts with its scale: a word (million, млрд) or a letter straight after the number (340M, 1.5B, 1T,
     10k). The form may then write the whole number. A unit such as "5 MB" holds no scale.
  2. An X from 1000 to 3000 with a fraction is a date inside a year (2001.67 for September 2001). When no excerpt holds that X as
     written, the check reads its year. The check does not hold the month against the source.
  3. A whole X from 1000 to 3000 inside the span of such whole numbers of the excerpts has no check. The reason is a source that
     names a range ("1959 to 2025") and its values in their order: it writes no year between. The cost: the check reads no meaning,
     so each whole number of that span passes as an X, and a value can stand at a wrong year inside the span. Each Y stays checked.
  4. A citation mark in a value, such as [1], is no value. The prompt also asks for no mark in a value.
- A `curve` has no check, because a formula gives its points.
- When a point label of a chart fits no cell, the labels stand in two rows. A value label that would stand on another is left out.
- One value of named things, such as the mass of each planet, stays a bar chart, and its log scale comes by itself.
- The line of the voice in the task of a data call is no source. A measured dependency that the model knows well has values. When a
  source holds a related value in place of the asked one, the screen shows that value under its own name.
- The low reasoning level applies to the search of a spoken request only. The search of a typed answer and of a course keeps the
  default level, because no check measured those.
- The search plan call stays a call of its own: its instruction takes the search terms from the request of the person only.

## Checks

- Kit tests: 950 pass, 1 skipped. Host JVM tests pass (the style sheet test and the number format table that the kit and the host share).
- Device tests on an emulator, on the tree of the plot form: 283 tests of the changed code in one run, 282 pass, and the one failure
  (a live canvas resume test) passes alone. After the later fixes only the classes of the changed code ran again: the search classes
  (63 pass) and the chart and plot classes (11 pass).
- Model check of the data call (the exact call of the app, 4 copies of each case):
  - the five requests that went `outside` before give a plot in 4 of 4 each, and the video memory table 4 of 4 (3 of 4 before);
  - a dependency that a formula gives: 11 of 12 forms, from 6 of 12;
  - known measured values (solubility, boiling point): 8 of 8 and 4 of 4, after a fall to 2 of 4 with the first plot prompt;
  - the masses of the planets as a bar chart: 8 of 8 (1 of 4 before the plot prompt, where 3 of 4 were `outside`);
  - a related value of a source (error rates for an asked accuracy): 4 of 4 forms, from 0 of 4, none refused by the host check;
  - controls with no change: a rate with no source stays "no data" in 8 of 8, and a searched dependency writes only source values in 8 of 8.
- Search call: table rows in 0 of 3 replies before the series sentence, and 21, 23, and 7 rows after; median time 16.3 s with the
  default reasoning level and 10.6 s with the low level (9 calls each side, the same rows).
- Probe in the app (spoken requests by a scripted voice, the real chat model): 42 talks with 211 steps, of them 60 before the build.
  The web data set of five searched questions, on the last three builds: 4 of 5 screens with data and one error (B5), then 4 of 5 and
  one "no data" (B6), then 5 of 5 after both fixes, in 13 to 25 s (19 to 62 s before the build).
- The real voice (GPT-Live socket, recorded speech): 5 of 5 steps with a screen before and after. After: a temperature plot, two curves,
  the planet masses as a log bar chart, the model sizes as a plot with notes.
- Search tests on an emulator after the fix of B5: 63 pass.
- Pictures: four before and after sheets of 24 cases, the sheets of 10 plan files in light and dark at three widths, and the plots
  as chat cards in light and dark.
- Not run: a phone, the typed chat, a talk where the person speaks into the wait of a search, the full device suite.

## Open

- The real voice sometimes speaks the service word of an exact wording aloud (1 of 5 steps of the real voice run).
- A picture of the content base (a flute) covers less of its frame than the bar of its test.
- The owner's own error on the question about the data for a model of 4 billion parameters did not show in 6 app runs, 12 data
  calls on the release prompt, and 2 real voice runs. The nearest match is fault B5: the search call for the cost of solar and wind
  power returned no kept source in 2 of 3 calls before the fix. The text of his error is not known.
- The error text of a failed search is English also in a Russian talk.
- The time from a searched request to its search result varies: 7 to 21 s in 18 of 19 searches of the last builds (median 12 to 14 s),
  and 36 s in one. A searched screen took 18 to 20 s in the last run, and 41 s for that one.
- A course slide refuses a prompt above 16 000 characters with its search data, and a slide has one search. The room for the course
  data and the sources is 15 136 characters. The largest search reply measured 3.4 KB, and at most twice that reaches the prompt,
  because a line with two addresses lands in two sources. No course run checked it.
