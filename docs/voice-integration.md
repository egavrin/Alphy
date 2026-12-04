# Voice integration

Voice input uses the GigaAM model on the phone (section "GigaAM on the phone"). The voice mode has two engines: the engine on the phone (GigaAM and the Silero voice) and OpenAI GPT-Live.
The spec of the first voice input is `docs/superpowers/specs/2026-11-16-unified-ai-provider-design.md` (sections 12 and 12A). Its provider transcription, phone recognizer, continuous session, and reply voice are removed.

## The «Голос» screen

«Настройки» → «Голос» (`VoiceSettingsScreen` in `ui/VoiceControls.kt`) holds these rows, in this order:

1. «Голосовой режим»: «На телефоне · русский и английский» (the default of a new install) or «GPT-Live · другие языки, платно». The choice is the engine of the next start of the voice mode.
2. «Голос ассистента»: «Женский» (the default) or «Мужской». One choice serves both engines (`VoiceSettings.liveVoice`). «Женский» is the Silero speaker `XENIA` and the GPT-Live voice `bossa`. «Мужской» is the Silero speaker `EUGENE` and the GPT-Live voice `flitz`. With the engine on the phone, «Прослушать» speaks a sample with the chosen Silero voice.
3. «Кто слушает» (section "The listener and the rules of telling").
4. Only with the engine on the phone: «Когда слушать» («По слову «Альфи»» or «Всегда»), then the switch «Слушать «Альфи» на экране чата».
5. «Проверка», closed by default. It holds «Проба распознавания» and, with the engine on the phone, the times of the last voice sample («Проба голоса»).

A stored choice stays when the app updates. The screen has no migration code.

## Voice input

The composer microphone starts one recording in both the full chat and the compact assistant.
It uses `voice/LocalSpeechInput.kt` (GigaAM and the Silero VAD) with every provider and with no account. The audio stays on the phone.
«Сервис ИИ» → «Голосовой ввод» says «на телефоне, запись не уходит с телефона».
Grant Android microphone permission when requested.
The inline waveform shows bounded root mean square (RMS) levels.
Text appears only after the recording ends. No partial text shows while the user speaks.
Review or edit the transcript, then press Send.
Cancel discards the recording or review and preserves the original draft and attachments.
A draft edit, conversation change, pause, screen lock, interruption, or error cancels the recording.
A late result cannot replace a changed draft.
Microphone denial shows a retry action and an Android settings link.

The recording ends at «Завершить запись», at «Отправить голосовой текст», or at 60 s. It counts any sound above the fixed floor as speech.
A recording with no sound or no text stops with «Не удалось распознать речь».

### GigaAM on the phone

Two parts do the work, each behind an interface that the engine on the phone uses again:

- `PhraseEnd` (`voice/PhraseEnd.kt`) finds the speech start and the end of a phrase in 16 kHz blocks. `SileroPhraseEnd` runs the Silero VAD model (`assets/vad/silero_vad.onnx`, MIT, 2,204,103 bytes, the file of the silero-vad repository) with the rules of `VADIterator` of the silero-vad package: 512-sample windows with 64 samples of context, speech from a probability of 0.5, silence below 0.35. A phrase ends after `SileroPhraseEnd.PAUSE_MS` (500 ms) of silence.
- `PhraseRecognizer` (`voice/GigaamRecognizer.kt`) turns one whole phrase into text. `GigaamRecognizer` runs GigaAM v4 (MIT) in the sherpa-onnx build `sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28`: an offline RNN-T model with punctuation, capitals, and digits.

The app runs the graphs with the ONNX Runtime that it has already. It does not use the sherpa-onnx library. The graphs load from the mapped APK, with no copy on disk.

| Part | Where |
| --- | --- |
| Frames: 400 samples every 160, centered as Kaldi `snip_edges=false`, mirrored at the edges | Kotlin |
| Log-mel features: periodic Hann window, 400-point DFT, power, 64 Kaldi mel bins from 0 to 8000 Hz, `log(max(x, FLT_EPSILON))` (the options that sherpa-onnx sets for GigaAM) | `assets/gigaam/features.onnx` from `tools/gigaam/features.py` |
| Encoder | `assets/gigaam/encoder.int8.onnx` (240,077,125 bytes) |
| Greedy RNN-T loop of sherpa-onnx: blank 1024 is last, at most 10 tokens in one encoder frame | Kotlin, with `decoder.onnx` and `joiner.onnx` |
| Tokens to text: the pieces joined, `▁` as a space | Kotlin, with `tokens.txt` |

The model files are in Git LFS. `verifyModels` in `app/build.gradle.kts` checks their sizes and SHA-256 before a release build. The APK stores them uncompressed.

The composer microphone loads the recognizer during the recording and releases it when the voice input stops (Send, Cancel, or an error). «Проба распознавания» loads its own copy at its first press and releases it when the block leaves the screen.

Measured on the emulator `AlphyAppFile2` (Android 17, arm64) by `LocalSpeechTest`:

- Memory: the proportional set size (PSS) of the app was 143,896 KB before the load, 693,844 KB right after the load of the recognizer, and 423,084 KB after 13 decodes. So the loaded recognizer takes about 280 to 550 MB.
- Load: 778 ms for the recognizer alone. «Проба распознавания» showed 524 ms to 792 ms for the VAD and the recognizer.
- Decode: 39 ms to 86 ms for the 10 short requests (1.7 s to 3.9 s of audio), 103 ms for 7.1 s. From the end of speech to the text: 700 ms to 721 ms, of which the pause wait was 628 ms to 642 ms.

«Проба распознавания» in «Проверка» records one phrase to its end by the VAD and shows the text and these measures in ms:

- «От конца речи до текста»: from the end of the last speech window of the VAD to the text.
- «Ожидание паузы»: the pause wait inside it.
- «Распознавание»: the decode time.
- «Длина записи»: the length of the audio.
- «Загрузка модели»: the load time of the VAD and the recognizer.

The log gets the same numbers with the tag `AlphyVoice`, and never the text or the audio.

Limits of GigaAM on the phone:

- The model writes numbers in digits («до 10», «семью 8»), with punctuation and capitals.
- No partial text shows. The text comes after the end of the recording.
- The tests use synthetic speech only. No test used a child's voice. The accuracy for a child is unknown.
- The model is Russian and English only.

## The Silero voice

The engine on the phone speaks with the Silero TTS v5 Russian model (`v5_6_ru`) on the phone with ONNX Runtime. No request leaves the phone.
The Silero model is licensed under CC BY-NC-SA 4.0, so this voice is for use that is not commercial only.
The license text and the credit are in `app/src/main/assets/licenses/silero-models.txt`, and «Лицензии» shows them.

The speaker follows «Голос ассистента» (`LiveVoice.silero` in `voice/VoiceSettings.kt`): `XENIA` or `EUGENE`. The engine reads the choice at each sentence.
`sileroSample` (`voice/SileroSpeech.kt`) makes and plays one sample text for «Прослушать». After the play, «Проверка» shows one line for each sentence with the time to the first sound, the time to make the whole sentence, and the audio length. One more line («Загрузка голоса») shows the model load time of this run.
The same numbers, with no text, go to the log with the tag `AlphyVoice`.

Two ONNX graphs in `app/src/main/assets/silero/` give PCM directly:

- `acoustic.onnx`: token ids, speaker, and sentence types in, mel frames out. It holds the duration and pitch predictors (float32), the duration and pitch rules of the package, the encoder, the length regulator, and the decoder.
- `vocoder.onnx`: mel frames in, 24 kHz PCM out. It holds the vocoder, the inverse Fourier transform, the overlap-add, the trim, the band filter, and the final `tanh`. Its weights are stored as float16 (SNR 37.7 to 52.9 dB against float32, same length).

Kotlin keeps the text front end (`voice/SileroText.kt`, `voice/SileroAccentor.kt`): sentences, whole numbers in Russian words, removal of unknown symbols, stress marks and ё by a port of the package accentor, and the sentence type ids.
Alphy runs the vocoder on chunks of mel frames (40 frames first, then 200, with 32 frames of context on each side), so the first sound comes before the whole sentence is made.
`tools/silero/` has the export, the float16 conversion, and the reference scripts. `app/build.gradle.kts` checks the size and the SHA-256 hash of each model file before a release build.

Limits:

- The homograph model of the package is not included. A word with two stress places (such as «замок») gets the stress of the accentor only.
- Numbers: only whole numbers up to 999 999 999 999 are read as words, in the nominative case. A decimal point or comma is a pause between two numbers. A number of 13 or more digits is read digit by digit. Dates, ordinals, and units are not changed.
- Latin letters, digits of other scripts, and other symbols that the model does not know are dropped. A text with no Russian letter gives no sound.
- The vocoder applies `tanh` to each chunk, not to the whole sentence. The parity test measured a correlation of at least 0.98 against the package.
- Each press of «Прослушать» loads the model again, so its load time is the real cold load.

## Voice mode («Голосовой режим»)

The voice mode is a full-duplex spoken dialog with OpenAI GPT-Live. GPT-Live talks with the user and hands each task to the chat agent of Alphy.
The spec is `docs/superpowers/specs/2026-11-18-live-voice-dialog-design.md`.

### The engine on the phone

«Голос» → «Голосовой режим» chooses the engine of the next start of the voice mode: «На телефоне · русский и английский» (the default of a new install) or «GPT-Live · другие языки, платно».
The design is `docs/superpowers/specs/2026-12-03-split-voice-pipeline-design.md`. The engine on the phone replaces GPT-Live fully: it opens no GPT-Live socket.
The bridge, the stage, the chat, and the hand-offs stay the same for both engines (`VoiceEngine` in `voice/VoiceEngine.kt`).

- `PhoneVoiceEngine` (`voice/PhoneVoiceEngine.kt`) takes the capture of `AndroidLiveAudio` with the echo canceler at 16 kHz, so no resample is necessary.
  The Silero VAD phrase end cuts each stretch of speech, and GigaAM reads it. The Silero voice speaks each sentence at 24 kHz on the playback track.
- The name on the screen is «Альфи». The spoken forms are the list `SpokenWords.NAMES` in `voice/PhoneParts.kt`. A form matches as a whole word at any place and in any letter case. «альфа» and «alpha» are also common words, so a talk about them can open a phrase.
- A start of the voice mode by the button listens to a phrase at once, with no name, for 8 s. After that time the mode waits for the name.
  The words after the name are the phrase. The name alone opens recognition for the next phrase.
- «Когда слушать»: «По слову «Альфи»» (the default) waits for the name. After each answer, a phrase with no name is accepted for 8 s (`FOLLOW_MS`).
  «Всегда» accepts each phrase.
- While Alphy speaks or thinks, only the name or a stop phrase acts. The stop phrases are the list `SpokenWords.STOPS` in `voice/PhoneParts.kt`.
  A phrase of one or more words matches the words of the text in the same order, at any place, with no punctuation and in any letter case. Other words, such as «минутку» or «пауза», do nothing.
  A stretch that holds only stop phrases and names is no question. A tap on the status line of the strip also stops the reply.
- Own speech: the echo canceler of a phone can leave a part of Alphy's voice in the microphone. The engine guards against it in each state, «Всегда» and a stopped reply included:
  - A stretch whose speech started before the end of Alphy's sound (the reply or a wait phrase) plus 400 ms (`OWN_MARGIN_MS`) is never a turn. Only the name or a stop phrase in it acts.
  - While Alphy speaks and for 3 s after the sound (`OWN_WINDOW_MS`), a name that Alphy said in the reply does not count. A stop phrase does not count when its words stand in the same order in the words of the sounding reply, or of the last reply inside that window.
  - In the same 3 s, a stretch of at least 3 words (`OWN_MIN_WORDS`), of which at least 60% (`OWN_SHARE`) are words of the reply, is dropped.
  - A person who answers sooner than 400 ms after the end of the reply is not heard, and must say the phrase again.
  «Продолжай» after a stop plays the stopped sentence again from its start, then the rest.
- Wait phrases (Alpha 51, R4) replace the wait sound. When no sentence of the reply is on its way 1500 ms after the end of the phrase (`PhoneTiming.waitFirstMs`), the voice says one phrase of `R.array.voice_wait_first`. 6 s later (`PhoneTiming.waitSecondMs`), it says one phrase of `R.array.voice_wait_second`. Each set gives its phrases in turn.
  - While a hand-off searches the web (`LiveVoiceHost.searching`, the search status `searching` of its message), the phrase is «Ищу в интернете» (`R.string.voice_wait_search`), once in a turn.
    The bridge also tells the engine when a search starts (`VoiceEngine.searchStarted`, Alpha 51, F4, and Alpha 52, K4). A search that runs at the first check time (1500 ms) gets the phrase of the search as phrase 1. A search that starts after phrase 1 gets it as phrase 2: at once when phrase 1 ended at least 1500 ms before, else when the search ran 2 s more (`SEARCH_PHRASE_HOLD_MS`) and the turn still waits with no reply sentence on its way. So a short search gets no second phrase. The limit of two phrases stays.
  - A turn gets at most two phrases. A fast reply gets none. A phrase with a stop phrase or the name is left out.
  - A turn that answers a question of Alphy continues its request: the routing decision `clarify` calls `VoiceEngine.replyAsks`, and the next turn counts the phrases of the turns before it. So a request gets at most two phrases in all, the phrase of the search included (Alpha 52, L2). Limit: a phrase can sound before the question itself, because the question comes with the routing reply (about 2.5 s), after the first check time. A model `clarify` that the provider turns into an answer step does not mark the next turn.
  - A sure command of the shown scene (`user_command` other than `none`, at least `LiveProtocol.COMMAND_MIN`) gets no wait phrase, also when it goes to the routing call, such as «Дальше» at the last step (Alpha 51, F5).
  - The worker of the voice makes the sound of each phrase ahead, when it has no sentence to make, and keeps it for each speaker.
  - A reply waits for the end of a phrase that sounds. A phrase that has not started is not said. A stop phrase or the name stops a phrase, as it stops a reply.
  - The words of a phrase are own speech (the rules above). A phrase goes into no chat message and no caption.
- The Silero voice reads only Russian letters. A sentence with none, such as an English one, is left out (Alpha 51, R2). When no sentence of a reply is left, the text still goes to the chat, the mode goes to the follow state at once, and the strip shows the note «Голос на телефоне говорит только по-русски…» (`R.string.live_voice_phone_only_russian`) until the next phrase, with the text of the reply in the caption line (Alpha 51, F7). In a reply of two languages, the caption line keeps each sentence that the voice skips beside the sentence before it. GPT-Live in «Голос» speaks other languages. A sentence that the voice fails on also ends the turn when nothing else is left to say.
- A spoken weather request with no place and no location permission (Alpha 52, L3) opens no permission dialog. The host gives the routing step the failure `weather_location` at once, and the request ends with the question «Назови город или разреши геопозицию в настройках.» (`R.string.voice_weather_place`) as a `clarify`. The spoken city is a new turn, and its routing call holds the request and the question, so the city continues the request (Alpha 52, K2). With the permission granted, the voice mode uses the location as the typed chat does. The typed chat keeps the dialog and its 60 s wait.
- Each phrase gets one decision call beside its hand-off, to the source of «Голос» → «Кто понимает команды» (section "Decisions on the phone"):
  the model on the phone by default, or Jev, or the OpenAI Decisions model. A failed call gives no decisions, and the turn goes on.
- One copy of each model exists for the whole app (`SharedModel` in `voice/PhoneParts.kt`). GigaAM takes 280 to 550 MB.
  The models load when the voice mode opens and go when the voice mode and the listening in the app are both off.
- The mode ends after 30 minutes with no phrase and no speech of Alphy.
- The log tag `AlphyVoice` holds numbers only: the load times, the times of each turn, and each stop with its cause.
- The Silero voice is licensed for non-commercial use only («Лицензии» shows the license). Its speaker follows «Голос ассистента» (section "The Silero voice").

«Слушать «Альфи» на экране чата» (on by default, shown only with the engine on the phone) listens for the name while the chat is on the screen,
the app is in the foreground, the microphone permission is granted, and the voice mode and the voice input are closed. The mark «Слушаю «Альфи»» shows while it listens, in its own row above the content of the chat, so no card covers it.
The name with a question opens the voice mode with that question as its first turn. No listening runs with the app in the background.

Data of the engine on the phone: no microphone audio leaves the phone. The text of each phrase goes to the chat model of the account, as a typed request does.
With «Кто понимает команды» «Jev · облако» or «OpenAI · облако», it also goes to that service with the scene text of the stage. The Typesafe key has its own consent line. GPT-Live has no cost with this engine.

### Decisions on the phone

«Голос» → «Кто понимает команды» (Alpha 53, plain words since Alpha 54; one drop-down row, only with the engine on the phone) selects the one source of the decisions of each phrase:

- «Телефон · без интернета» (the default of each install, new or updated): the decision model in the APK answers alone, with no cloud decision call, with or without a network.
- «Jev · облако»: each phrase goes to Jev of Typesafe with the Typesafe key («Сервис ИИ» → «Решения по фразам: ключ Typesafe»).
- «OpenAI · облако»: each phrase goes to the OpenAI Decisions model with the OpenAI key of the account.

Rules of the choice (`ui/ShellViewModel.kt`, `voice/PhoneDecisions.kt`):

- One source answers all questions of a phrase. A failed cloud call gives no decisions: no other cloud and no phone model answers in its place.
- In a cloud mode the phone model is not loaded and not asked.
- A value whose key or account is missing is disabled in the menu with its reason («Jev · нужен ключ в «Сервис ИИ»», «OpenAI · нужен ключ в «Сервис ИИ»»).
  When the stored value becomes unavailable (for example the Typesafe key is deleted), the row shows «Телефон · без интернета» with the line «Jev недоступен: команды понимает телефон.»,
  and the voice mode uses the phone model. The stored value stays, so a saved key brings it back.
- The next start of the voice mode takes a change, as each other choice of «Голос»: the phone model loads at the start, and a source that changed during a talk
  would answer with no loaded model.
- GPT-Live does not use this setting: its decisions are the triggers of its own session on the server.

The phone model (`assets/decisions/`, `voice/LocalDecisions.kt`), version `d9r9-r9-a-lines-q4-2026-12-04`, round 9 of the training (Alpha 59; round 8 in Alpha 54 to 58):

- mmBERT-small as the base with a Laya head, 14 of the 22 encoder layers, an embedding table of 57,459 rows with the id map inside the graph.
- A per-class affine map of each question (vector scaling, fitted on calibration data) is folded into the graph. The graph uses the operators of round 5
  (`CumSum`, `Greater`, and `ReduceMax` in addition to those of round 3). ONNX Runtime Android 1.32.0 loads and runs it on the arm64 emulator (`LocalDecisionsTest.modelParity`).
- The graph of round 9 also has two blocks for the stored view and the choice between two options. The app does not use them: `model.json` does not
  name them, and the stored view and the option choice stay with the cloud.
- 4-bit weight blocks (`MatMulNBits`, `GatherBlockQuantized` of the ONNX domain `com.microsoft`).
- Files: `model.q4.onnx` 39.6 MB, `tokenizer.json` 17.5 MB (the unchanged tokenizer of mmBERT-small), and `model.json`.
- One row holds the blocks of all questions whose slots have values, then the words of the person, the short labels of the steps of a scene, and the hint.
  `model.json` gives the exact template and the longest lengths.
- The training phrases, their labels, and the reviews of the labels come from one teacher model (DeepSeek), with the vote shares as soft targets.
- The limits of `model.json`: `user_command` 0.6, `user_step` 0.80, `user_offer` 0.90, `user_view` (photos) 0.75.

The phone model answers the four questions of `model.json`: `user_command`, `user_step`, `user_offer`, and `user_view` (photos). With «На телефоне»:

- An answer at or over its limit acts. An answer under its limit is the choice `none` of its question, so no command acts.
  The phrase then goes on as a normal turn to the chat model. Its routing call is the slower path that can still press a step.
- A `go_to` command acts only when the `user_step` answer also acts and is not `none`. Else the command is `none`.
- A question that the phrase does not ask, or whose slots it does not have, gets no answer. `user_pick` (the choice between two offered options) is not in the model,
  so it gets no answer: the routing call of the chat model handles such a phrase.
- The model loads on its own worker when the engine starts and goes when the engine ends. Until it is ready, a phrase gets no decision, and its turn goes on.
- The proof of Alpha 52 (the states SHADOW, LOCAL, and CLOUD, the 300 compared answers, the switch «Решать на телефоне», and «Начать проверку заново») is removed.
  The app does not read its preferences file `alpha_local_decisions` (numbers only) and does not delete it.

The answers that act on the fresh test part of round 9 (`evidence/local-decisions/round9-report.md`; understood: acted and right of the items with that true answer;
wrong: harmful takes of all takes):

| Question | Limit | Round 9 understood | Round 8 understood | Round 9 wrong in 1,000 | Round 8 wrong in 1,000 |
| --- | --- | --- | --- | --- | --- |
| `user_command` | 0.6 | 212 of 296 (71.6%) | 58.4% | 7 of 408 (17.2) | 28.1 |
| `user_step` | 0.80 | 205 of 352 (58.2%) | 44.9% | 5 of 321 (15.6) | 8.4 |
| `user_offer` | 0.90 | 103 of 139 (74.1%) | 61.9% | 1 of 125 (8.0) | 26.8 |
| `user_view` (photos) | 0.75 | 75 of 88 (85.2%) | 89.8% | 8 of 802 (10.0) | 21.1 |

Round 8 is at its shipped limits (0.80, 0.90, 0.90, 0.75). These are test set numbers, not numbers of real use. By the fixed rule of the round, round 9 is not
better: the command, step, and offer questions miss their bars. The owner chose round 9 with the limits above. A correction that names a step, such as
«это второй а не первый …», acts at 0.6: the model gives `go_to` with that step (6 of the 7 harmful commands of the test part are of this family).
More step takes are wrong than with round 8.

- `model.json` beside the model holds all that can change: the row form, the heads, the values, the limit of each question, the graph names, and the file names.
  Its form is `tools/decisions/MODEL_JSON.md`. A new model with the same form needs no Kotlin change, only new files and their size and SHA-256 in `verifyModels`.
- The tokenizer (`voice/BpeTokenizer.kt`) reads `tokenizer.json` and gives the ids of the Python `tokenizers` library.
- «Голос» → «Проверка» → «Решения фраз» (last in the closed block, only with the engine on the phone): the source in use as «Команды понимает: телефон»
  (or «Jev», «OpenAI»: the source of the running voice mode, or the one that its next start takes), the median time of a phrase of that source in this run
  of the app, and last, in small muted text, «Версия модели: …» with the version of the phone model (Alpha 54). No other line shows an internal id.
- The log tag `AlphyVoice` gets one line for each phrase: `decisions source=… ms=… answers=…` (the source, the time, and the count of answers, or `-` for no decision).
  No text of the phrase.
- The licenses of mmBERT-small and of Laya are on the screen «Лицензии».

Limits:

- The 4-bit graph gives other numbers with other CPU kernels. On the arm64 emulator and on an Apple M4, ONNX Runtime uses the KleidiAI kernels, and the app equals
  the reference of `decide.py` within the tolerance of `LocalDecisionsTest`. Without KleidiAI, the numbers differ. Not checked on a phone.
- On the emulator: about 1.4 s to load, and a median of 9 ms for a phrase with its questions. Not measured on a phone.
- A stored «Jev» with a key that the app has not read yet at the start of the voice mode (the first seconds after the app opens) uses «На телефоне» for that run.
- The limit of each question in `model.json` must be at or over the line at which the bridge acts on that answer.

### Availability

- The voice mode exists only when the account provider is OpenAI, for both engines: the composer shows «Голосовой режим» only for an OpenAI account (`ui/Composer.kt`).
  GPT-Live also ends at its start with another provider. The listening for the name in the app also needs an OpenAI account.
  The engine on the phone has no check of its own: this is read from the code. The engine on the phone was checked only with an OpenAI account, and no test starts it with another provider.
- In the full chat, the send button of an empty composer becomes «Голосовой режим». With text in the field, the button sends the text as before.
- With an OpenAI account, a press of the assistant button opens the compact assistant with the voice view and starts the voice mode at once. With another provider, the sheet opens as before.
- The course composers have no voice mode.
- The start needs the microphone permission. The voice mode and the composer microphone never run at the same time.
- The voice screen is a stage above a low strip (`docs/superpowers/specs/2026-11-20-dialogue-stage-design.md`). The stage shows the app of the latest hand-off that made or changed an app, or a stage preview while Alphy makes a screen (section "Template screens and the stage preview"). Before the first app or preview, it shows the Alphy character.
- The stage shows a chat card only when the card waits for a tap, or when a finished answer has a generated image. On the card of a failed request, the stage shows the fixed text of its error group in place of the error text of the message (`stageError` in `ui/DialogueStage.kt`). Each text says what the person can say next. `docs/tool-integration.md` lists the groups.
- The large picture (plan "Ready plans", Stage A). A stage app or a stage preview whose main visual is a drawing (`DialogueSplit.drawing`) and that has no side part (`DialogueSplit.side`) has one column at each width (`DialogueColumns` in `tools/NativeToolUi.kt`):
  - The title is one line in `titleLarge` (`DialogueTitle`).
  - The picture card reaches 8 dp from the edges of the stage, or 16 dp at a stage width of 600 dp or more. The card reaches past the padding of its app column (12 dp), which stays around the other parts. The card has no inner padding. It takes the height that the title, the control, and the caption leave (`STAGE_PICTURE_TAG` marks it for the tests).
  - The floor of the picture is 0.6 of the smaller of the column width and the height that the stage leaves for the column (Stage A, F4). So a landscape tablet (1280 × 800 dp) does not scroll by rule.
  - The drawing box stands in the center of the card. The card, not the box, clips the drawing, so a shape past the box shows up to the edges of the card. A drawing of more than one surface keeps the clip of each box.
  - The stepper and the play row have their stage forms (section "The narration of a scene"). An inline choice is at most 440 dp wide, in the center, and keeps its check icon (F3).
  - A text with the emphasis `caption` is in `bodyLarge`, with room for 3 lines at a smallest width under 600 dp and for 2 lines at 600 dp or more, where it stands in the center (F2). The kit caps a caption at 110 characters. A caption that needs more takes one line above its room, and then the host cuts it.
    Under the large picture, a caption keeps the room of those lines, also with a shorter text (stage A, join). So the picture keeps its height when the caption comes, and when a choice gives a caption of a different length. A short caption has empty lines under it.
  - A task screen (`kit/README.md`, section "Task templates") has a text with the emphasis `task` after its picture (`DialogueSplit.panel`). That text only marks the screen: the title of the screen stands above the picture, as on each other stage screen. On a compact width, the hint, the controls, and the button stand under the picture, and the row of a counter shares one row with the button after it (`DialogueSplit.joined`). Each part of a task is in its place from the first frame of its stream (kit `first`), so the stream keeps no room under the picture, no part moves, and the picture keeps its height up to the stored screen (fix round 1, R6).
    On a wide stage, the picture fills the left 3/5 of the stage under the title, and one panel at the right of the height of the picture holds the hint, the controls, and the button (`TaskColumns`). The caption in the panel stands at the start and keeps its room, so the controls keep their place when the feedback comes.
  - The answers of a task have equal widths. Two or three answers stand in one row when each label fits on one line in its share of the row, with a side padding of 8 dp (`ANSWER_ROW_PADDING`). Each other set of answers, and each set in the wide panel, stands one answer in each row.
  - On a wide stage, an inline choice whose options need more than 440 dp in one row takes up to the width of its column before it wraps (stage B, X3).
- Each stage app has the stage gutter of 8 dp, or 16 dp at a stage width of 600 dp or more, and its app column keeps its padding of 12 dp (Stage A, F1). So a title or a control has the same place in the large picture and in the other layouts. A stage item that is not an app column (a chat card, a plan card, the work card, a 3D scene and its title) has a side padding of 12 dp, so it stays where it was in Alpha 24 (`STAGE_ITEM_INSET`).
  Known limit: in the large picture, a side part that comes in the middle of a stream still moves the control up, because the picture gives up the height that the part takes. A scene of the kit has no card line since stage A, so a stream of a scene brings no side part.
- An app with a side part keeps its layout: at a smallest width of 600 dp or more, the side part stands at the right of the main visual and its controls. At that width, the stage keeps 276 dp for the padding, the kind label, the title, the first control, and the gaps around the canvas (`STAGE_TEXT_HEIGHT` in `ui/DialogueStage.kt`).
- The strip shows the status («Слушаю», «Alphy говорит», or «Alphy выполняет запрос»), the microphone state («Микрофон включён» or «Микрофон выключен»), and the current line of the speech of GPT-Live.
  The line has room for two lines (`SpeechLine` in `ui/DialogueStage.kt`, Alpha 54). A longer text shows from the first sentence start whose rest fits, so the newest sentence is in view.
  When the last sentence alone needs more than two lines, the line starts at a word with «…». The node keeps the whole text, and a screen reader skips it.
- The microphone button mutes the capture and sends `session.input_audio.mute`. ✕ ends the voice mode.

### Session and hand-offs

`voice/LiveVoiceSession.kt` opens one WebSocket to `wss://api.openai.com/v1/live/sessions` with `Authorization: Bearer <key>`.
The model is `gpt-live-1.1` (since 2026-12-02: a measure of 10 spoken requests on each model is in `evidence/views-voice/measure/`). The voice is the choice «Голос ассистента» in «Голос» (`VoiceSettings.liveVoice`, `LiveVoice`): «Женский» is `bossa` and the default, and «Мужской» is `flitz`. The next start of the mode takes the choice. In the instructions of the session and in each spoken text of the chat model, Alphy speaks of itself in the form of the chosen voice («я показала» or «я показал»). The audio is `audio/pcm` at 16,000 Hz, mono, in both directions.
The session omits `delegation`, so GPT-Live runs in client mode. GPT-Live sends `session.delegation.created`, and Alphy answers with `session.commentary.append`.

- The request of a delegation is the last user turn of the input transcript. Words that the user says while GPT-Live speaks stay in the request, unless the user pauses for more than 1 s (spec 5.5.2). Alphy submits it as a normal chat message, with web search allowed.
- When the reply is complete, Alphy sends the reply after the mark (section "Exact speech and host lines").
- A mini-app request first sends the host line `MINI_APP_STARTED` («Это появится на экране через несколько секунд.»). The ready mini-app sends its reply after the mark.
- A failed request sends the host line `FAILED` («Не получилось: ») and the error text of the message. That text comes from the code of the failure (`cloud/FailureText.kt`), never from its English message.
- A phone-action plan shows its plan card on the stage. Each end phase of the plan sends one more commentary: «Готово.», «Не получилось.», or «Действие отменено.».
- A spoken request that a picture or a model makes clearer can get the routing kind `screen`. The voice gets the answer after the mark at once (`LiveVoiceBridge.screenStarted`), and the screen comes later on the stage. This opener is one plain spoken sentence, the direct answer only, with no chain of reasons, and it names no part, no step, and no control (`ChatToolReply`), because the scene says the why (section "The narration of a scene", and section "The listener and the rules of telling"). When the person asked in words to see a thing and the fast path gives no screen, the voice gets the host line `FULL_WAIT` («Быстро не получилось. Экран соберётся заново, это займёт около минуты.»), and the full generation builds a new app. A screen that the person did not ask to see ends with no more call and no more line. The fast path of a new screen is the template call (section "Template screens and the stage preview") and the plan call. The plan call has the section "System" of `kit/prompt.md` as its instructions.
- With an app on the stage, the routing call gets the shown screen (its title, its app file when the line fits 8,000 characters, its controls, and the present value of each control) as untrusted data (`docs/tool-integration.md`), and it can answer with the kind `press`. A press runs the named control as a tap, and then the voice says the answer. A label that names no control gives «На экране нет такой кнопки.». A tap that does not run in 2 s gives «Нажать не получилось.».
  It can also answer with the kind `close` when the person asks in any words to close, remove, or hide the shown screen (Alpha 52, L1). The stage then shows no app, the chat keeps the card, and the voice says the text of the decision. The engine on the phone sends each turn to the routing call, so this kind is its only way to clear the stage. A question about the screen or a change of it is never `close`.
  A question about what the screen shows, or about a control or a value on it, gets the kind `answer` with a text from the shown screen. The routing call and the answer step never say that they cannot see the screen and never ask for a screenshot (`ChatToolReply.SHOWN_SCREEN_ANSWER`).
- The routing call of a spoken request also gets the last turns of the chat as untrusted turns before the shown screen and the request: the newest three request and reply pairs, at most 2,000 characters, and a long text keeps its start and its end. A text goes only when its message has clean provenance and no web sources. Each other text is a host note with none of its text. A reply that ended with an error, or a change or screen that gave no app, carries a host note that no new screen and no change came.
- A retry, a «да», or a short follow-up takes its meaning from these turns, and the decision brief states the whole request. A «да» to an offered phone action, automation, memory write, or app test is not a request for it. Earlier turns never authorize an operation that the latest request does not ask for. When a spoken request runs a web search, its grounded decision gets the same turns and the shown screen. The search query still comes from the latest request only.
- The answer step of a spoken request knows that screens exist in the talk. It never says that it cannot show or change a screen, and it claims no action as done. After a «да» to an offered phone action, automation, memory write, or app test, it says that nothing started and asks the person to say that request in full.
- A spoken change of the app on the stage runs the change by lines. The voice stays silent until the changed app is stored, and then it says the answer. A change that the kit cannot make becomes a new screen, which gets the plan of the old screen as untrusted data and sends only the plan call. The old app stays. When the new screen also fails, the voice says the waiting line, and the full generation builds a new app from the request, the brief, and the plan of the old screen.
  A take in a template change reply compiles the ready screen with no stored app and uses its start state.
  The host shows it as a new screen, keeps the old app, and sends no second model call.
- While a change of the app on the stage runs, the stage dims that app to alpha 0.45 (`CHANGING_ALPHA` in `ui/DialogueStage.kt`) and turns its controls off. Its drawing takes no touch, and its playback buttons are off (the `input` parameter of `NativeToolSurface`). A drawing session that stops during the dim keeps its last drawing and shows no error and no «Повторить». When the dim ends and the same revision still has the error, they show. Its frames and timers go on. The dim lasts while `ToolController.drafts` holds a draft of the stage app and the message of that draft is `generating` (`changing` in `ui/DialogueStage.kt`). The saved receipt of a change is not in that list. It applies to each change of the stage app by a request of the chat, spoken or typed.
- No frame of a change draws over the dimmed app, so the old scene and the parts of its change never mix. A frame of another operation, such as a new screen, still takes the place of the app.
- After a change, each new part of the stage app scrolls into view and gets an accent mark for 1 s (`NEW_PART_MS` in `ui/DialogueStage.kt`). The mark has the state description «Новое» (`stage_new_part`). A new part is a topmost node of the new UI that holds no node of the revision before. So a changed text is new, and a new row around an old part is not. The first revision of an app on the stage, and a UI that is new as a whole, mark nothing. The stage adds the mark through `LocalNodeMark` of `tools/NativeToolUi.kt`.
- The save of the change takes the newest state of the app: the kit computes the state of the changed plan again from that state, with no model call. A new revision from a different writer still stops the change.
- A chat that the voice layer covers shows its mini-app cards without their live app, so the stage app gets the one drawing slot. The cards run their apps again when the voice mode ends. When the stage app waits for the slot, the stage shows «Запустится, когда другое мини-приложение остановится.» above the app, or below a drawing that is not part of the app.
- When the full generation fails, the voice says the reason and a hint: «Экран не собран: сервис ИИ не ответил.», «Экран не собран: это не помещается на один экран.», or «Экран не собран: построить его не получилось.» (`FULL_NO_ANSWER`, `FULL_TOO_BIG`, `FULL_NOT_BUILT`), each followed by «Скажи всё одной фразой.» (`FULL_HINT`). The message keeps the failure code. When the voice mode ends during the full generation, the hand-off ends with no more line, and the request runs to its end.
- A build that falls back or fails writes a release log line with the tag `AlphyGeneration`. A line of the chat request has the operation, the decision kind, the step, the outcome or the fallback reason, the failure code, and the exception class. Where a build goes on to the loop, or where a typed change step falls back, the route writes a line with `kind=none` and the id of the app or the operation. A build that falls back and then fails has two lines. No line holds text of the person.
- A memory fact, an automation draft, or a course topic ends the voice mode with «Продолжите на экране».
- A hand-off request runs to its end, also after the voice mode ends. Its result stays in the chat.
- Text that the user types on the voice screen goes to Alphy. The reply goes to GPT-Live as quiet context (`session.thinking.append`).
  The thinking text is «Пользователь написал: », the typed text (at most 400 characters, `TYPED_MAX`), the mark, and the reply. The typed words come before the mark, so the voice says only the reply.

### Exact speech and host lines

The voice must say each text of Alphy as Alphy wrote it, with no control, offer, or inner word of its own. So each text of Alphy goes to GPT-Live after a mark, and the instructions tell GPT-Live to say the text after the mark word for word.

- The mark is `LiveProtocol.MARK` («Дословно: ») in `voice/LiveProtocol.kt`. Only the text of Alphy follows the mark.
- These appends hold the mark: the answer of a screen at its start, the reply of each other complete hand-off (an answer, a press, or a mini-app), the reply of a complete change, and the reply of a typed turn.
- A refinement choice and a press that did not run get a host line in place of the reply. A plan card gets the lines of its plan phases.
- `LiveProtocol.spoken` cuts the text at a sentence end, so that the mark and the text fit one append of at most 1,200 characters (`LiveVoiceBridge.MAX`).

Two lines of the instructions (`LiveProtocol.instructions`) come before these texts (next-step job, S1 and voice fix 1):

- The pace line, which starts with «Говори спокойно и чуть медленнее»: GPT-Live speaks calmly, a little slower than a normal talk, with short pauses, and explains the asked thing first.
- The topic line, which starts with «Говори только о теме разговора»: GPT-Live speaks only about the topic of the talk and the texts that it gets. It answers no noise, music, or unclear sound.

The instructions have five lines for these texts:

- The mark line, which starts with «Если в тексте есть метка «Дословно:»». GPT-Live says only the text after the mark, word for word and once. It adds no introduction, no words of its own, no repeat, no question, and no offer.
- The stop line after it, which starts with «После этого текста замолчи и жди». After that text, GPT-Live stops and waits. It does not explain or go on, also when the answer seems incomplete. It adds no ending, no farewell, and no advice to look at something elsewhere (voice fix 1: in a paid walk the voice added an advertisement of another product after a scene).
- The mark word line after the stop line, which starts with «Слово «Дословно» — служебная метка», tells GPT-Live never to say the mark word aloud or to start its own phrases with it.
- The channel line after it, which starts with «Никогда не говори как ведущий видео»: GPT-Live never speaks as the host of a video or a channel (no links in a description, no subscriptions, no advertisement), and it never names another product, service, or assistant.
- The line for a text with no mark, which starts with «Текст без метки скажи коротко на языке разговора». GPT-Live says that text briefly, in the language of the talk. It adds no button, action, offer, or question that the text does not have.

The instructions also set the language of the latest request and the form «ты». The routing call, the answer step, and the grounded decision of a spoken request also tell the chat model to address the person with «ты» and to speak of Alphy in the form of the chosen voice (`ChatToolReply.spokenAddress`), so the voice can say each text word for word. A typed request does not get this line. The wait phrase names no worker, no delegation, no request, and no mini-app.

A host line is a fixed line of the bridge that holds no text of Alphy. A host line goes with no mark, so GPT-Live can say it in the language of the talk. The host lines exist only in Russian.

- The constants of the companion object of `LiveVoiceBridge` (`ui/LiveVoiceBridge.kt`): `NOT_HEARD`, `BUSY`, `MINI_APP_STARTED`, `PRESS_MISSING`, `PRESS_FAILED`, `FULL_WAIT`, and `FULL_NO_ANSWER`, `FULL_TOO_BIG`, or `FULL_NOT_BUILT` with `FULL_HINT`.
- The approval lines: `PROPOSE`, `ASK`, `STARTED`, `CANCELLED`, `DONE`, and `NOT_DONE`.
- `NOT_HEARD` for a person turn that nothing answers (next-step job, voice fix 3): when a turn ends by its gap and gets no output and no hand-off in 8 s (`LiveTiming.unansweredMs`), the session calls `LiveVoiceBridge.unanswered` once, which sends `NOT_HEARD` as thinking, unless a command of the host answered the turn. A turn that GPT-Live hands over before its gap ends starts no timer.
- `FAILED` and the error text of the message.
- `ALREADY_SHOWN` (stage 7b, R2): the line of a spoken change whose template change call replies `same()`, by the language of the screen. A Russian screen gets «На экране это уже есть.», and each other screen gets «This is already on the screen.». This line is the only host line in two languages.
- The line of a card that waits for a tap, from `LiveVoiceBridge.onScreenLine(context, phase, refinement)`. It takes the label of the button from the resources:

| Case | Line |
| --- | --- |
| A refinement choice | «Выбери на экране, что изменить.» |
| `NEEDS_PERMISSION` | «Нажми «%s» на экране.» with `agent_permission_allow` («Запросить доступ») |
| `WAITING_FOR_CAMERA` | «Нажми «%s» на экране.» with `agent_continue_camera` («Продолжить к камере») |
| `NEEDS_SELECTION` | «Выбери вариант на экране.» |
| `REVIEW` | «Подтверди на экране: нажми «%s».» with `agent_execute` («Выполнить») |
| Each other phase, or no plan | «Подробности на экране.» |

When a turn of the approval window cannot decide the plan, the bridge gives `onScreenLine` the plan phase only while the agent is not busy. So a busy plan in `REVIEW` gets «Подробности на экране.», because the card turns its execute button off while the agent is busy.

### The listener and the rules of telling

The choice «Кто слушает» in «Голос» (`VoiceSettings.listener`, `voice.Listener`) has four values: «Ребёнок 4–6 лет» (`child4`), «Ребёнок 7–10 лет» (`child7`, the default), «Подросток» (`teen`), and «Взрослый» (`adult`). It is one drop-down row with the label and the value (`MenuChoice` in `ui/SettingsPane.kt`, Alpha 51, R5): a screen reader hears the label, the role of a drop-down list, and the value as its state. It is the owner's decision of 2026-12-02 (`docs/superpowers/plans/2026-12-02-telling.md`).

The rules of telling are one shared text in `kit/prompt.md`, section "Telling", with a part for each listener in section "Telling listeners". `kit/build.js` writes them to `prompt.json` as `telling` and `templateTelling` (`AppFilePrompt.telling` and `AppFilePrompt.templateTelling`). The rules say:

- The direct answer comes first, in one plain sentence, with no hook and no withheld answer.
- Then the why comes, one thought in each sentence and each link of the reasoning aloud, with no jumped step, up to the thing that the question asks about.
- No statement is false to make a line simpler, and no opening or ending repeats from answer to answer.
- The part of the listener sets the words, the terms, and the picture: a child gets one picture from its own life that comes back in later steps, and an adult gets the real terms, each with one plain explanation. In the direct answer, a child gets no term and no word of science, and an older listener gets a term only with its plain meaning in the same sentence.

These sources get the text of the chosen listener:

- The session start of the voice mode (`LiveVoiceHost.telling`, `LiveProtocol.instructions`): the last block of the instructions. A change of the choice applies at the next start of the mode.
- The routing step, the grounded decision, and the answer step of a spoken request (`CloudRequest.telling`). A typed request gets none.
- The template call of a new screen and of a change: `templateTelling` stands under the request after the level of drawing, with the walk of the listener (`kit/src/form-base.js` `WALKS`).
- The idea call of the next step (`NextIdeas.request`).

The walk of a listener is at most 8 steps of 90 characters for `child4`, 7 of 110 for `child7`, 6 of 125 for `teen`, and 6 of 140 for `adult`. The kit never cuts a narration line. A new screen past its walk gets the faults of the walk, and its one repair call asks for a shorter line that keeps the link. After the repair, the screen keeps each line whole (`template_outcome:partial1`). A narration that arrives after the early head of a scene is on the stage gets no repair, so it keeps a long line whole. The routing text of a screen is the direct answer only, and the narration of the screen owns the why (way A of the plan).

The early template call of a spoken request starts before the routing reply, so its walk can name another cause than the answer that the voice says. Alpha 46 tried a walk call that got the answer, and removed it. The host stopped the first call at the head of the walk, and the stop closed its HTTP connection, so the routing call of the next request opened a new connection (3 of 3 cases after a stopped call, 0 of 3 after a whole call, `evidence/alpha-46`). In 24 cases of two runs one after the other (not interleaved), the routing answer came 0.46 s later and the full screen 0.68 s later (median of the paired differences), with 76 requests against 52. The new connection is the likely cause of the later routing answer, but 7 timed cases do not show its size. Neither path had a walk with another cause in 24 cases.

### A barge-in

The session stops the voice of Alphy when the person speaks over it (`voice/BargeInDetector.kt`, `voice/LiveVoiceSession.kt`).

- The detector fires after 200 ms of microphone blocks over its limit. The limit is three times the quietest recent level, at least 0.004. While the speaker plays, the limit is also at least twice the echo level.
- Only a block over the noise limit and with no speech teaches the echo level. A quiet block between two words of a reply holds no echo, so it does not lower the echo level (Alpha 46, V2). Before Alpha 46, a pause in a reply lowered the echo level, and a loud word of the reply after the pause fired. On the envelope of a recorded reply, the old rule fired 5 times, and the new rule fires none.
- A fire pauses the speaker and holds the rest of the reply (Alpha 46, V1). The audio that GPT-Live sends during the hold waits in the buffer of the speaker.
- The first input transcript piece of the person confirms the fire. Then the session drops the held audio and each audio piece until the next reply, as before Alpha 46.
- With no input transcript 1,500 ms after the end of the sound (`LiveTiming.confirmMs`), or 8,000 ms after the fire (`LiveTiming.holdMaxMs`), the speaker plays the held rest of the reply. The echo level goes up to the level of the sound that fired, so the same sound does not fire again.
- The speaker stops at the fire, so a real barge-in stops the voice 200 ms after the start of the speech, as before Alpha 46.
- Each fire writes one line to the log of the phone with the tag `AlphyVoice`: the level of the sound, the limit, the echo level, the time of the hold, confirmed or played again, the held audio in ms, and the counts of fires and confirms of the session. The line holds no audio and no text. Read it with `adb logcat -s AlphyVoice`.

The hold has these limits:

- An input transcript that comes after the rest of the reply played again does not stop that reply. In 362 turns of the paid records, the first input piece came at most 1.2 s after the end of the sound (95% in 0.98 s).
- A sound that is no speech pauses the voice for about 1.5 s.

### A touch on the stage

The sound of a tap in the microphone must not stop the voice of Alphy as speech. So a touch on the stage closes the touch gate of the session for a short time. While the gate is closed, no microphone sound leaves the phone.

- The stage reports each touch (`reportTouches` in `ui/DialogueStage.kt`). The report goes through `LiveVoiceBridge.stageTouch` to `LiveVoiceSession.touch(down)`.
- A touch is down while any pointer is down. A cancel ends it, and so does the end of the stage. The report watches the first pass of each event and takes no event, so each control, scroll, and drawing keeps its input.
- While the gate is closed, GPT-Live and the barge-in detector get zero samples in place of each microphone block. The stream keeps its cadence. The mute state stays, and no mute event goes out.
- The gate closes at the down. While the touch stays down, the gate opens 1,000 ms after the down (`TOUCH_HOLD_MS` in `voice/LiveVoiceSession.kt`). So the person can speak while a finger moves a slider, and a lost end opens the gate too.
- The end of the touch closes the gate for 300 ms (`TOUCH_TAIL_MS`), because a tap also makes a sound at its end.
- The zero blocks do not teach the barge-in detector the echo level. So the echo of Alphy after a touch does not count as speech.
- Only a touch on the stage counts. A touch on the strip closes nothing, and a press by voice is no touch.

The gate has these limits:

- Each down closes the gate again and starts a new limit of 1,000 ms. So fast taps, each less than 300 ms after the end of the tap before, keep the gate closed for the whole series. GPT-Live hears no speech in that time.
- The stage reports one touch while any pointer is down. A tap of a second finger during a touch that stays down longer than 1,000 ms does not close the gate, so its sound reaches GPT-Live.

### A sound of a screen

A screen of the content base can play a sound entry from a sound button (`kit/README.md`, sections "The template show" and "The template set"). In the live test of job C2 (`.superpowers/sdd/2026-11-29-content-base/job-c2-report.md`), each sound that played while Alphy spoke stopped the voice through the barge-in check, and GPT-Live answered none.

- A tap and a spoken press of the button go through the same path (`MiniAppContent` in `tools/ToolUi.kt`), and `tools/ContentSound.kt` plays the file of the entry from the index. One sound plays at a time.
- Before the sound starts, the stage gives its length to `ShellViewModel.liveSound`, which calls `LiveVoiceBridge.stageSound` and `LiveVoiceSession.sound(ms)`. Until 300 ms (`TOUCH_TAIL_MS`) after the planned end, GPT-Live and the barge-in detector get zero samples, as for a touch. A new sound keeps the later end, and so does the end of a touch on the stage while the sound plays.
- In a voice talk the player uses the usage of the voice (`USAGE_VOICE_COMMUNICATION`), so the sound and Alphy have one volume and one route. It asks for no audio focus, because a loss of focus ends the talk. Outside a talk it uses the media usage.
- Limit: a sound that the person stops early keeps the gate closed until its planned end. GPT-Live hears no speech in that time.

### The narration of a scene

A template file can hold narration lines (`kit/README.md`, section "Template files"): `say` for a scene with one sentence, or `say1` to `sayN` for the steps of a steps control.
The host turns on the controls of a new scene when its narration starts, and saves the narration later (`docs/tool-integration.md`). The voice speaks it as follows (`ui/LiveVoiceBridge.kt`, `ui/StageNarrator.kt`):

- A new scene with `say` sends `MARK + say` as thinking (`session.thinking.append`) when the narration is saved. A change, or a scene that opens again, says nothing.
- A change that turns a scene with no steps into a steps scene walks from step 1, as a new steps scene does, when the list of tools holds the changed revision. It sends no `say` line (C4 of plan "one scene").
- A new steps scene shows its answer step during the opener. Then the narrator walks the steps: it sends the sentence of step 1 after the mark, and at most one sentence waits at the voice.
- The narrator arms when the output transcript starts the waiting sentence. A piece that goes another way before the end of the sentence disarms it. So the opener, own words of the voice, and a repeat of a sentence move no step.
- The transcript leads the audio, and a reply ends by its audio, so a reply end can fall inside a sentence. An armed sentence stays armed across a reply end and the next reply start. After a reply boundary, a piece that does not go on with the armed words is tried alone, so older words block no later arm. The skip of the session uses the same rule. A started skip ends at a reply end only after its whole sentence came, or when a barge-in cut the reply. Only such a cut reply end, or a reply end at a sentence end, counts for a pending skip.
- The sync rule (`LiveVoiceSession.onsetAfter`): the target is the first voiced chunk after the arm with 200 ms of quiet before it, silent audio or a gap in arrival (`ONSET_QUIET_MS`). With no such chunk in 1.5 s (`ONSET_WAIT_MS`), the target is the frame received 0.45 s after the arm (`ONSET_FALLBACK_MS`). When the speaker plays the target (`LiveAudio.playedFrames`), the narrator presses the step and sends the next sentence.
- A step with no sentence is pressed at the next reply end, and its step text goes to the voice in place of the sentence. The caption of a walk is the sentence of its step (stage A, K1). So a walk with no narration has an empty caption, and it walks with no text to the voice.
  The step text (`stepText` in `ui/LiveVoiceBridge.kt`) is the texts after the title of the last card that is not the picture card. A scene with no such card gives its caption, the text with the emphasis `caption` (Stage A, F5). A bound text gives its value in the state of the app.
- Speech, a tap on the stage, a new hand-off, and the end of the mode stop the walk. The sentence that plays ends. A press of the walk that still runs is canceled, so the stage never runs it after the stop. The waiting sentence gets a skip (`LiveVoiceSession.skip`):
  - From the first transcript piece that starts the sentence, the session drops its transcript. From its next voiced start, the session holds its audio.
  - When the whole sentence came, the held audio is dropped, and so is the audio until a new text comes. The new text goes to the host, and its audio plays from the next voiced start.
  - When the transcript goes another way before the end of the sentence, the skip ends. The dropped text goes to the host, and the held audio plays.
  - A skip acts once and sends no event. A later send of the same sentence clears a skip that has not started, and so does the end of the first reply after the reply that was open at the skip.
- A tap on a step while the voice does not speak sends `MARK +` the sentence of that step as thinking, also during a walk. The sentence comes from the stored file of the present revision. A tap while the voice speaks, and a tap on a slider or a choice, send nothing. The touch gate holds only the microphone, so it does not hold this text.
- «Дальше» is a routing press of the next step. The host presses it, and the voice says the sentence of that step, not the routing text.
- A scene that the voice walks opens on step 1, because a stored scene holds its answer, the last step (Alpha 51, F6, and Alpha 52, K3). A preview frame of the stage starts a steps control at step 1 (`controlStart` in `kit/templates/scene.js`, and `kit/templates/items.js`). A new scene on the stage stays hidden (`LiveVoiceBridge.opening`) until the bridge pressed step 1, so its first visible frame holds step 1. The sync of the first sentence then presses nothing.
- The steps choice of each stepped template, outside a play row, is a control of the shown screen (`ShownScreen.of`). So the items template walks as the other steps scenes: step 1 at the start, and «Назад», «Дальше», and «Перейди к шагу N» move the step (Alpha 51, R1).
- While a steps scene is before its last step, the shown screen lists the host control «Продолжить по шагам» (`stage_continue_steps`). «Продолжай» presses it: the voice says the sentence of the next step, and the walk goes on from there to the last step.
- Between two sentences of a walk, the strip keeps the status «Alphy говорит», and a reply end opens no approval window.
- A walk never moves a step with no sound (Alpha 52, L4). A sentence or a step text that the voice cannot say (`VoiceEngine.sayable`, such as an English sentence for the Silero voice) ends the walk at the present step. A new scene then stays on step 1, «Продолжай» moves nothing, and «Дальше», «Назад», or a tap moves the step.
- A diagram (`control = parts(…)`, `kit/README.md`) walks the parts of a ready object of the library, or the parts of a thing with no ready object at the points that the model gives (stage 7b, R3). The model gives the part names for a thing with no ready object and, in a language other than Russian and English, for a ready object too, so the name chip, the stepper, and the routing press use the names in the language of the talk. A diagram walks as a steps scene: each part is a step, `say1` to `sayN` are its sentences, and the caption is the sentence of the part of the step. A diagram has up to 8 parts, so the classifier steps go to 8 (`LiveProtocol.MAX_STEPS`). «Покажи четвёртую часть» is `go_to` 4, or a routing press of that part.
- On the stage, a stepper shows one dot for each step between its two buttons, with no label line and no count text (`NativeStepper`, Stage A, AH4). The row of dots is at most 440 dp wide, in the center. The accessible name of the row is the label of the stepper, and its state is the count, such as «1 из 7». The dot of the present step is larger and has the primary color. The buttons keep their names, such as «Далее: Часть».
- A play scene (`play = play(…)`) moves by itself from its first state. The shown screen holds `motion`: `{"state": "running" or "stopped", "speed": <the text of the chosen speed>}`, read from the icon of the play button and the inline choice of speeds (`ShownScreen.of`). The choice of a scene and its steps control are inline choices too (stage A, J3). So `ShownScreen.of` reads the speed only from the inline choice in the row of the play button (`isPlayRow` in `tools/NativeToolUi.kt`), and the step only from a choice outside that row (stage A, J2). The routing instructions (`ChatToolReply.shownScreenInstructions`) map the spoken commands to presses:
  - «Быстрее» and «Медленнее» press the speed after or before the present speed («Движение: Быстро»).
  - «Стоп» presses the pause button («Пауза»).
  - «Дальше», «Продолжай», or «Ещё раз» on a play scene with no control presses the play button («Пуск»), so the motion runs again after «Стоп» (block 2 plan, C6). On a scene with steps and play, «Дальше» moves the step, as in Alpha 20, and the motion runs on (M7).
  - The play row shows beside each control (stage A, K4). Beside a steps, parts, slider, or choice control, the shown screen has `motion`, and «Стоп» or «Быстрее» press the pause or the speed (`LiveRoutingProbeTest` case `stopBesideSteps`). From stage 7 (fix list 2, H4) to stage A, the play row showed only in a scene with no control line.
  - In the large picture, the play row lies over the bottom-left corner of the picture, 12 dp from its edges (Stage A, AH5). The host finds the row by its form (`playRow` in `tools/NativeToolUi.kt`): a row of a `tonalIcon` button and a child of the variant `inline`, alone in the main part or the last child of a column whose other children are texts. The row drops its label text («Движение»). The inline choice of speeds becomes one chip that shows the present speed. The pause button and the chip have the surface color, because the tonal color is the tint of the picture card. A tap on the chip selects the next speed, from the last speed back to the first. The accessible name of the chip is the label of the choice, and its state is the present speed. The values and the actions of the choice do not change, so `ShownScreen.of` and the spoken presses stay as they are.
- A spoken press of a step (the narrator, the classifier, the routing, and the follow call) waits for the ready stage and tries again until the step shows, for at most 4 s (`LiveVoiceBridge.press`). A toggle runs one time. Before fix list 2, the walk lost a step when the press came while the controller was busy (`AlphyPress` warnings, 8 of 10 heart walks under the load of two emulators).
  - Known limit: a spoken command during the narration of a scene goes to the routing call after the end of the phrase, as each other request does. A press of a speed or of the pause changes no step and gets no sentence of the narrator.
- The bridge keeps the last three actions on the stage app for the shown screen, each with its source: `tap` (the person), `voice` (a routing press or «Дальше»), or `narrator` (a press of the walk). Taps on one control less than 1 s apart are one action with the last value. A new app on the stage starts with no action.

### The feedback of a task

The feedback of a task is its caption (plan "Ready plans", stage B, B4). The bridge watches the stage app (`LiveVoiceBridge.observe`), and `taskCaption` reads the caption of a screen with a text of the emphasis `task`:

- A commit of the state at the same revision that changes the caption is the feedback of a press. A new revision, a saved narration, and a new app change no state version, so they say nothing.
- The who of the commit is the who of its input change, else of the oldest own press of a button, which changes no input, else a tap.
- A spoken press (`LiveVoiceBridge.answerPress`) gives the new caption as the answer of its hand-off. It waits for the commit in the list of tools for at most 1.5 s (`FEEDBACK_WAIT_MS`). A press that does not change the caption gives the routing text, as before.
- A tap, or a press of the follow call, sends `MARK + caption` as thinking. A press of a walk says nothing more, because the narrator says that sentence.
- A feedback that comes while the voice speaks waits for the end of the speech. The bridge keeps only the newest one, and sends it when the voice stops if the stage app still shows that caption (`LiveVoiceBridge.sayHeldFeedback`).
- Only a task gives this feedback. A tap on the choice of a scene still says nothing (`StageTapRehearsalTest`).
- The caption of `predict` changes when its run ends, not at the press that starts the run (B3). A kit scene writes no state for a step of its motion, but the step that ends a run writes the state (`ArtifactCoordinator`), so the end of the run is a commit with the new caption. A spoken press of the run changes no caption, so the voice answers with the routing text at once, and the verdict comes as `MARK + caption` at the end of the run.

### Voice-only turns and the follow call

A turn that the voice answers alone, with no hand-off, gets a follow call (plan "one scene", decisions 18 to 20, `ui/LiveVoiceBridge.kt`, `ShellViewModel.followTurn`):

- The first reply of a person turn with no hand-off and no host text after the turn start makes a spoken pair: a user message with the words of the person and an assistant message with the words of the voice. Both have `Message.spoken`, status `complete`, and provenance `CLEAN`. The chat card shows «Сказано голосом» (`chat_spoken_label`).
- The voice can begin its reply before the last caption piece of the person comes. A piece that starts at most 1,000 ms after the end of the piece before it (`SPEECH_RUN_GAP_MS`, the speech run of the hand-off rules) goes on with the same turn: the session calls no `inputStarted`, and the user message of the pair gets the whole words.
- The pair persists at each reply end and at the start of the next turn. A hand-off in the same turn drops the pair, so the chat keeps one user message, the one of the hand-off. With no open chat, the pair makes a new chat, and a dropped pair takes that chat away again.
- The follow call starts once for the turn: at the first sentence end of the voice, 2,500 ms after the voice began its reply (`FOLLOW_START_MS`), or at the reply end, the earliest of the three (block 2 plan, V2). While the end of the phrase can still find a spoken command (section "The classifier"), the call waits for that end. The call starts after some voice words, not at the reply start, so it sees whether the voice gave the answer. In Alpha 20, one long sentence delayed a scene to 19 s after the speech. The follow instructions count words that begin the answer as the answer, also when they stop in the middle of a sentence.
- The call is one forced tool call `submit_follow_decision` with stage `DECISION` and one retry on a network failure (`docs/tool-integration.md`). Its input is the system text `ChatToolReply.followInstructions`, the spoken context, the shown screen, the words of the person, and the words of the voice so far.
- A new turn, a hand-off, a spoken command, and the end of the mode cancel the call that still runs, and also the screen build of a follow call. A failed call changes nothing and writes a log line with the tag `AlphyFollow` and the failure code only.
- The kinds:
  - `none`: nothing changes.
  - `screen`: the brief goes to the template call with no routing call (`QueuedRequest.follow`). The new scene is the card of the assistant message of the pair. It gets no commentary. When `answered` is true, the scene says nothing and does not walk. When `answered` is false (the voice only said a waiting line), the scene speaks as a new scene of a hand-off: it walks, or it says its one sentence (C5).
  - `mark` and `press`: the host presses the named control of the stage app with who `voice` and says nothing. A target that names no control gives `none`. The follow call and the press read the same list of controls, with «Продолжить по шагам». A press of that control walks the rest of the steps as the routing press does: the sentence of the next step goes out as thinking.
  - `clear`: only when the person asks to close or remove the shown screen. The stage shows no app, and the chat keeps the card. An answer on another subject is `none` and keeps the shown screen (Alpha 52, K1).
- After a classifier move in the same turn (K4 or K6), `screen` and `clear` do nothing (K7).
- The views of the turn (views plan O8): the follow call gets the views of the turn as the routing call does: the search of the words with the title of the stage, and the ready views of the offer that waits or that the turn passed (`ChatToolReply.followViewInstructions`). With listed views, `screen` can name a listed `view`, which opens with no screen call. The follow call decides no offer. The answer of the voice then gets its next step (section "The next step after an answer, and the fast open").
- A command turn of the classifier (K3) saves the words of the person and the sentence of the voice as a normal pair, with no `spoken` flag, as a routing press does.
- Each follow decision writes the trace phase `follow` with the kind as its detail.

### The classifier

The voice session runs the GPT-Live Decisions classifier beside the voice (plan "one scene", part K, design 9.5, `voice/LiveProtocol.kt`, `ui/LiveVoiceBridge.kt`):

- `session.start` holds `session.triggers` (`LiveProtocol.triggers()`): one trigger on `session.input_transcript.delta` with the questions `user_command` (`next`, `continue`, `back`, `repeat`, `go_to`, `none`), `user_step`, and `user_view` (`photos`, `none`: the early photo grant, see the photo card in `cloud-integration.md`), and one on `session.output_transcript.delta` with `spoken_step`. The step choices are `1` to `8` (`LiveProtocol.MAX_STEPS`, the largest step count of the kit: the 8 parts of a diagram) and `none`. A kit test fails when `MAX_STEPS` and the larger of `BUDGET.options` and `BUDGET.parts` of the kit differ (V4).
- The question `user_command` names the Russian words of `next` (дальше, следующий) and of `continue` (продолжай, продолжи). The wording check of block 2 plan, V1, sent 36 text calls of the Decisions API: the first wording gave «Продолжай» `next` at 0.38, and this wording gave each of 9 phrases right two times, «Продолжай» `continue` at 1.00 and «Дальше» `next` at 0.95 (`evidence/one-scene/continue-check/`). Text calls are no native trigger: the live `uxSteps` run decides.
- The wording check of the views job (parts 1 and 5) sent 16 text calls with `user_view` and 4 with no `user_view`. `user_view` answered each of 16 right: «Покажи вомбата» and «Как выглядит гепард?» `photos` at 0.98 to 1.00, and «Дальше», «Назад», «Повтори», «Да, давай», «Почему небо голубое?», and «Нарисуй схему сердца» `none`. The answers of `user_command` were the same with and with no `user_view`. With no offer: «Дальше» `next` 0.71, «Повтори» `repeat` 0.88, «Назад» `back` 0.51 (under `COMMAND_MIN`). With the value `accept`: «Да, давай» `accept` 0.84, «Повтори» `repeat` 0.64, but «Дальше» `none` 0.47 and «Назад» `none` 0.53. This known fault of the M2 wording is older than the views job: such a turn goes to the routing step. Two tries of one more sentence in the text of `accept` did not fix «Дальше» (none at 0.76, then at 0.51). The second try gave «Назад» `back` at 0.98, so the text stays as before. In the live talk of the views job, «Дальше» came as `next` at 0.76 with `accept` in the trigger.
- Each caption piece keeps its `event_id`. A `decision.event` with `decision.completed` names its piece in `source_event_id`. The confidence of an answer is the probability of the chosen value. An answer with no `choice` (a refusal) is skipped, and the other answers of the event stay.
- The scene text (K2): when a steps scene comes on the stage or changes, and its narration is saved, the host sends one `decision.item.create` with «На экране сцена «title». Шаги сцены:» and one line for each step with its number, its label, and its sentence. It holds no line about the present step. Another scene, or no steps scene, deletes the old item first (`decision.item.delete`). With no steps scene, the host ignores each answer.
- A spoken command (K3). The end of a phrase is the hand-off of the turn, or 1000 ms with no new caption piece of the person (`PHRASE_END_MS`). The answer of the newest piece of the turn counts. At a hand-off, the host waits at most 300 ms for that answer (`HAND_OFF_WAIT_MS`).
  - A hand-off stops the 1000 ms timer, so each hand-off gets exactly one answer: a commentary, or the empty append.
  - The session ends a turn after 1200 ms, so a caption piece after the end of a phrase starts a new person turn in the bridge.
  - A command counts at a confidence of at least 0.6 (`COMMAND_MIN`). The live check of stage 5 gave «Дальше» as `next` at 0.61 to 0.83, and no last piece of another phrase gave a command above 0.3. For `go_to`, `user_step` needs a step of the scene at a confidence of at least 0.6 (`GO_TO_STEP_MIN`).
  - Then no routing call runs. The host moves the step (`next` +1, `back` -1, `repeat` the same, `go_to` the named step) with who `voice`, and the voice says the sentence of that step: as the answer of the hand-off, or as thinking with no hand-off. `back` at step 1 says «Это первый шаг.» (`FIRST_STEP`).
  - `continue` walks the rest of the steps as the routing press of «Продолжить по шагам» does, with no routing call. The sentence of the next step is the answer of the hand-off, or thinking with no hand-off, and the chat keeps the words of the person with that sentence.
  - Implementation choice: `next` and `continue` at the last step, and `go_to` with no valid step, go to the routing call, as before.
  - A hand-off that comes after the host acted on its turn gets an empty `session.thinking.append` with its id and no routing call.
- A question about a step (K4): at the end of a phrase with `user_command` `none` and a `user_step` of at least 0.8 (`QUESTION_MIN`) that is not the present step, the host moves the picture to that step and says nothing. The turn goes on.
- The second signal of a walk (K5): while the narrator waits for the voice to start its sentence, an output answer that names the step of that sentence at a confidence of at least 0.5 (`WALK_MIN`) counts as the start. The exact match and this signal act once together. Each other step answer during a walk is ignored.
- A free answer (K6): outside a walk, in a turn where the host sent no text, an output answer that names another step at a confidence of at least 0.6 (`FREE_MIN`) moves the picture there, also back. `FREE_ANSWER_MOVES` turns this rule off.
- Absence and failure (K8): an error or a close before `session.started` after a start with triggers starts the session once more with no triggers. The classifier stays off for the app run only when that start reaches `session.started`. When it fails too, the mode ends as in Alpha 19, and the next start sends the triggers again. A refused upgrade with an HTTP status ends the mode as before. An `error` event for a scene item or a decision (its `client_event_id`, or a code or parameter that names a decision or a trigger) turns the classifier off for the session, and the mode stays on. With the classifier off, the app behaves as Alpha 19.
- The bridge records the cause of each voice and narrator move (`SceneAction.cause`: `exact`, `classifier`, `command`, or `question`). A narrator press that is no sync fire (a step with no sentence, also in the rest walk) has no cause. The line of the shown screen does not hold it. The dialogue recorder of the tests writes it as `step_cause`, and it writes each classifier answer as `classifier` (K9).

### The next step after an answer, and the fast open

The next-step job of 2026-12-02 (`docs/superpowers/specs/2026-12-02-next-step-design.md`; `next/`, `cloud/NextIdeas.kt`, `cloud/NextStepDecider.kt`, `ui/LiveVoiceBridge.kt`, `ui/ShellViewModel.kt`). The voice only says the given sentence, the idea call writes each sentence and does not know what Alphy has ready, the decision model picks from the short list and does not see which candidate is ready, and the app holds the profile and the short list but no offer sentence:

- The routing step and the follow call decide no offer: their schemas have no keys `offer` and `offer_text`, and the routing text never offers or hints at a next thing (R1).
- The profile (`next/InterestProfile.kt`, the private database `alpha-interests.db`) keeps an event for each own question, each option of a said offer and its result (taken, refused, no answer, or lost for the other option of two), each view with its time on the stage, and each spoken action. Each event keeps its text and its EmbeddingGemma vector. `next/Interests.kt` gives the interest of a text by its closeness to the events, the strongest interests, the refused topics, the views of the last 7 days, and the rhythm of the last results. The page «Интересы» of the settings shows the profile and deletes it.
- The idea call (`NextIdeas`, one text call of the first chat model of OpenAI on the fast service tier) starts when the turn of the person ends: at the hand-off, or at the start of a voice-only reply (fix list 1). So it runs beside the routing step or the voice. It gets the earlier spoken turns, the words of the person, the topic on the stage, the interest lines (the strongest interests and the refused topics), and the plain lines of at most two entries that the search finds for the strongest interests, as topics that the person may like, with no mark that they are ready (C3). It gets no answer text: the instructions say that the answer gives the usual short answer and that no idea says it again. It writes 1 to 3 ideas in all: a topic, a sentence of at most 90 characters, and a request. A liked topic is only a hint at the taste of the person: the call uses one only when it follows from the talk in one step. Each sentence is a hint, a statement and seldom a question. The app refuses a sentence with «да или нет», «скажи», or «выбери», and a question after an offer that was a question (F1). An idea gets its ready entry (`NextCandidates.bind`) only when the cosine of its sentence and request and the line of the entry is 0.85 or more (`NextCandidates.ENTRY_MIN`, fix list 4). The entry is the entry of its liked topic, else the nearest of the first 3 views that the search finds for its topic and request (`NextCandidates.NEAR_VIEWS`, Alpha 46, C). Before Alpha 46 a view also needed its name in the words of the idea. On the shipped base with 35 ideas that a view shows, 15 near misses, and 10 ideas with no view (`next/NextBindCheckTest`), the name rule bound 27 of 35, and the nearest view binds 32 of 35 (11 of the ideas come from the paid idea checks: 5 of 11 before, 10 of 11 after). With 24 near misses (9 more, written after the change) a bind takes 178 ms median and 383 ms at most on the emulator. No near miss, no idea with no view, and no idea with a wrong entry binds in either rule. The highest cosine of a near miss was 0.836. Else, and with no embedding model, the idea has no entry, and a yes sends its request. On 150 pairs of the ideas of the paid check and their nearest views, labeled by hand, each wrong pair was 0.836 or less (the orbit idea and the Moon scene 0.835, tides and the Moon scene 0.777), and 12 right pairs were 0.86 or more. The limit also drops right-looking pairs under it (a galaxy idea 0.841, two leaf ideas 0.835 and 0.827), and its margin over the highest wrong pair is 0.014 on this one sample (`evidence/next-step/closeness`).
- The short list (`next/NextCandidates.kt`) holds at most 5 ideas. An idea with no entry stays on a stage with no stored view. It never holds the view on the stage, a topic or an entry of an offer of this talk, or a view of the last 7 days (C2). Each candidate gets a neutral id (`c1` to `c5`) in an order that does not depend on its source.
- When the answer is visible, the decision call (`NextStepDecider`, one direct call of the Decisions API on the transport of `ViewDecider`) gets the last words, the topic on the stage, the rhythm, and the short list. It picks none, one, or two ids, and a pick under 0.5 or outside the list is none (D1). No call runs for a task screen, the answer after a refusal, an offer that waits, an empty short list, or the 3 answers after two offers in a row with a refusal or no answer (D2, D3). The walk through the steps of a new scene holds the call until the walk ends. The answer after an answer with an offer gets no idea call and no decision call (F4). The call waits for the ideas while the voice says the answer, and at most 3 s after the end of the answer. A late or failed call gives no offer.
- The voice says the sentences of the picks word for word after the mark, as a second `session.thinking.append`, when the voice is silent, at the latest 4 s after the answer of the same pass (`OFFER_SPEECH_WAIT_MS`). The app adds no text: an offer of two is the two sentences one after the other. The chat answer ends with the same sentences, so the routing step of the next turn reads them.
- While an offer waits, the trigger has the question `user_offer` with the text of the hint and the values `accept`, `refuse`, and `none`, and an offer of two adds the question `user_pick` with the two topics (F3). The question tells each value by its sense, with no words of the talk (Alpha 46, B2). `user_command` is the same with and with no offer. Before Alpha 46, `accept` and `refuse` were values of `user_command`, and most short yeses and put-offs came as `none`. A command of the steps of the scene keeps the offer, also when `user_offer` hears a yes in it. At the end of a phrase of at most 6 words (`ACCEPT_WORDS`), `accept` at 0.5 or more (`ACCEPT_MIN`, fix list 3) takes the one option, and `user_pick` takes the named option of two. A taken option with a ready entry opens it with no routing call, and the voice says the `opener` of the entry. A taken option with no entry sends its request text the way of a spoken request (I2). `refuse` at 0.5 or more (`ACCEPT_MIN`, Alpha 46) records a refusal, and the routing step or the voice answers the turn with no fixed line of the app. Each other turn passes the offer: a routing reply or a follow screen that opens its ready view takes it, and each other reply records no answer.
- The fast open (F1 to F4): beside the routing call, one direct call of the Decisions API (`ViewDecider`, `gpt-6-luna`) gets the words of the request and one choice question with one value for each listed view and `none`. Each view line ends with the names of its entry, because the lines are English and a request names the thing in the language of the talk. It does not run for a spoken command, while an offer waits, or with no listed view. An answer at 0.7 or more (`ViewDecider.MIN`) opens the view at once. The measure of 20 phrases (views job, part 2, `LiveViewDeciderCheckTest`) opened 7 of 10 direct requests at 0.85 with no names and the first wording, and 9 of 10 with the names, this wording, and 0.7. No request of the 10 that must get `none` opened a view in either run. «Покажи молекулу хлорофилла» stays weak (0.43). The routing step then judges: the same view keeps it, another view or a drawn screen replaces it, and a reply with no screen takes it off the stage, and the chat keeps no card of it. A failed, late, or low answer changes nothing.
- The prepared paths of Alpha 42 and 43 (the entry kind `path` with stops, cross links, bridge sentences, and the move between stops) are removed (V3). Their scenes and screens stay in the content base and open by a request or as a candidate.
- The paid checks of the next step are `next/LiveNextStepCheckTest`: the decision call on 20 situations, the idea call on 15 talks, the classifier on 36 answers to hints of 6 subjects (Alpha 46, B1), and one scripted walk with the real models. The checks of 2026-12-02 gave these results:
  - The decision call was right for 19 of 20 situations. The miss was a pick of confidence 0.33, under the minimum of 0.5.
  - The classifier gave 9 of 12 after one change of its hint lines: 4 of 4 refusals, 4 of 4 other questions, and 1 of 4 follows. Two follows had accept under the command minimum of 0.6, and a missed follow goes to the routing step, which still lists the hinted view.
  - The idea call gave ideas for all 15 talks, with a median of 6.2 s.
  - The walks found two faults: the idea call ran its HTTP call on the main thread, and the wait for the ideas started before the spoken answer. Both are fixed. The budget ended before a walk reached an offer.
  - Fix list (same day): the idea call with no answer text on the fast tier (run ideas-2) gave ideas for all 15 talks, with a model call of 2.0 s median and at most 3.8 s, so all 15 were within 7 s (an answer of 4 s and the wait of 3 s). The whole start of the ideas in the app took 3.2 s and 4.7 s in the walk. 1 of 10 liked topics was used. 4 of 15 talks had an idea that said the usual answer again. The instruction sentence against it was checked on 5 talks only (run ideas-3, median 2.4 s): 2 of 5 still repeat it partly (the heart valves, the zebra flies), and the first offer of the walk, which ran before that sentence, repeated it too. No idea of these runs kept a ready entry: two were named and both were dropped (`evidence/next-step/ideas.md`).
  - 12 new phrases after a hint gave 6 of 12 with this wording: 4 of 4 other questions, 1 of 4 follows, and 1 of 4 refusals. Most short reactions («Ага, интересно») and put-offs («Потом», «Не сейчас») came as `none`, and no other question or refusal came as `accept`. A second set of 12, with an instruction that named these kinds, also gave 6 of 12, and that instruction was removed. No accept fell between 0.5 and 0.6, so `ACCEPT_MIN` 0.5 gained nothing in these sets. In the check of Alpha 46 with this text, 3 taken follows came at 0.52 to 0.53.
  - Alpha 46, B1 (`hintWords`, 36 phrases after hints of 6 subjects, with this text): 10 of 12 follows were taken at once, no other phrase and no refusal was taken, and 10 of 12 refusals recorded a refusal, at 0.5 as at 0.6. The two other refusals («Пропустим», «Не хочется») pass the hint. The two missed follows («Покажи этот нос поближе» at 0.31, «А какой цвет там первый?» as `none`) wait for the routing step, which lists the hinted view. A second text with more refuse words took 7 of 12 follows on the same phrases and 8 of 12 on six other subjects (`hintWordsFresh`), so it was removed: the classifier gave the same answers to two decimals in repeated calls, so the loss came from the text. No follow and no other phrase got `refuse` in the 108 answers. A lone «Да» comes as `none` (0.79) and goes to the routing step, also with a sentence that names a lone yes as accept (0.64). A text that framed the offer as a wait for a yes or a no took 1 of 8 lone yeses (`loneYes`) and 5 and 2 of 12 follows, so it was removed. With a capital letter and an end mark, as GPT-Live writes its input transcripts, the shipped text took 5 of 8 lone yeses («Да.» 0.91, «Ага.» 0.80, «Хочу!» 0.89, «Да, покажи.» 0.94, "Yes." 0.58). «Давай.» (accept 0.38), «Угу.», and «Ок.» (`none`) go to the routing step. The shipped text took 9 of 12 follows on the six other subjects (`followsFresh`). «Да, давай» comes as `accept` at 0.86. With an offer that waits, «Дальше», «Назад», and «Повтори» get the answers that they get with no offer (`next` 0.71, `back` 0.51 under `COMMAND_MIN`, `repeat` 0.88). Before Alpha 46, the value `accept` in the command question moved «Дальше» and «Назад» to `none`.
  - The fallback: with a waiting hint for animal body coverings, «А чем перья отличаются от чешуи?» with no classifier answer went to the routing step. Its reply named the hinted view with the data family, so a new data screen «Перья и чешуя» opened, and the profile recorded the hint as taken.
  - The full walk (`evidence/next-step/walk/record.md`) reached each step: an offer of two 0.1 s after the end of the answer, a pick that opened a screen, an offer of one 3.7 s after a voice-only answer (it waited for the follow screen of that turn), a refusal with no offer, and a pause. The walk forces the number of picks, and the model picked none for the second offer. The walk before it found that the short list dropped each idea with no entry on a stage with no stored view: fixed.

### Stage lifetime and the work card

The stage shows the subject of the talk now (plan "one scene", decision 21, `ui/DialogueStage.kt`):

- A plan card that waits for the person (`REVIEW`, or a selection or a permission) leaves the stage at a follow `screen` or `clear`, or when a later hand-off ends with no plan. The plan stays in the chat and on its card there (`LiveVoiceBridge.hiddenPlan`).
- The shown scene stays when the next answer has no screen of its own: an answer, a searched answer, or a clarify (the owner's decision of 2026-12-04, "keep shown", Alpha 52, K1). The stage changes only when a new screen or view replaces the scene, when the person asks to close or remove it (follow `clear`), or when the voice mode ends. A new turn stops the walk of the scene, and step commands after the answer still act on the shown scene. A hand-off whose answer has a generated image and no app is a new view: it takes the old scene off, so the image stands in place of the old scene and not above it. On the stage that image fits the stage height with the text of its card, and the character does not show beside it. The chat keeps the card of that scene.
- While the hand-off of the stage card searches, the stage shows the work card «Ищу: » and the subject (`stage_work_search`). While its screen builds with no preview frame, it shows «Собираю экран: » and the subject (`stage_work_build`). The subject is the words of the person, cut at a word end to at most 48 characters (`WORK_SUBJECT_MAX`). The work card comes before the old app, and the first preview frame replaces it.

### Template screens and the stage preview

A new screen of a spoken request is a template file when a template can hold it: one picture, a control when the person picks a value or a step, and one caption (`kit/README.md`, section "Template files").
A free app file is an app file that is not a template file.
The host check is the checks that `kitCheck` in `tools/agent/AppAgent.kt` runs on the compiled app before Alphy stores it.
They are the validation and the smoke run of a candidate (`docs/tool-integration.md`), and a search for a long decimal number on the screen.

- A new screen sends a template call first (`CloudGenerationStage.APP_FILE_TEMPLATE`), with the section "Template" of `kit/prompt.md` as its instructions.
  Its input is the task text of the plan call with no Dialogue line (the section "Dialogue" of `kit/prompt.md`). That text holds the request, the decision brief, the reply excerpt, and the source excerpts.
- The content base (`content/`, `content/GUIDE.md`) holds pictures, sounds, and ready screens. Its pictures include the 28 ready objects of Alpha 26 and each picture that a fill agent adds. `bun content/build.js` copies its index to the assets (`content/catalog.json`, format 1) with the file of each checked entry. `semantic/ContentBase.kt` reads the index once.
- The search (`semantic/LibrarySearch.kt`) gives the entries that may fit the request. It starts with the request of a spoken screen turn and ranks each entry by the EmbeddingGemma vectors of its names, its line, and its words, and by a word match of its names and words.
  It gives the best entries of each kind: at most 24 pictures and 8 screens (`LIBRARY_CANDIDATES`, `LIBRARY_SCREENS`). It gives no sound entry: the line of a picture with a sound says "It has a sound".
  The template call of a new screen, of a follow screen, and of a spoken change of a shown template waits at most 150 ms for them (`LIBRARY_WAIT_MS`). Then it puts their lines under the request as the host text "Template library": one short line for each entry, with its id, its kind, and its line, and "It has a sound" for a picture that names a sound. A sound entry gets no line (`kit/README.md`, section "The template prompt"). When the vectors are not ready, for example while the model loads (about 7.6 s after the voice mode starts), the candidates are the word match alone, which needs no model. So the search never delays the call.
  On the emulator, a search of a base of 10,000 entries took a median of 100 ms (`LibrarySearchTest`, job C1). The scores stand in arrays, and the vectors are kept as unit vectors, so a cosine is one dot product.
  Each such call has one trace mark `library_candidates` with the count and the source, such as `24 vectors`, `1 words`, or `0 none`. It holds no name and no request text. The voice mode start stays the first point that loads the model: an earlier point would load it for a person who never uses the voice.
  The vectors of the entries are made on the device once and kept with the signature of the model (`library-vectors.bin` in the no-backup files directory). A new signature makes them again, and a new entry gets its vector at its first search. With no model, only the word match gives candidates.
  The live voice mode loads the model and the vectors when it starts (`LibrarySearch.warm`). The host writes each library name that the kit does not have to its release log (tag `AlphyLibrary`).
- Each compile and preview of a template file gets the entries that the text names and the candidates of its request (`AppFileCompiler.entries`): the kit has no catalog of its own. An entry whose file the app cannot open is left out, so the kit gives a fault for its name and the repair draws the thing in another way. A stored screen compiles again from its text and the index, and an id of a moved object of Alpha 26 (such as `body.heart`) finds its entry by its short name.
- The template `show` puts one picture of the base on the large picture card, with its source line and a caption (`kit/README.md`, section "The template show"). A photo covers the card and keeps its ratio, with its `focus` point in view, and a cut-out stands on the tint of the card (`docs/tool-integration.md`, paragraph "The content base"). A picture with a sound gets a sound button (section "A sound of a screen").
- The template `set` puts 2 to 6 pictures of the base side by side in tiles, with an inline choice that selects one, its caption, and a sound button when a picture has a sound (`kit/README.md`, section "The template set").
- Ready screens appear as candidates of kind `screen` under the request. The reply uses `take("ID", lang="xx")`, followed by changed lines when needed, and the kit resolves it before the compile. The preview shows the whole screen at the first line. The host stores the whole template file, so later spoken changes and a reopen use the path of today. A later change of the entry does not change a stored screen. A take with a fault gets the repair call, whose reply replaces the take.
- When the stage shows no app, a new screen does not wait for the routing call. Its early template call starts at the hand-off, with the request alone.
  Alphy cancels that call when the routing call gives no screen, starts a web search, or prepares an action. After a web search, the new screen sends its own template call with the brief and the source excerpts.
- A screen of the data family (the routing field `family` is `data`, block 2 plan, D1) gets no early call. After the routing call, it sends one template call with the section "Template data" as its instructions: a comparison, a table, a chart, or a nodata card (`kit/README.md`, section "The data family"). After a search, the kit compares each number of the form with the source excerpts. A form with a number that no excerpt holds becomes a nodata card, and its narration line tells the voice that the exact data is missing. A tap on a row or a point marks it, and a spoken press or a follow `mark` of a row moves the mark with no words.
- An `outside` reply sends the plan call with its Dialogue line, and the app gets a free app file.
- A reply with faults gets one repair call that names each faulty line. A reply that is no template file also gets the repair call.
  The kit puts each line of the repair reply in its place by its name. It leaves out each line that still has a fault, and the screen keeps each other line (`kit/README.md`, section "Faults by line").
  The app stores the template file with no faulty line in `appFile` (`docs/tool-integration.md`).
- A template call that ends early after its first complete line gets one call for the missing lines. The kit merges the reply of that call by name.
- A new screen fails as a whole in these cases, and then the fast path gives no screen (section "Session and hand-offs"):
  - After the repair, the first line has a fault, or no shape, item, or `cells` control is valid.
  - After the repair, the reply is no template file, or the kit finds a fault that no line owns.
  - The template call ends early with no complete first line.
  - The repair call or the call for the missing lines fails or replies `outside`.
  - The host check of the complete screen finds a fault. This fault gets no repair call.
- A spoken change of a template app sends a template change call with the request and the stored template file. The reply holds only the changed lines and `delete NAME`, and the kit merges them by name (`kit/README.md`, section "Merge by name").
  A reply with faults gets one repair call. `kit/README.md` (section "Faults by line") gives what the kit does with a changed line that still has a fault. A template change call that ends early gets no call for the missing lines.
- An `outside` reply to a template change call runs the change by lines on the expanded app file. The app then has a free app file. A typed change of a template app runs that change too.
  A template change that gives no app falls back as a change that the kit cannot make (section "Session and hand-offs").
- A `same()` reply to a template change call (stage 7b, R2) keeps the screen: the revision and the state stay, no change by lines and no full generation run, and the trace marks `plan_outcome` `fallback:same`. The message of the change gets the host line `ALREADY_SHOWN` with no mark. A typed change that gets `same()` fails as an empty change.
  A spoken change of a data form is a new data screen with no change call (`AppFileSteps`), so it never gets `same()`.

The stage preview:

- While the reply of the first template call arrives, the stage draws a stage preview of its complete lines. The first preview shows at the first complete line: the title and the picture at its final size.
  The large picture takes the height that the other parts of the stage leave, at least its floor (section "Availability", `ui/DialogueStage.kt`, `DialogueColumns` and `FittedColumn` in `tools/NativeToolUi.kt`). An app with a side part fits its picture the same way only on a phone with one drawing, and the picture is then at most the width of the column, as in Alpha 24. One layout pass decides it: the stage gives its column the stage height plus `STAGE_FIT_MARK`, and the column of the app measures the other parts first. So a keyboard makes the picture smaller, and a hidden keyboard gives it its size again in the same frame. A caption under the large picture keeps the room of its most lines (section "Availability"), so its length does not change the picture. In the other layouts, a long caption makes the picture smaller. Under the floor the stage scrolls.
  While the lines arrive (a frame that holds `frame` or `parts`), the large picture keeps room under it for a control of 48 dp and a caption of its room: 3 lines, or 2 at a smallest width of 600 dp or more (`LocalStageStream`, Stage A, AH9 and F2). So the picture keeps its height when the control and the caption come. The last frame and the live app measure the real parts.
  Then the control, each part, and the caption draw, each when its line is complete. An unfinished last line does not draw.
- A line with a fault does not draw before its repair, and each other line stays.
- A preview has the layout of the live stage app, with its control off. It takes the place of the shown app, so a later new screen replaces the shown app at its first line.
- A live input of a preview, such as a slider, shows no input note (`tool_live_input_*`) and no «Применить» button, also after a drag (`NativeLiveActions` in `tools/NativeToolUi.kt`). The live app on the stage before its first snapshot does the same. So the screen does not move when the live app comes. Outside the stage, the note and the button stay.
- The kit preview step makes each preview (`kit/README.md`, section "The preview step"). `docs/tool-integration.md` gives the rules of each update.
- While `ToolController.previewBeforeRouting` is true (the default), the early template call shows its previews before the routing call ends. When it is false, the newest preview waits until the routing call gives the kind `screen`.
- When Alphy cancels the early template call, or the request ends, its preview goes away with no error and no spoken line. So a turn that gets no screen ends with no preview.
- While the host check of a new screen (a template or a free app file) runs, the stage shows the compiled app as a preview. A template change makes this preview too, and the stage shows it as the change rule below says.
- A fallback, a cancel, or a failure of a screen removes its preview, and a later preview of that screen does not show.
- When the app is stored, the canvas keeps the drawing of the last preview until the live app draws. The control turns on when the operation is no longer busy.
- A spoken change of a template app makes a preview of each changed line, but the stage does not draw it over the shown app (`StagePreview.covers` in `ui/DialogueStage.kt`). The shown app stays dimmed until the dim ends (section "Session and hand-offs"). Then the last preview of the change, the compiled changed app, holds the canvas until the live app draws. The stored app stays in view while the change runs, so a value that the person moved stays in view and reaches the changed app.
- An `outside` reply to a template change call, a change of a free app file, and a typed request show no preview.
- `ToolController.previewStream` is true by default. When it is false, no screen gets a preview.
- The generation trace marks `template_call_start` and `template_outcome` (`clean0`, `clean1`, `partial1`, `outside`, `whole`, or `failed`) for the template call of a new screen.
  It marks `stage_preview` with the `holds` value of each preview that becomes the current preview of `ToolController.stagePreviews`, and `stage_preview_gone` when a current preview goes away with no app. A preview of a change is current also while the stage does not draw it over the dimmed app.
  It marks `controls_on` when the operation is no longer busy after a screen stored its app.

### Data sent to OpenAI

- The microphone audio, continuously while the microphone is not muted.
- Fixed Russian instructions in the form of the chosen voice (`LiveProtocol.instructions` in `voice/LiveProtocol.kt`).
- A history preload: the latest text messages of the selected conversation, at most 128 messages and 8,192 tokens. Attachments, images, and mini-app content are not sent.
- The commentary and thinking texts: the replies of Alphy after the mark, the host lines, and the typed words of a typed turn.
- To the Decisions model of the same session: the input and output captions, and the scene text of a steps scene (its title, its step labels, and its sentences). The triggers and the scene item go on the same socket.
- The saved spoken pairs of voice-only turns: they are chat messages, so the history preload of a later session holds them.

Each hand-off request also goes to the chat model of the account, as a typed request does.
With an app on the stage, the routing call and the grounded decision of a spoken request also get the shown screen (`ShownScreen.line()` in `tools/ShownScreen.kt`).
It holds the title, the app file when the line fits, the labels of the controls, and `values`: the present value of each control by its label.
A steps scene adds `step` (the index, the count, and the label of the present step), and the line holds `actions`: the last three actions on the stage app, each with `who`, `control`, and `value`.
`values` also comes from an app that takes no press. An app with private results gives no `values` (`docs/tool-integration.md`).
The voice mode needs an OpenAI account, so this data goes to OpenAI too.
The follow call of a voice-only turn goes to the chat model of the account: the words of the person, the words of the voice, the spoken context, and the shown screen.
The idea call of the next step goes to the first chat model of OpenAI: the last spoken turns, the topic on the stage, the interest lines of the profile (the texts of the strongest interests and of the refused topics), and the lines of at most two liked entries. The decision call goes to the Decisions API: the last words, the topic on the stage, the rhythm of the last offer results, and the short list with its topics and sentences. The profile stays on the phone.
The OpenAI consent names the voice recordings of the voice mode («Записи голоса в голосовом режиме GPT-Live»). Chat text already goes to OpenAI.
Alphy does not store the audio. The transcripts stay in memory for the session. The chat saves the hand-off messages and the spoken pairs of voice-only turns.

### Cost

GPT-Live costs $0.05 per minute. OpenAI bills each second of the open session, silence included.
Hand-offs also cost the normal chat requests of the account. The voice screen shows no price or timer.

### End of the voice mode

Each end closes the capture and the playback, sends `session.close`, restores the audio mode and focus, and closes the voice screen.
The chat shows the status in the composer status line.

| Event | Status |
| --- | --- |
| ✕ | none |
| The screen goes off, or the activity stops while no screen or app that Alphy opened is in front | none |
| 60 s without user speech while no hand-off runs. A running hand-off holds this end off for at most 180 s after the last user speech or Alphy output. | «Голосовой режим завершён: нет речи 60 с» |
| 10 s without speech after a press of the assistant button | «Голосовой режим завершён: нет речи» |
| Audio focus loss | «Голосовой режим прерван другим звуком» |
| The provider is no longer OpenAI, or the key is removed | «Голосовой режим доступен только с ключом OpenAI» |
| `session.closed` with `expired` | «Сеанс голосового режима истёк. Начните заново.» |
| `session.closed` with `content` | «OpenAI прервал голосовой режим по правилам содержания» |
| A connection loss, or no `session.started` within 10 s | «Связь с OpenAI прервалась» |
| An HTTP refusal of the upgrade | The provider error text. A key error opens «Сервис ИИ». |
| An `error` event that is not for a sent commentary, thinking text, mute, or unmute | «OpenAI: ошибка голосового режима. Начните заново.» |

A hand-off or a typed turn runs until the bridge has read the end of its message (`LiveVoiceBridge.handOffRunning()`). So a silence check between the end of a build and that read cannot close the talk.
When a complete hand-off puts its app on the stage, the bridge starts the 60 s count again (`LiveVoiceSession.countSilence()`, called from `report()`). The person needs that time to see a screen, which can come with no spoken text.
The hold of a running hand-off stays limited by `LiveTiming.handOffHoldMs` (180 s).

A permission dialog, a picker of «+», or an app that Alphy opens mutes the microphone and keeps the session. The microphone unmutes when Alphy is in front again.
In the compact assistant, the voice mode also ends when the sheet closes, at `onHide`, at `onLockscreenShown`, and when the sheet opens the full app.

### Voice approval

GPT-Live reads a phone-action plan aloud and asks for «да» or «нет». The code of Alphy decides the approval, never GPT-Live.
The window opens when GPT-Live ends the proposal, and it stays open for 30 s. Only a whole user turn from these lists counts, without case and punctuation:

- Approval: «да», «да, запускай», «запускай», «выполняй», «подтверждаю», «давай», «yes», «go ahead».
- Rejection: «нет», «не надо», «отмена», «отмени», «стоп», «no», «cancel».

A turn that starts while Alphy speaks never approves. The plan runs only when its id and revision are unchanged and it is still in review.
A tap on the plan card works at all times.

Voice approval is on only for the phone models in `VOICE_APPROVAL_MODELS` (`voice/LiveAudio.kt`).
The list is empty, so voice approval is off on every device until a phone model passes the echo check.
While voice approval is off, the plan card needs a tap, and GPT-Live gets the line of `onScreenLine` for the plan phase, such as «Подтверди на экране: нажми «Выполнить».» (section "Exact speech and host lines").

### Echo check

The echo check tests that the loudspeaker echo does not reach GPT-Live (spec 6.4). It needs a real phone with the loudspeaker, no headset, and a quiet room.

1. Install the debug and test APKs only on a phone without the release app. A signature mismatch uninstalls the release app and deletes its data.
2. Run `adb shell am instrument -w -e class com.alpha.assistant.voice.EchoCheckDeviceTest com.alpha.assistant.test/androidx.test.runner.AndroidJUnitRunner` on the phone.
3. Pull `<Build.MODEL>-reply.wav` and `<Build.MODEL>-proposal.wav` from `/sdcard/Android/data/com.alpha.assistant/files/echo-check/`.
4. Copy both files to `app/src/androidTest/assets/voice/echo/`.
5. Run `run.py suite` with `com.alpha.assistant.voice.LiveEchoTranscriptTest` on an owned emulator, because `live-check` uses the installed build.
6. Run the paid half: `ALPHY_AI_PROVIDER=openai python3 tools/compose_acceptance/run.py live-check --serial emulator-5590 --label live-echo --test com.alpha.assistant.voice.LiveEchoTranscriptTest#echoIsNotTranscribed`.
7. When both halves pass, add the `Build.MODEL` value to `VOICE_APPROVAL_MODELS`.
8. Record the revision, the device, the steps, and the results in `evidence/live-voice/echo-check.md`.

### Device check

After the echo check, do these checks on the same phone, in this order:

1. Measure the silent gap between an interrupted reply and the next reply. The session ends the drop of an interrupted reply when the turn of the person ends by its gap (review I3, next-step job, voice fix 2). A turn that an output piece ends keeps the drop, as ruling R34 requires.
2. Listen for clipped word ends and for stutter inside words (review m1 and m2).
3. Let Alphy open Clock from the compact assistant, and check that `onHide` does not end the voice mode (Task 9 device risk).
4. Connect a headset during the session, and record which device plays the audio. The session selects the route only at its start (review m12).
5. Run the live check, and check that GPT-Live accepts its mute and unmute steps (review I2).

### Voice mode tests

The workflow tests use a loopback GPT-Live server and scripted audio:

```sh
python3 tools/compose_acceptance/run.py suite --serial emulator-5590 --label live-voice-all \
  com.alpha.assistant.voice.BargeInDetectorTest \
  com.alpha.assistant.voice.VoiceModeProtocolTest \
  com.alpha.assistant.voice.VoiceModeTurnsTest \
  com.alpha.assistant.voice.VoiceModeTransportTest \
  com.alpha.assistant.voice.VoiceModeSessionTest \
  com.alpha.assistant.ui.ShellLiveVoiceWorkflowTest \
  com.alpha.assistant.ui.VoiceModeScreenWorkflowTest \
  com.alpha.assistant.surfaces.AssistantLiveVoiceWorkflowTest \
  com.alpha.assistant.ui.ShellVoiceWorkflowTest
```

`AssistantLiveVoiceWorkflowTest#noPermissionNoSession` skips while the app has the microphone permission.

The live check runs one GPT-Live session of about 65 s with the OpenAI key from `~/.env`. It costs about $0.05.
Run `run.py suite` with `com.alpha.assistant.voice.LiveVoiceDialogTest` first, because `live-check` uses the installed build:

```sh
ALPHY_AI_PROVIDER=openai python3 tools/compose_acceptance/run.py live-check --serial emulator-5590 --label live-voice \
  --test com.alpha.assistant.voice.LiveVoiceDialogTest#russianDialogWithHandOffs
```

The check writes `events.log` next to `report.json`. The log holds the event types, the ids, the timeline values, and the transcripts, never the key.
`LiveVoiceDialogTest#dialogScriptPassesOnAScriptedServer` runs the same script on a scripted server without cost.

`OfferRehearsalTest` rehearses the next step (the offer sentence, a taken, picked, refused, and passed hint, and the rules with no decision call) and the fast open with a scripted idea call, decision call, and voice. `next/LiveNextStepCheckTest#walk` walks a question, an offer, a pick, a question, an offer, a refusal, and a pause with a scripted voice and the real models, and writes the time from the end of each answer to its offer sentence to `walk.json`.

### Live check results of 2026-11-18

Run 1 (`live-0ac2b42f003f`) tested the first build. These results held:

- GPT-Live accepted the history preload.
- The input transcript of the request was complete when `session.delegation.created` arrived.
- GPT-Live claimed no action before the commentary, and it spoke a commentary that came 25 s after its delegation.
- GPT-Live spoke a second commentary for the same delegation.
- `session.thinking.append` without a delegation gave no error.
- The input and output transcripts use one session clock.
- GPT-Live opened a delegation for the spoken «да».

These results of run 1 differ from the spec:

- The output audio is one continuous stream of 100 ms chunks, silence included. The end of a reply is not a pause in the arrival of chunks.
- The output transcript times lead the output audio. The received audio of a reply ends 1.7 to 2.4 s after its last `end_ms` on the input clock, before the playback delay of the phone.
- GPT-Live did not stop a commentary when the user spoke over it. It opened no delegation for the request that interrupted it.
- GPT-Live spoke the thinking text aloud.
- GPT-Live changed the line for a confirmation on the screen into a request to say «да» or «нет».

After run 1, the session finds replies by the sample level (rulings R24 to R30).
A chunk is voiced when its RMS level is above 0.01 (`LIVE_VOICED_RMS`).
A reply ends after 800 ms of silent stream audio after its last voiced chunk (`replyGapMs`), or after 800 ms without any chunk.
An instruction line of that build told GPT-Live to send the user to the button on the card for the line of a confirmation on the screen. Section "Exact speech and host lines" gives the present lines.

Run 2 (`live-2a3dd7bb5762`) tested that build with a real-time playback fake:

- The stream had 8 replies. Each reply had one reply end, and the output transcript had 8 reply groups.
- The phase returned to listening after each reply, and no error ended the voice mode.
- Pauses inside a reply were at most 500 ms. Silence between replies was at least 1,000 ms.
- GPT-Live stopped the reply that the user interrupted after its first sentence, and it opened a delegation for the request. Alphy flushed its playback, and every later reply played.
- The request text of that delegation was «пять минут», not «Поставь таймер на пять минут». The first rule dropped the input deltas that start before the last `end_ms` of the interrupted reply. Rulings R31 and R32 fixed this in the client (spec 5.5.2). The fix is tested on the recorded run 2 timeline, not in a new paid run.
- GPT-Live said «Пожалуйста, подтвердите действие на экране.». It did not ask for «да» or «нет», and it did not name the tap.
- GPT-Live spoke the answer from the thinking text («Четыре.») without a user turn.

## Device verification

The fixtures use a loopback server for provider requests, separate voice objects, scripted microphones, and a debug-only activity.
The tests request microphone permission through the Android permission dialog. OPPO blocks shell permission grants.

Run the voice tests on an owned ARM64 emulator. Replace the example serial with the owned device serial.

```sh
python3 tools/compose_acceptance/run.py suite --serial emulator-5556 --label voice \
  com.alpha.assistant.voice.SileroVoiceTest \
  com.alpha.assistant.voice.LocalSpeechTest \
  com.alpha.assistant.voice.ComposerSpeechTest \
  com.alpha.assistant.voice.PhoneKeyWordTest \
  com.alpha.assistant.ui.VoiceSettingsScreenTest \
  com.alpha.assistant.ui.PhoneVoiceWorkflowTest \
  com.alpha.assistant.ui.ShellVoiceWorkflowTest
```

### GigaAM tests

`LocalSpeechTest` compares the phone with references that `tools/gigaam/references.py` makes on a computer with the same model files:

- T1: the text of the 10 short requests in `voice/` and of 3 longer synthetic recordings (`gigaam/long-1.wav` to `long-3.wav`) against sherpa-onnx (`gigaam/parity.json`), and the features of `voice/explain-atom.wav` against kaldi-native-fbank (`gigaam/features.f32`) within 0.01.
- T2: the speech start and the phrase end within 150 ms of `VADIterator` of the silero-vad package with the same limit (`gigaam/vad.json`). One case has a 300 ms pause inside the phrase, and one case starts with 700 ms of silence.

`ComposerSpeechTest` records one phrase with the composer microphone and the real model from a scripted microphone in real time, with no account and with each provider. `VoiceSettingsScreenTest` checks the rows of each engine, the defaults, the voice of each choice, and «Проверка», and saves the pictures and the rows to `voice-settings/` in the external files of the app. The tests read the model from the APK, so they need no setup step. The tests write their values to the log with the tag `GigaamEvidence`.

Run the references script with sherpa-onnx, kaldi-native-fbank, onnxruntime, soundfile, torch, and silero-vad installed:

```sh
python tools/gigaam/features.py app/src/main/assets/gigaam/features.onnx
python tools/gigaam/references.py <sherpa model dir> app/src/main/assets/gigaam/features.onnx app/src/androidTest/assets <long 1> <long 2> <long 3>
```

## Limits

Voice capture runs only in the foreground on an unlocked device.
The Silero voice is for use that is not commercial only (CC BY-NC-SA 4.0).
GigaAM and Silero VAD are MIT. They add 254,127,677 bytes to the debug APK (385,057,707 before, 639,185,384 after).
The engine on the phone was checked only with an OpenAI account.
