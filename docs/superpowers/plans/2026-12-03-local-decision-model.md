# Local decision model: plan

Date: 2026-12-03. Status: plan for the owner's approval. Nothing is built.

**Goal:** a small model on the phone answers the simple decision questions of the voice mode. The cloud model answers only when the phone is not sure.

**Spec:** `docs/superpowers/specs/2026-12-03-local-decision-model-design.md`.

**Depends on:** the new voice engine (`2026-12-03-split-voice-pipeline.md`, requirement E5), which gives one decision call for each finished phrase. Stages D1 to D3 need no file of the app and can run before it.

## Teacher

The one teacher is DeepSeek (the owner's decision of 2026-12-03, for license reasons). No answer of Jev or of the OpenAI Decisions model becomes a training label, a calibration label, or a label of the test set.
Jev and the Decisions model are only measured on the test set, as the baselines that the local model replaces.
DeepSeek is a chat model: it gives a choice as text, with no probability. So each item gets three DeepSeek answers, and an item is "sure" when the three agree.

## 1. What changes for the person

| Point | With Jev in the cloud (after the new engine) | With the local model | How sure |
| --- | --- | --- | --- |
| A spoken command acts («Дальше», «Повтори», «Назад») | About 1.0 s after the phrase: pause 0.63 s, read 0.07 s, Jev 0.32 s | About 0.75 s: the Jev wait is replaced by at most 0.05 s | Jev time measured. Local time is a target. |
| The worst case of the decision | 0.47 s (measured), more on a weak network | The same as the usual case: no network in it | Target |
| Commands with no network or a weak one | Do not work | Work | By design |
| The text of a phrase goes to a second company | Each phrase | Only the phrases that the phone is not sure of (target: at most 40%) | Target |
| Cost of decisions for one hour | About $0.05 | About $0.02 | Estimate. The gain is small. |
| Size of the app | About 640 MB | At most 60 MB more | Bar |

The plain result: the gain is speed and independence, not money. The decision call is already cheap after the new engine.

## 2. Metrics

Each metric has a baseline, a bar, and a way to measure. All accuracy figures use the checked test set of stage D1.

| Id | Metric | Baseline | Bar | Measured by |
| --- | --- | --- | --- | --- |
| M1 | Wrong take: a wrong answer that the phone gives at or over its limit | None (no local model) | At most 1% of all items, for each question | The checked test set |
| M2 | Local share: items that the phone answers itself | 0% | At least 80% for commands, at least 60% for hint answers | The checked test set |
| M3 | Right answers of the whole system (phone, then cloud for the rest) | Jev alone, measured in D1 (66 phrases today: 61 right before tuning) | Not lower than Jev alone minus 1 point | The checked test set |
| M4 | Time of one phrase with all local questions | Jev: 318 ms median, 472 ms worst | At most 50 ms median and 150 ms at the 95th percentile, on the owner's phone | A timing test in the app, numbers in the log |
| M5 | Size and memory | 0 | At most 60 MB in the APK, at most 150 MB loaded | The APK and one memory measure |
| M6 | Commands with no network | Fail | Each command of the test script acts | A device test with the network off |
| M7 | Phrases that need a cloud decision call | 100% | At most 40% | The log counts of the shadow release |
| M8 | Agreement with the cloud in real use, on the items that the phone would take | None | At least 97% over at least 300 real phrases | The log counts of the shadow release |

The bars M1 and M2 come from the spec. M3 to M8 are new in this plan. The owner can change each bar.

### Stop rules

- After D1: if no base model reaches 70% right on commands with no training, the report says so and names the expected gain of training before D2 starts.
- After D3: if M1 holds only with a local share under 50% for commands, the model does not ship. The report gives the numbers.
- After D4: if M8 fails, the limits go up or the question stays in the cloud. The switch of D5 covers only the questions that pass.

## 3. Stages

Each stage is one job with one result that the owner sees.

### D1. Test set and base table (no app change)

- A checked test set of about 400 items: the 66 recorded phrases, and new ones for each question (command, step, hint answer, photos). Each item has the phrase in the form that the recognizer gives, its context, and the answer.
- DeepSeek answers each item three times. The owner checks the items where the three answers differ, and a random 50 of the others. About 1 hour of the owner's time. The owner's answer is the label.
- The base table on that set: Jev, Decisions, the open Laya model with no training, the owner's earlier student, and a match by the embedding model that the app has.
- Result: one table with right answers and time for each. It fixes the baseline of M3.
- Paid: at most 1,500 DeepSeek calls, and one run of each baseline on the set (about 400 calls each). About $1.
- Needs: the owner's word on the download of the open Laya model and its base model.

### D2. Training data (no app change)

- 5,000 to 10,000 items for the local questions, written by a chat model on many subjects, in Russian and English, in recognizer form (short, with and without punctuation, with digits, with recognition errors).
- Real contexts: scene lines, hints, and step lists from the fixed screens and the recorded talks.
- DeepSeek labels each item three times. An item whose three answers agree keeps that label. Each other item is dropped from the training data. The owner checks a sample of 100 of the kept items.
- No item of the test set and no near copy of one is in the training data.
- Paid: at most 30,000 DeepSeek calls for the labels and 400 chat calls for the phrases (about $5).

### D3. The student (no app change)

- Fine-tune a small multilingual encoder with the Laya tool on the data of D2. Try at most three settings.
- Calibrate one limit for each question on a part of the data that is not the test set. The labels have no probability, so the limits come from the student's own scores against the labels.
- Quantize and export for the runtime of the app.
- Result: M1, M2, M3 on the test set, and the time on the computer. The stop rule of D3 applies.

### D4. In the app, shadow mode (a release)

- `LocalDecisions` implements `DecisionSource`: the tokenizer of the base model in Kotlin, the model call, the limits.
- A test asserts equal answers of the app and of the computer on the whole test set, and equal token ids on 500 texts.
- The local model runs beside the cloud model for each phrase and changes nothing. The log gets counts only: agree, differ, taken, time.
- M4, M5, and M6 are measured. M7 and M8 need the owner's use of the release, at least 300 phrases.

### D5. Local first (a release)

- For each question that passed M8, the phone answers when it is at or over its limit. The cloud answers the rest.
- The test script of the voice mode runs with the network off for commands.
- The release notes give M1 to M8 as measured.

## 4. Order and cost

| Stage | Depends on | Job time (estimate) | Paid | Owner's time |
| --- | --- | --- | --- | --- |
| D1 | Nothing | 3 hours | About $1 | 1 hour |
| D2 | D1 | 3 hours | About $5 | 20 minutes |
| D3 | D2 | 2 to 4 hours | None | None |
| D4 | D3 and the new voice engine | 5 hours | None | Normal use of the release |
| D5 | D4 with 300 real phrases | 2 hours | None | None |

D1 to D3 can run beside the voice engine job: they share no file with it.

## 5. Risks

- The owner's earlier student agreed with its teacher on 71% of all decisions and 90% of the simple kind. Commands and hint answers are the simple kind, so they are the ones planned for the phone. D1 and D3 test this before any app work.
- The tokenizer is the one new piece of exact code on the phone. A difference from the reference gives wrong answers with no error. The test of D4 guards it.
- One more model in memory beside the recognizer (280 to 550 MB loaded). M5 limits it.
- A change of a question text in the app later needs new labels and a new training for that question.
