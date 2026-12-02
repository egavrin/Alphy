# The best next step: design

Status: approved by the owner on 2026-12-02, with his correction of the same day: a next step comes from what can interest the
person, not from what the app has ready. A ready thing only opens faster.

## 1. Intent

The voice mode must keep a person curious. After an answer, Alphy offers a next step that this person is likely to want, and each
answer of the person makes the next offer better. The measure is longer use and more learned. A wrong offer is permitted: the
mechanism must correct itself from it.

Source: the owner's words of 2026-12-02. The roles in section 3 are his.

## 2. Goals, non-goals, anti-goals

Goals:

- One generic mechanism for each next step. The app holds no prepared line of behavior: no path, no fixed chain, no offer text
  written for one entry. The owner's words of 2026-12-02: «Хардкода не должно быть».
- The mechanism starts with an empty profile and adapts from the first talk.
- An offer has one option or two options.
- Each offer and its result are recorded, so the gain is measurable.

Non-goals of stage 1:

- A profile on a server, or one profile for more than one device.
- The typed chat. Stage 1 is the voice mode.

Anti-goals:

- An offer after each answer. Too many offers stop a talk.
- An offer that sounds like a form: «скажи да или нет», «выбери следующую тему». The owner named this as a fault of Alpha 43.
- A profile that narrows to one topic.
- A second place that holds facts about the person beside the profile.
- A choice that prefers a step because the app has it ready. Ready content changes the speed, not the interest.

## 3. Roles

| Part | Does | Does not |
| --- | --- | --- |
| The voice model (GPT-Live) | Says the offer sentence that it gets, word for word. | Decide, pick, or invent an offer. |
| The idea call | Proposes next steps for this talk and this person, each with its sentence. | Pick, or know what the app has ready. |
| The decision model | Picks from the short list: no offer, one candidate, or two candidates. | Write text. It answers a choice question. |
| The app | Holds the profile, merges the ideas and the ready things into the short list, records each result. | Decide which candidate is the best one. |

The decision model of today (a direct Decisions call, `cloud/ViewDecider.kt`) picks from a list and writes no text. So each candidate
must come to it with its sentence ready. The idea call is a text call of the fast chat model. It runs while the voice answers.

## 4. The profile

One store on the phone, owned by the app. It starts empty. The app fills it with no model call.

- **Events.** One record for each signal, with the time:
  - an own question of the person (its text and its embedding),
  - an offer shown (the candidates, one or two),
  - the result of an offer: taken (which one of two), refused, or no answer,
  - a view opened and the time that it stayed on the stage,
  - a spoken action in a scene.
- **Interests.** Derived from the events, not stored as a second truth. Each event keeps its text and the embedding of its text, so
  the interest of any topic is its closeness to the events, with or without an entry in the content base. An own question and a
  taken offer add weight. A refusal removes weight near that topic. An offer with no answer removes a little. A fresh event counts
  more than an old one. For the idea call, the app writes the strongest interests and the refused topics as a few short lines.
- **Seen.** The views that the person opened, with the date.
- **Rhythm.** How the last offers ended. It controls how often an offer comes.

The person can read and delete the profile in Settings, beside the memory page. Nothing of the profile leaves the phone, except the
short list of one decision call.

## 5. Candidates

A candidate is a next step that can interest the person: a thing to see, with a topic, an offer sentence in the language of the
talk, and a request text. It does not need an entry in the content base.

The app builds a short list of at most 5 from two sources:

1. **Ideas.** The idea call gets the last turns of the talk, the topic on the stage, and the interest lines of the profile. It returns
   up to 3 next steps by common sense: what a curious person would want after this answer. One of them must lead to an area that
   the interest lines do not name, so the profile cannot narrow. Each idea has its topic, its sentence (a short question whose
   answer the step shows), and its request text.
2. **Interest.** Ready entries closest to the strongest interests that the person did not see.

Then the app looks each idea up in the content base with the embedding search of today. An idea with a fitting entry opens that
entry. An idea with no entry stays a candidate: after a yes, its request text goes the way of a spoken request, so the person
gets found photos or a drawn screen. The short list does not tell the decision model which candidate is ready.

A view that the person saw in the last days, a topic offered in this talk, and the view on the stage are never candidates.

A ready entry of the source interest has no sentence of its own. The idea call writes it: the app gives the idea call the plain
lines of these entries as topics that the person may like, with no mark that they are ready.

## 5a. The form of an offer

An offer is part of the story, not a question to answer. The owner's words: the offers must be natural in the talk, and can
only hint at what to do.

- **A hint (the usual form).** One statement that opens a gap, as the last sentence of the answer: «Кстати, зелёный цвет этим
  зёрнам даёт одна молекула, и её можно рассмотреть.» It asks for nothing. The person can follow it with any words, or go on.
- **A light question (rare).** At most one offer in three is a question, and never one that names the answer words.
- **Two directions.** Also a statement: «Отсюда можно пойти внутрь зерна, а можно к свету, который оно ловит.»
- Never: «скажи да или нет», «выбери», «хочешь, покажу?» after each answer, or the same frame two times in a row.

The idea call writes each sentence in this form. The app holds no offer sentence.

A hint needs no answer, so the results change:

- **Taken:** the person follows the hint with any words («покажи», «а что за молекула?», «давай внутрь»). The classifier of the
  input trigger decides this with the hint beside it, not only for «да».
- **Passed:** the person goes on with another thing. This is normal and lowers the topic only a little.
- **Refused:** only clear words («не надо», «не хочу»).

## 6. The decision

After the answer of a turn, the app sends one decision call:

- Input: the last words of the person, the topic on the stage, the short list (each candidate with its source and its sentence),
  and the rhythm of the profile.
- Answer: `none`, one id, or two ids.
- The app applies hard rules before the call, so the model cannot break them: no offer during a task screen, during a walk
  through steps, in the turn after a refusal, or while an offer waits.

Then the app gives the sentence to the voice. «Да» opens the one candidate. With two candidates, the classifier of the input
trigger gets the two as choices, and the named one opens. A ready entry comes with no screen call, in about 1 s. Each other
candidate goes the way of a spoken request, and the voice says a short line while the screen comes.

## 7. Adaptation and mistakes

- A taken offer raises its topic. In a choice of two, it also lowers the other topic a little.
- A refusal lowers its topic and makes the next offer come later.
- Two answers in a row never both end with an offer.
- Two offers in a row with no answer or a refusal stop the offers for some turns.
- An own question of the person is the strongest signal. It moves the interests more than any offer result.
- The idea of a new area gives each area a chance, so one wrong weight does not lock the profile.

## 7a. The pace of the voice

The owner's words: the voice sometimes speaks fast, and it must explain calmly, with no hurry. The session instructions of the voice
say: speak calmly and a little slower than a usual talk, with short pauses between thoughts, and explain what the person asked
before anything else.

## 8. What stage 1 replaces

- The keys `offer` and `offer_text` of the routing step and of the follow call, and the offer rules in their prompts. The routing
  step and the follow call decide the answer only. One place decides offers.
- The list `offered` of the voice bridge moves into the profile events.
- The kind path of the content base, the two path entries, and the path code of the app (the next stop, the cross links, the
  bridge sentences, the move between stops) are removed. The scenes, screens, and pictures stay: they are ready content.

## 9. Measure

From the profile events of a device, with no extra tool:

- the share of offers taken, refused, and with no answer,
- the count of turns in a talk, and the count of views opened in a talk,
- the count of areas that a person opened.

Before the build, one free rehearsal with scripted replies must show each rule of sections 6 and 7. One paid check with the real
decision model must show that it picks a fitting candidate and answers `none` when no candidate fits.

## 10. Later stages

- A wording of the offer by a model, in place of the ready sentence.
- The typed chat.
- A profile across devices.

## 11. Open points

- Assumption: the idea call ends before the voice ends its answer. If it is late by more than 3 s, the short list has no ideas.
- Assumption: the decision call adds about 1 s after the answer, and the voice speaks during it. Test: the timing of the present
  direct Decisions call (2.3 s for the fast open, with the routing step beside it).
- Unresolved decision: how many days a seen view stays out of the candidates. It affects section 5. Proposal: 7 days.
