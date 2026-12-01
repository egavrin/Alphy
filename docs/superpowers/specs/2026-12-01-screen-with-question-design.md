# A screen that starts with the question

Date: 2026-12-01. Status: moves A and B are built and checked on an emulator. Moves C and D were built, measured, and removed.

## Intent

In the voice mode a screen with data from the web comes late: the app does its calls one after another, and the screen call is the
last one. The owner ordered this change after the text check: «потом дизайн и имплементация 1 потом релиз с обоими пунктами». Speed
is his first priority.

## Evidence

Measured on 22 searched screens of the science probe (Alpha 33 code, a scripted voice, the real chat model), medians:

| Part of the wait | Time |
|---|---|
| The request to the start of the search (the first decision and the search plan call) | 2.4 s |
| The search | 9.2 s (4.5 to 33.7 s) |
| The search result to the spoken answer (the grounded decision) | 2.6 s |
| The screen call, to a visible screen | 2.8 s |
| The whole wait | 18.4 s |

- During the search the stage shows a work card ("Ищу: …" with a progress line) and nothing of the coming screen. This was a decision
  of the block 2 plan (D10).
- The early screen call exists only for a request with no screen on the stage, and a search stops it. So the first question of a
  talk gets it, and each later question does not: an explain screen with no search came after 4.6 s for a first question (8 screens)
  and after 5.9 s for a later one (23 screens).
- The spoken answer and the screen call both need only the search result. They run one after another.

## Goals

- G1. A searched screen is complete 2 s earlier or more in the median of a paired run of the same questions.
- G2. From 5 s after the question, during the search, the stage shows the frame of the coming screen: its title and the names of its
  axes or columns. The work card stays as the sign of progress.
- G3. An explain screen with no search comes as early for a later question of a talk as for the first one: 1 s earlier or more in the
  median of a paired run.
- G4. No loss of data: the screen call with no brief gives the same forms as the call with a brief in the model check, and the host
  check of the values refuses no more screens than before.
- G5. The rule of the owner holds: the model decides whether a question gets a screen. An early call whose decision says "no screen"
  is dropped.

## Non-goals

- A faster search. The search stays about 9 s, so a searched screen goes from about 18 s to about 15 s, not to 5 s.
- A screen for every spoken question.
- The screen that comes after a voice-only answer (the follow call) and opens on its last step.
- The typed chat.

## Approaches

1. A frame that the host draws with no call. It has no title and no axis of the real screen, so it adds little to the work card.
2. Early calls on the present early plan machinery (chosen). The app already starts a screen call before the decision, shows its
   frames, and drops it when the decision does not need it. The change gives the same start to three more cases.
3. One call for the decision and the screen. It changes the contract of the routing call and the separate search plan call, whose
   instruction takes the search terms from the words of the person only. Too large, and it weakens that separation.

## Design

Four moves, each on its own measure:

- **A. The frame during a search.** When the search of a spoken request starts, the app starts a frame call: the data task with the
  request and the line that a search is in progress. The model writes the head of the form and the names of its axes, columns, or
  series, with no value. The stage shows it as a frame under the work card.
- **B. The screen call beside the spoken answer.** When the search result arrives, the data call starts at once with the request and
  the source excerpts, and with no brief. The grounded decision runs at the same time. When the decision names a data screen, the app
  takes the result of the early call, and the host check reads its values as today. Else the app drops it.
- **C. The search plan call beside the first decision.** The plan call needs only the words of the person. It starts with the request,
  and its result is used when the first decision asks for a search.
- **D. The early screen call for a later question.** A spoken question with a screen on the stage also starts the early call. The
  app drops it when the decision is a change of the shown screen, a press, or an answer with no screen.

A dropped call costs money and no time. Each early call uses the fast tier of a spoken request.

## Result

Paired runs with a scripted voice and the real chat model, medians in seconds. The set of five searched questions on the final code:

| Part of the wait | Before | After |
|---|---|---|
| The request to the start of the search | 3.0 | 2.8 |
| The search | 12.8 | 9.7 |
| The search result to the spoken answer | 2.9 | 2.8 |
| The spoken answer to a visible screen | 3.3 | 0.4 |
| The whole wait | 21.6 | 17.6 |
| The whole wait with no search | 9.4 | 6.0 |
| The question to the frame of the screen | none | 3.7 |

- The search took 3.1 s less in the after run. Moves A and B do not touch the search, so that part is the noise of the web. The gain of
  the change is the wait with no search: 3.4 s.
- Move A: the frame is a table head for each form, because the kit draws no title and no axis of a plot with no value. The stage shows the
  title and the names of the columns under the work card, and the data screen replaces it.
- Move B: the data call with no brief gave the same forms as the call with a brief in the model check (20 calls each side: 2 "no data" and
  no refused value on each side, 2.37 s and 2.46 s).
- One talk with the real voice on the code with all four moves: five screens, no error, no line said twice.
- Move C is removed. It gained 0.4 s inside the noise of a run, cost one paid call for each spoken question with no search, and
  started a scope of its own.
- Move D is removed. Its gate failed: a later question got its screen after 4.8 s, from 4.9 s. An explain screen came 1.4 s earlier, and
  another screen waited 0.6 to 1.2 s longer, because the host check found the sandbox slot busy in 4 of 8 steps. The cause is open: a
  second compile holds the slot, of the used early call or of a stopped one. It is the start of a later stage.
- Paid: 323 model requests and one talk with the real voice.

## Rulings

- D10 of the block 2 plan changes: during a search the stage shows the frame of the coming screen with the work card.
- The words of the voice are no input of the early data call. The data prompt already treats them as no source.
- A frame that showed and whose decision says "no screen" leaves the stage with the work card, as the work card leaves today.

## Checks

- Free: the rehearsal with scripted replies holds the order of the calls, the taken and the dropped early call, and a stop in each
  phase.
- Paid, model check: the data call with no brief against the call with a brief on the stand of data requests, and the frame task.
- Paid, in the app: a paired run of two sets of searched questions and one set of explain questions on the code before and after, and
  one talk with the real voice at the end.
- Budget: at most 450 model requests and one talk with the real voice.

## Open

- The title of the frame and the title of the data screen come from two calls, so the title can change when the data draws.
- A searched explain screen gets no frame: the frame and the data call start only for a decision that names a data screen.
- A frame that showed leaves the stage when the decision says "no screen". The rule of the owner says so.
- The early start for a later question (move D) and the busy sandbox slot.
