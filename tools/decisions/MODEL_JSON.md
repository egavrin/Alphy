# The form of `model.json` (format 1)

The local decision model of the voice mode ships in `app/src/main/assets/decisions/`: the graph, the tokenizer, and `model.json`.
The app reads all that can change from `model.json`. A new model with the same form needs no Kotlin change. The Kotlin reader is
`voice/LocalDecisions.kt` (`ModelSpec`). The reference runtime of a model folder is its `decide.py` (only `tokenizers`, `onnxruntime`,
`numpy`). An unknown key is ignored. A missing required key, an unknown `format`, a `packing` other than `one_row`, or an `id_map` turns
the local model off: «Модель решений» «На телефоне» then gives no decisions, and each phrase goes on as a normal turn.

## Keys

| Key | Value |
| --- | --- |
| `format` | `1`. |
| `version` | A text that names this build of the model. «Голос» → «Проверка» → «Решения фраз» shows it. |
| `name` | Free text for people. |
| `trained` | `false` for a trial model. The app does not read it since Alpha 53 (the proof that held a trial model is removed): ship only a trained model. |
| `files` | `graph` (ONNX file), `tokenizer` (the unchanged `tokenizer.json` of `jhu-clsp/mmBERT-small`), `id_map` (must be `null`: the id map is inside the graph). |
| `tokens` | The token texts of `cls`, `sep`, `mask`, `pad`, and `unk` in the tokenizer. |
| `text_replace` | Text to replace in each slot and template text before the tokenizer, such as `{"<mask>": " "}`. |
| `temperature` | Each logit is divided by it before the softmax. |
| `packing` | `one_row`: one row holds the blocks of all questions whose slots have values. |
| `lengths` | `row`: the longest row (the row is cut there, and a question with a marker past the cut is not asked). `null` or a missing key means no cut. |
| `slots` | `hint.max_chars`: the hint slot is `LiveProtocol.spoken(hint, max_chars)`, as the cloud question gets it. |
| `row` | The parts of a row, in order (below). |
| `block` | `head_end`: a token after the head of each question block, or `null`. `option`: the template of an option with no text. `described_option`: the template of an option with a text. |
| `graph` | The names of the inputs `input_ids`, `attention_mask`, `marker_pos`, `marker_mask`, `qtype`, the output `logits`, and `qtype_value` (0 for choice). |
| `questions` | The questions that the model knows (below). With «На телефоне», each other question of the app (such as `user_pick`) gets no answer. |

## Slots

A template takes slots in braces. The app fills them from the finished phrase. An empty text is no value.

| Slot | Value |
| --- | --- |
| `{words}` | The finished words of the person. |
| `{scene}` | The scene text of the bridge (`LiveVoiceBridge.sceneText`), or none. |
| `{hint}` | The offer that waits, cut by `LiveProtocol.spoken(hint, slots.hint.max_chars)`, or none. |
| `{step_labels}` | From the scene: `1. label 2. label ...`, or none. |
| `{step_lines}` | From the scene: `1. label: sentence 2. label: sentence ...`, or none. |

The scene is read as `decide.py` reads it: the lines after the first that match `^(\d+)\. (.*?)(?:: (.*))?$`.

## Row parts

- `{"token": "cls"}`: one token of `tokens`.
- `{"questions": true}`: the blocks of all questions whose `needs` have values, in the order of `questions`. The row does not depend
  on the questions that the app asks or takes: the model was trained with all blocks.
- `{"text": ["template", "fallback", ...], "max": N, "end": "sep"}`: the first template whose slots all have a value. The part
  is left out when no template has values or its text gives no tokens. `max` (optional) keeps the first N tokens. `end` (optional)
  is a token after the text, only when the text is in the row.

## A question block

`{"name": "user_command", "needs": ["scene"], "limit": 0.95, "head": "command", "step_values": false, "options": [...]}`

- `name`: the question name of the app (`LiveProtocol`): `user_command`, `user_step`, `user_view`, `user_offer`.
- `needs`: the slots that must have a value. Without them, the block is not in the row and the question gets no answer.
- `limit`: the answer acts when the probability of the choice is at or over it. Under it, the answer is the choice `none` of the
  question (`PhoneDecisions`), and no cloud is asked. Set it at or over the line at which the bridge acts on that answer
  (`LiveVoiceBridge`: `COMMAND_MIN` 0.6, `GO_TO_STEP_MIN` 0.6, `QUESTION_MIN` 0.8, `PHOTOS_MIN` 0.75, `ACCEPT_MIN` 0.5).
- `local`: not read since Alpha 53. Every question of the model is answered on the phone, `user_view` (photos) too. A copy of a
  model folder can keep or drop the key.
- `head`: the head text, as is (no slots). Block = `ids(head)`, then `block.head_end` when set, then for each option: a marker
  (`tokens.mask`), then `ids(option text)`.
- `options`: `[{"value": "next", "text": null}, ...]` in the output order. The option text is `block.option` (with `{value}`)
  when `text` is null, else `block.described_option` (with `{value}` and `{text}`).
- `step_values`: when true, the values `1` to N (N = the steps of the scene) come before `options`, each with no text.

The app also applies one rule that this form does not hold: a `go_to` command of the phone acts only when the `user_step` answer also
acts (at or over its limit) and is not `none` (`PhoneDecisions.goToRule`). Else the command is `none`.

## Graph and answer

The graph gets one row (batch 1): `input_ids` (tokenizer ids), `attention_mask` (all 1), the marker positions (`marker_pos`),
`marker_mask` (all true), and `qtype` = `qtype_value`. The output `logits` [1, markers] holds one score for each marker, in marker
order. For each question: `p = softmax(logits / temperature)` over its own markers, the choice is the value with the largest `p`,
and its probability is that `p`.

The app runs ONNX Runtime with all graph optimizations (`ALL_OPT`) and the default kernels. On the arm64 emulator these are the
KleidiAI kernels, as on an Apple M4, so `decide.py` with its defaults is the reference of the device tests. Without KleidiAI
(`mlas.disable_kleidiai`), the 4-bit graph of round 1 differs by up to 0.22 in a probability.

## Test fixtures

`tools/decisions/make_parity.py --model-dir <model folder> --out app/src/androidTest/assets/decisions` makes the references of
`LocalDecisionsTest` (T1 tokenizer ids, T2 rows and answers) with the `decide.py` of that folder, from its `final-example.json` and
`test-inputs.json`.

## Not in this form

A change of the tokenizer type, of the graph inputs, or of the answer (softmax over the markers of each question) needs a
Kotlin change. The model files in Git LFS have their size and SHA-256 in `verifyModels` (`app/build.gradle.kts`): a new model
changes those lines too.
