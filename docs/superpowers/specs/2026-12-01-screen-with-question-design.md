# A screen that starts with the question

Date: 2026-12-01. Status: design. The build starts after the text check stage is on main.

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

- The share of dropped early calls in real talks, and their cost. The paired run counts them.
- Whether a frame that showed should stay when the decision says "no screen". The rule of the owner says no.
