# Local decision model: design

Date: 2026-12-03. Status: design for the owner's approval. Nothing is built.

## Since Alpha 53

The owner's order of 2026-12-04 replaces the shadow and proof parts of this design (L3 to L7). `docs/voice-integration.md`, section
"Decisions on the phone", is the present state.

- The round 5 model (`d5r5-s5-soft-ruleb-q4-2026-12-04`) ships. With «На телефоне», the default of each install, it answers all its
  questions alone, photos too, with no cloud decision call. An answer under its limit is `none`, and the phrase goes on to the chat model.
- The proof is removed: no SHADOW, LOCAL, or CLOUD state, no 300 compared answers, no switch «Решать на телефоне», and no reset.
- «Голос» → «Модель решений» selects «На телефоне», «Jev», or «OpenAI». One source answers each phrase, with no fallback to another one.

## 1. Intent

A decision model answers a typed question about a text: a choice from given values, or a probability. It writes no text.
Alphy calls a cloud decision model for the spoken phrases of the voice mode. The owner wants a decision model that runs on the phone.

Reasons:

- Speed: an answer with no network round trip.
- Cost: the classifier is about a quarter of the estimated cost of an hour of talk, and its cost grows with the length of a talk.
- Independence: it is the fourth local part of the split voice pipeline (voice, recognition, interruption, decisions).

## 2. What the decision model does today

All calls go to the cloud model `gpt-6-luna` through the OpenAI Decisions API.

| Question | Values | Where |
| --- | --- | --- |
| Spoken command | next, back, repeat, go to a step, continue, none | Trigger on each caption piece of the person |
| Step of a "go to" command | Step numbers | The same |
| Answer to a waiting hint | accept, refuse, none | The same |
| Early photo search | Probability | The same |
| Fast open of a ready view | The listed views, or none | One direct call for a request |
| Next step to offer | The listed candidates | One direct call |

The routing of a request and the fill of a screen are not decision questions. A writing model does them.

## 3. Measured base

Test of 2026-12-03: 66 recorded phrases, the app's own question texts, one run for each phrase.

| | OpenAI Decisions | Jev 1.14 |
| --- | --- | --- |
| Right answers | 60 of 66 | 61 of 66 |
| Taken at once by the app's limits | 58 | 60 |
| Median time of a call | 419 ms | 318 ms |
| 1000 calls | about $0.080 | about $0.041 |

- Jev is better on short answers («Угу.», «Ок.», «Пропустим») and surer on a ready view.
- Decisions is better on a follow question after a hint. The question texts were tuned for it.
- Both are baselines only. The owner decided on 2026-12-03 that the one teacher is DeepSeek, for license reasons: no answer of Jev or of the OpenAI Decisions model becomes a label.

The owner has an earlier student of Jev from another project: an mmBERT-small encoder trained with the open tool Laya (Apache-2.0), 49 MB after quantization, 365 ms for a request on a desktop computer.
It agrees with Jev on 71% of the decisions of that project: 90% on the questions with few fixed values, and about 51% on the hardest kind.
No human labels exist for it, and it never saw Alphy's questions.

## 4. Goals

- A local model answers the simple questions of section 2 on the phone.
- A wrong local answer must not be worse for the person than a slow answer. So the local model answers only when it is sure.
- One interface for decisions. A local source and a cloud source sit behind it.
- No decision question, text, or training item for one scenario, topic, or demo.

Non-goals:

- No local routing and no local fill of screens.
- No removal of the cloud decision model in the first release.

Anti-goal: a local model that takes a command wrongly. A false "next" or a false "yes" is worse than a wait of one second.

## 5. Approaches

| Approach | What | Good | Bad |
| --- | --- | --- | --- |
| A. Student encoder | A small multilingual encoder (mmBERT-small class), trained on Alphy's questions with answers of the teacher (DeepSeek). The method of the owner's earlier student. | Reads the phrase with its context (the scene, the hint). One pass for all questions. | Needs training data and a new runtime on the phone. About 50 MB. |
| B. Prototype match | The embedding model that the app already has compares the phrase with example phrases of each value. | No new model, no new runtime, no training. | Reads no context. Weak on a negative and on a follow question. Only for fixed values. |
| C. Small writing model | A small language model answers in text. | Flexible. | Slow on a phone (a recorded proxy: about 1 s for 512 input tokens). No calibrated probability. |

Decision: A is the target, as the owner directed. B is measured in stage 1 on the same test set as a baseline with no cost.
If B passes the bar for spoken commands, it can ship first, and A replaces it later. C is not used.

## 6. Architecture

```
finished phrase + context (scene line, hint, view list)
        |
        v
  DecisionSource (one interface)
        |
   +----+-------------------------+
   |                              |
 local model                 cloud model
 (answers when sure)         (Jev or Decisions)
   |                              ^
   +--- not sure, or not ready ---+
```

- **Local first.** The local model answers each question that it knows. An answer at or over the limit of its question is taken.
- **Cloud for the rest.** Under the limit, or for a question that the local model does not know, the cloud model answers as today.
- **One limit for each question**, set from the checked test set so that the share of false takes is under the bar of section 8.
- **Shadow mode first.** In the first release, the local model runs beside the cloud model and changes nothing. The app writes only counts to the log of the phone: agree, differ, time. It writes no phrase and no audio.
- **Which questions go local, in order:** spoken commands, then the answer to a hint, then the early photo search. The ready view and the next step stay in the cloud: their values change with each request.

With GPT-Live, the triggers inside the session stay on the Decisions model: only that model can run there. The local model then adds a faster first answer for commands.
After the voice replacement, each finished phrase gets one call through `DecisionSource`, and the cloud part can be Jev.

## 7. Training data

| Item | Plan |
| --- | --- |
| Phrases | Recorded phrases of the live checks (some hundreds). New phrases written by a chat model for each kind of question, on many subjects, in Russian and English, in the forms of a speech recognizer: short, with and without punctuation, with recognition errors. Target: 5,000 to 10,000 phrases. |
| Contexts | Real scene lines, hints, and step lists from the fixed screens and from recorded talks. |
| Teacher answers | DeepSeek answers each item three times. Where the three agree, the answer is the label. Each other item is dropped, or a person decides it. |
| Checked test set | About 400 items with labels that a person checked: the 66 present cases and new ones. This set is never used for training. It is the first set of this work with human labels. |
| Teacher cost | About 30,000 DeepSeek calls: about $5. |

The questions of the student are the app's present questions. A change of a question text in the app later needs new teacher answers for that question.

## 8. Bars

Measured on the checked test set, for each question:

| Measure | Bar |
| --- | --- |
| False take (a wrong answer at or over the limit) | At most 1% of all items |
| Local share (items answered on the phone) | At least 80% for commands, at least 60% for the answer to a hint |
| Time of one phrase with all local questions, on a mid-range phone | At most 150 ms (median) |
| Size on the phone | At most 60 MB |

The bars are an implementation choice. The owner can change them.

## 9. Runtime on the phone

The earlier student runs through a native runner (the Candle library, a quantized GGUF file) on a desktop computer.
Two ways to run it in the app:

1. Build the same runner for Android and call it through JNI.
2. Convert the student to the runtime that the app already has for its embedding model (LiteRT).

Stage 2 measures both on a real phone and keeps one. The model file ships as a download on first use or inside the APK: an open decision (section 12).

## 10. Stages

Each stage ends with a result that the owner sees.

| Stage | Content | Result |
| --- | --- | --- |
| 1. Base | The checked test set. On it: the two cloud teachers, the open multilingual Laya model with no training, the owner's earlier student, and approach B. | One table: what is free today, and how far it is from the bars |
| 2. Student | Training data, a student for commands and hint answers, quantization, the runtime choice, time on a phone. | Accuracy against the bars, time on a phone |
| 3. Shadow | `DecisionSource` in the app, the local model beside the cloud model, counts in the log. | A release with no change for the person, and real agreement numbers |
| 4. Local first | The local model answers when sure. | Faster commands, lower cost |

Stage 1 needs a download of open models to the work computer and a small paid budget for teacher answers.

## 11. Risks

- The earlier student agrees with its teacher on 71%. A student for Alphy can stay under the bars. Then the limit takes fewer items, and the gain is small.
- The teachers were measured on 66 items. A larger checked set can show more teacher errors.
- Children's phrases after a speech recognizer differ from written phrases. The data must hold recognizer output, not clean text.
- A second model on the phone beside the embedding model costs memory and battery. Stage 2 measures it.
- The license of the encoder weights must permit this use. Stage 1 confirms it.

## 12. Open decisions

1. The model file: inside the APK (larger download for each person) or a download on first use (needs a network one time)?
2. The cloud part after the voice replacement: Jev, or the Decisions model?
3. The bars of section 8.
