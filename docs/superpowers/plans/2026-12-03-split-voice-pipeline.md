# Split voice pipeline: build plan

Date: 2026-12-03. Status: plan for the owner's approval. Nothing is built.

**Goal:** a voice mode that does not use GPT-Live: a recognition stream, the chat agent, an ElevenLabs voice, Jev for decisions, and a stop rule that other speech does not trigger.

**Spec:** `docs/superpowers/specs/2026-12-03-split-voice-pipeline-design.md`, section 14. The local decision model has its own spec: `docs/superpowers/specs/2026-12-03-local-decision-model-design.md`.

**How the plan is cut:** stages. Each stage is a finished part with its own release. One large job builds, tests, and fixes a whole stage.

## Global constraints

- No behavior, text, rule, or test for one scenario, topic, or demo.
- No compatibility layer for an earlier Alpha version. No silent delete of a stored key or of user data.
- One mechanism: the stage, the screens, the walk, the hints, and the chat agent stay as they are. The new engine gives them the same events as GPT-Live gives today.
- A key is never in a log, a test record, or a file of the repository.
- Tests are end-to-end device tests with scripted servers. Each test run leaves a record that a person can repeat. No unit test after the code.
- No debug build on a physical phone. A phone check uses a published release.

## The seam

Today `ui/LiveVoiceBridge.kt` talks to `voice/LiveVoiceSession.kt` through two surfaces:

- The session calls `LiveVoiceHost`: the text of the person, a hand-off of a request, a decision answer, the text of the voice with its times, the end of the voice.
- The bridge calls the session: speak this text, skip a sentence, mute, touch, sound, stop.

Stage 1 makes these two surfaces one interface, `VoiceEngine`, with two engines behind it: the present GPT-Live session, and the new split engine. The bridge keeps one code path.

## Stage 0: choices before the build (no release)

| Item | Result | Paid |
| --- | --- | --- |
| Voice audition | The same three Russian texts (a short answer, a walk step for a child, a long explanation) in the five Russian voices of Silero v5 and in about four ElevenLabs voices. The owner picks by ear. | At most $2 |
| Silero on Android | The owner prefers a voice on the phone (2026-12-03) and named Silero. The probe answers three questions: a way to run the model in the app (it ships for PyTorch only), the time to the first sound of a sentence on a phone-class processor, and the size in the APK. Bar: first sound of a sentence in at most 0.5 s, and at most 80 MB. | None |
| Stream timing | Time to the first audio of an ElevenLabs sentence stream, and time from the end of a phrase to the final text of the OpenAI transcription stream, on Russian recordings that exist in the test assets. | At most $1 |
| Jev follow question | A tuning of the follow question text for Jev on the 66 recorded phrases, with the other questions unchanged. Bar: at least 10 of 12 follow phrases, and no loss in the other groups. | At most 200 Jev calls |

Stage 0 changes no file of the app. Its records go to `evidence/split-voice/stage-0/`.

### The voice after stage 0

- If the owner picks a Silero voice and the Android probe passes its bar, stage 1 ships the Silero voice on the phone as the default, and ElevenLabs is the cloud choice in «Голос». Stage 5 is then done in stage 1.
- If the owner picks a Silero voice and the probe fails, stage 1 ships ElevenLabs, and the report names what blocks Silero.
- If the owner picks ElevenLabs, the plan stays as written.

Facts on Silero v5 from its public pages, not tested here:

- License CC BY-NC 4.0: use that is not commercial, with the name of the author. A commercial use needs a license from Silero. So the APK needs the license text and the credit, and a paid Alphy later needs that license.
- The model ships as a PyTorch package. Its pages name no ONNX file and no Android way. PyTorch Mobile is at its end of life, so the probe tries ExecuTorch and an ONNX export.
- It places the word stress by itself, and it has five Russian voices.

## Stage 1: the split engine with cloud parts (release Alpha 47)

One job. Estimated size: 2,500 to 3,500 changed lines with tests.

### Requirements

| Id | Requirement |
| --- | --- |
| E1 | `VoiceEngine` is the one interface between the bridge and a voice engine. The GPT-Live session implements it with no change of behavior. |
| E2 | «Настройки» → «Голос» has the choice «Голосовой движок»: «GPT-Live» (the default in this release) and «Новый». The next start of the voice mode takes the choice. |
| E3 | The new engine recognizes each phrase on the phone with GigaAM v4 (`SpeechInput` of Alpha 48) and gives the bridge the text of the person. No microphone sound leaves the phone. It reads no sound while the microphone is muted or a touch gate is closed. |
| E4 | The end of a phrase comes from a voice activity model on the phone (Silero VAD, MIT license), behind an interface `PhraseEnd`. The model also gates the stream: silence is not sent. Each finished phrase becomes one hand-off to the chat agent. The pause limit starts at 200 ms plus the model's own delay: a measure of 2026-12-03 showed that 100 ms cuts a phrase at a comma. |
| E5 | For each finished phrase, one Jev call asks the questions that the bridge has open (command, step, hint answer, photos, view). The answers reach the bridge in the present decision form, so the present limits and rules apply. Without a Typesafe key, the OpenAI Decisions model answers the same call. |
| E6 | The engine speaks each text of the bridge with the Silero voice of Alpha 47, sentence by sentence, behind the voice interface. It reports each sentence to the bridge at the moment that its sound starts, and the end of the reply at the moment that the sound ends. A cloud voice is not in this release. |
| E7 | A stored short sound plays at once after the end of a phrase and stops when the first sentence starts. |
| E8 | While Alphy speaks, the end-of-phrase model cuts each stretch of speech and GigaAM reads it. Only these stop the reply: the name «Алфи» in the text (forms: «алфи», "alfi", "alphi", «алфе», "alphe"), a stop word of the list, or a tap on the stage strip. A word that is in the sentence that plays does not count. Other recognized speech during a reply starts no hand-off and stops nothing. |
| E9 | After a stop, the engine listens. «Продолжай» goes on from the sentence that was cut, from its start. |
| E10 | While Alphy is silent, each finished phrase is a turn, with no word and no button. |
| E11 | «Сервис ИИ» has a field for the Typesafe key, stored as the present key is stored, with a check of the key and a delete. The consent text names the provider and what it receives (the text of each phrase). |
| E12 | Each stop writes one line to the phone log with the tag `AlphyVoice`: the cause (name, stop word, tap), the time from the word to the silence, and counts. No text and no audio. |
| E14 | Key word start (the owner's requirement of 2026-12-03: a full replacement of the GPT-Live scenario, plus recognition that a key word switches on). «Голос» has the choice «Когда слушать»: «Всегда в голосовом режиме» and «По слову „Алфи“». With the key word choice, a detector on the phone listens while the voice mode is open, and no sound goes to recognition before the word. The word opens recognition for one phrase, to its end by silence. The same detector stops a reply. The detector of this release is the read of each stretch of speech by GigaAM with a text match of the name (the key word probe: 0 false starts in 10 hours, 6% missed in a quiet room, and the question after the name comes from the same read). The owner's decisions of 2026-12-03: «По слову „Алфи“» is the default. After each answer of Alphy, recognition stays open for 8 s for a follow phrase with no name (one named constant). A phrase in that time starts a new 8 s after its answer. |
| E16 | «Алфи» opens the voice mode while the app is open on the screen and the voice mode is closed (the owner's decision of 2026-12-03). The detector listens only while the app is in the foreground with the microphone permission, and a visible mark shows that it listens. A switch in «Голос» turns this listening off. No listening with the app closed or the screen off: the owner gave no word on a permanent notification, so none is built. |
| E15 | Full replacement: each function of the voice mode that works on GPT-Live today works on the new engine: screens with a walk, spoken commands, hints and their answers, the early photo search, ready views, the telling by the listener, the touch and sound gates, and the mute button. T2 covers them with one script on both engines. |
| E13 | The cost screen text and `docs/voice-integration.md` describe the new engine, its providers, and its limits. |

### Tests (device, scripted servers, with records)

| Id | Test |
| --- | --- |
| T1 | The whole present voice suite passes on the GPT-Live engine after E1. |
| T2 | A scripted talk on the new engine: a phrase, a screen with a walk of three steps, a command «Дальше», a hint and «Да»: the same stage states as the same script on GPT-Live. |
| T3 | Speech of another person during a reply (recognized text with no name and no stop word): the reply plays to its end, and no hand-off starts. |
| T4 | The name, a stop word, and a tap each stop a reply. «Продолжай» plays the cut sentence again and then the rest. |
| T5 | No ElevenLabs key: the phone voice speaks. A failed voice request in the middle of a reply: the phone voice speaks the rest. No Typesafe key: the Decisions model answers. |
| T6 | A muted microphone and a touch gate send no sound to the recognition stream. |
| T7 | The key fields: store, check, delete, and the consent text. An update over Alpha 46 keeps the OpenAI key. |

### Live check before the release

One paid set with real services and recorded Russian speech from the test assets: five talks on new subjects. Read each events record. Budget: at most 30 minutes of recognition, 20,000 characters of voice, 300 Jev calls, and 150 chat calls (about $5).

### Known limits that ship

- The emulators have no microphone sound, so no test proves that a phone hears «Алфи» over its own loudspeaker voice. The owner's phone shows it, and E12 records it.
- The first sound of the answer comes later than with GPT-Live. E7 fills the gap.

## Stage 2: the verdict and the strict ways (release)

After the owner's verdict on Alpha 47:

- The new engine becomes the default. GPT-Live, its session, its protocol code, its tests, and its documents go.
- Two strict ways to start a phrase, as a setting: the name before each phrase, and a held button.
- Fixes from the phone log of stage 1: the stop word list, the forms of the name, the timing limits.

## Stage 3: recognition and the key word on the phone (release)

- A Russian recognition model on the phone in place of the cloud stream, with the cloud stream as the fallback.
- A key word model for the name, by the method of anchor vectors from five recordings.
- A probe on a phone decides each model before the build: speed, heat, and accuracy on children's phrases.

## Stage 4: the local decision model

By its own spec. Its stage 1 (the checked test set and the base table) shares no file with this plan, so it can run beside stage 1 of this plan.

## Stage 5: the voice on the phone

When a phone voice passes an audition by the owner.

## Order and time

| Step | Depends on | Estimate |
| --- | --- | --- |
| Stage 0 | The owner's approval of this plan | About 1 hour, then the owner's pick of a voice |
| Stage 1 | The voice pick | About 4 hours of build and tests, then the live check and the release |
| Stage 4, part 1 | Nothing | Beside stage 1 |
| Stage 2 | The owner's verdict on Alpha 47 | About 2 hours |
| Stages 3 and 5 | Phone probes | Not estimated |

## Plan choices that differ from the spec

- None. An earlier form of this plan took the end of a phrase from the recognition stream in stage 1. The owner confirmed on 2026-12-03 that recognition on the phone is the target, so the phone model for the end of a phrase is in stage 1 (E4). The Silero voice source brings a model runtime into the APK before stage 1, so the voice activity model needs no second runtime.
