# Voice mode on the phone: full design

Date: 2026-12-03. Status: the owner decided each point of sections 2 to 6 on 2026-12-03. Section 12 lists what is still open.
The build plan is `docs/superpowers/plans/2026-12-03-split-voice-pipeline.md`.

## 1. Goal

The voice mode stops using GPT-Live. The voice, the recognition, the end of a phrase, and the key word run on the phone.
Only the answers, the screens, and the decisions on a phrase stay in the cloud.

Reasons, from the owner:

- The GPT-Live voice sounds bad.
- Other speech in the room stops a reply, and the reply does not come back.
- GPT-Live is the largest part of the cost of a talk.

## 2. What the person gets

| Moment | Behavior |
| --- | --- |
| The app is open, the voice mode is closed | A small detector listens for «Алфи». The word opens the voice mode. A mark on the screen shows the listening, and a switch in «Голос» turns it off. |
| Start by hand | One press of the voice button opens the voice mode, as today. |
| Alphy waits | Only the detector listens. «Алфи» opens recognition for one phrase. |
| The person speaks | Recognition runs to the end of the phrase, which a pause of about 0.5 s shows. |
| Alphy thinks | A short stored sound plays at once. The answer starts about 1.5 to 2 s after the phrase. |
| Alphy speaks | The Silero voice reads the answer sentence by sentence. The walk of a screen follows the sentence that plays. |
| Stop | «Алфи», a stop word, or a tap on the strip stops the reply. Other speech stops nothing. |
| After a stop | «Продолжай» goes on from the start of the sentence that was cut. |
| After an answer | Recognition stays open for 8 s for a follow phrase with no name. Each answer starts a new 8 s. |
| End | ✕ closes the voice mode. An open mode costs nothing, so it ends by time only as a battery guard. |

«Голос» also has the way «Всегда»: in the voice mode, each phrase is a turn with no name. «По слову „Алфи“» is the default.

## 3. Parts

| Part | Model | Where | License | Size | State on 2026-12-03 |
| --- | --- | --- | --- | --- | --- |
| Voice | Silero v5 (`v5_6_ru`), five voices | Phone | CC BY-NC-SA 4.0, no commercial use | 62 MB | Released in Alpha 47 as a voice source |
| Recognition | GigaAM v4, whole phrase | Phone | MIT | 247 MB | In build as a voice input source |
| End of phrase | Silero VAD | Phone | MIT | 2 MB | In build with recognition |
| Key word «Алфи» | Decided by the key word probe | Phone | By the probe | By the probe | Probe runs |
| Decisions on a phrase | Jev, one call for each finished phrase | Cloud | Paid service | None | Question texts tuned, not in the app |
| Answers and screens | The chat agent, as today | Cloud | Paid service | None | No change |
| Model runtime | ONNX Runtime | Phone | MIT | 37 MB | In the app since Alpha 47 |

All model files ship inside the APK (the owner's decision). The APK goes from 368 MB to about 615 MB.

Later replacements, each behind the same interface:

- Decisions: a local student of Jev (`2026-12-03-local-decision-model-design.md`).
- Voice: a model with a commercial license, if Alphy gets a paid form.

## 4. States of the voice mode

```
                 «Алфи» or the voice button
   [app open] ------------------------------> [wait for the name]
                                                   |  «Алфи»
                                                   v
                              +------------> [listen to a phrase]
                              |                    |  pause of 0.5 s
                              |                    v
                              |               [think]  (wait sound)
                              |                    |  first sentence ready
                              |                    v
          a phrase in 8 s     |               [speak] ---- «Алфи», stop word, tap ----> [stopped]
                              |                    |  last sentence ends                    |
                              |                    v                                        | «Продолжай»: back to [speak]
                              +----------- [follow time, 8 s]                               | another phrase: [think]
                                                   |  8 s with no phrase
                                                   v
                                           [wait for the name]
```

| State | Microphone goes to | Leaves on |
| --- | --- | --- |
| Wait for the name | The key word detector only | «Алфи», or ✕ |
| Listen to a phrase | The end-of-phrase model and the recognizer | The end of the phrase, or 8 s with no speech |
| Think | The key word detector | The first sentence of the answer |
| Speak | The key word detector, and the recognizer on each stretch of speech | The end of the answer, or a stop |
| Stopped | The end-of-phrase model and the recognizer | A phrase |
| Follow time | The end-of-phrase model and the recognizer | A phrase, or 8 s |

In the way «Всегда», the state "wait for the name" does not exist: after an answer the mode listens to a phrase at once.

## 5. One turn, step by step

| Step | Part | Time |
| --- | --- | --- |
| 1. The phrase ends | End-of-phrase model: a pause of 0.5 s | 0.5 s |
| 2. Text of the phrase | GigaAM decodes the whole phrase | About 0.05 to 0.2 s on a phone (estimate from a computer measure) |
| 3. Wait sound | Stored on the phone | At once after step 1 |
| 4. Decisions and the answer, at the same time | Jev: command, hint answer, photos, ready view (0.3 s). Chat agent: the first sentence (about 1.5 s, measured). | 1.5 s |
| 5. First sound of the answer | Silero | 0.02 to 0.15 s (measured on the owner's phone) |

End of the phrase to the first sound of the real answer: about 2.2 to 2.4 s. With GPT-Live it is 2.5 to 3 s.
A spoken command («Дальше», «Повтори») needs no chat call: it acts after step 4's Jev answer, about 1 s after the phrase.

## 6. Stop rule while Alphy speaks

- The key word detector hears «Алфи» and stops the reply.
- The end-of-phrase model cuts each stretch of speech. The recognizer reads the stretch. A stop word in it («стоп», «подожди», «хватит», and their forms: the list is in one place) stops the reply.
- A tap on the strip stops the reply.
- Each other stretch of speech is dropped: it stops nothing and starts no turn.

The phone hears Alphy's own voice from its loudspeaker. Two guards:

- The echo canceler of the phone, as today.
- The app knows the sentence that plays. A stop word that is in that sentence does not count.

## 7. What leaves the phone

| Data | Today (GPT-Live) | New mode |
| --- | --- | --- |
| The sound of the microphone | To OpenAI, all the time | Never |
| The text of each phrase | To OpenAI | To the chat agent and to Jev |
| The text of each answer | From OpenAI | From the chat agent. The phone makes the sound. |

## 8. Cost of one hour of talk (estimate)

| Part | Today | New mode |
| --- | --- | --- |
| Voice session | $3.00 | $0 |
| Classifier | about $1.7 | about $0.05 (Jev, one call for each phrase) |
| Answers and screens | about $2.0 | about $2.0 |
| Total | about $6.7 | about $2.1 |

## 9. Structure in the code

One interface for each part, so a model can change with no other change:

| Interface | Does | Implementations |
| --- | --- | --- |
| `VoiceEngine` | The voice mode for the bridge: text of the person, hand-offs, decisions, speech of a text, stop | GPT-Live (today), the new engine |
| `SpeechInput` | A phrase to text | Provider, phone recognizer, GigaAM |
| `PhraseEnd` | Start and end of speech | Silero VAD |
| `KeyWord` | «Алфи» in the sound | By the probe |
| `SpeechOutput` | A text to sound | Phone voice, cloud voice, Silero |
| `DecisionSource` | Typed answers on a phrase | Jev, OpenAI Decisions, later the local student |

The stage, the screens, the walk, the hints, and the chat agent do not change. The new engine gives the bridge the same events as GPT-Live gives today.
The new engine ships beside GPT-Live with a switch in «Голос». After the owner's verdict, GPT-Live and its code go.

## 10. Keys

- OpenAI: the chat agent, as today.
- Typesafe: Jev. «Сервис ИИ» gets a field for it. Without it, the OpenAI Decisions model answers.
- No key for the voice, the recognition, the end of a phrase, and the key word.

## 11. Releases

| Release | Content | State |
| --- | --- | --- |
| Alpha 47 | Silero as a voice source, with a sample and timing | Published |
| Alpha 48 | One release (the owner's decision): GigaAM and Silero VAD as a voice input source, and the new engine of sections 2 to 6 whole, beside GPT-Live | In build |
| After the verdict | The new engine by default, GPT-Live removed | |

## 12. Open points and risks

Not decided:

- Listening with the app closed or the screen off needs a permanent notification. Not built without the owner's word.
- A cloud voice (ElevenLabs) as a second choice in the new engine. Measured and possible (first sound 0.11 to 0.15 s). Not in the first engine release unless the owner asks.

Risks that only a phone and real voices can settle:

- The key word is the door into each dialog. A miss of «Алфи» makes the person repeat. All probe speech is synthetic.
- «Алфи» and a stop word over Alphy's own loudspeaker voice.
- Children's speech on GigaAM. No test recording of a child exists.
- Battery and heat when the detector listens for a long time.
- The pause of 0.5 s can cut a slow speaker or wait too long for a fast one.

Known limits of the parts:

- GigaAM gives no text while the person speaks, and it writes digits («7»).
- Silero can put a wrong stress in a word with two readings, and it reads numbers only in the basic form.
- The Silero voice license permits no commercial use.

## 13. Evidence

The measures behind this design are in the project's ignored evidence folders of 2026-12-03: the fill probe, the Jev test, the stream timing, the Silero probe on Android and on the owner's phone, and the recognition probe.
Prices come from public pages read on 2026-12-03.
