Give the games of Alphy their sounds: short effect sounds in each game, and one background track for a game with no voice mode. The result is one pull request to `main` of this repository, for the ears of the owner.

## Context

Alphy is an Android app with a voice mode for children of 3 to 10 years. The game templates `quiz` and `place` are silent.
The owner decided how a game sounds:

- In the voice mode, a game has short effect sounds only: a right tap, a wrong tap, a picture that the child takes, the end of a round.
- With no voice mode, a game has the same effect sounds and one background track. This is a stored game screen that a person opens from its card or from the list of the apps.

The reason is the microphone. In the voice mode a sound from the speaker gets into the microphone, so the app sends silence to the voice model for the time of each sound (`content/GUIDE.md`, section "Sound files"). A track in the voice mode closes the microphone for the whole game.

## The branch

- Start a new branch `game-sounds-1` from `origin/main`, after the merge of the game templates (`prompts/games-1.md`). Use a worktree of your own.
- Before you open your pull request, fetch. If `main` moved, rebase your branch on `origin/main`, run `bun content/build.js` and `bun kit/build.js` again, and run the checks again. Do not merge a generated file by hand.

## Read first

- `AGENTS.md`.
- `content/GUIDE.md`, the section "Sound files", with `content/schema/entry.schema.json`, the sound checks of `content/build.js` (`SOUND`), and `kit/test/content.test.js`.
- `app/src/main/java/com/alpha/assistant/tools/ContentSound.kt`: the player of a sound entry, and the gate of a voice talk (`LocalSoundGate`).
- `app/src/main/java/com/alpha/assistant/tools/ToolUi.kt`, `MiniAppContent`: where an accepted tap of a sound button plays its sound. It reads the name of the sound from the state before the tap.
- `app/src/main/java/com/alpha/assistant/ui/DialogueStage.kt`, `LiveVoiceBridge.kt` (`stageSound`), `app/src/main/java/com/alpha/assistant/tools/ToolSpec.kt` (how the host knows a kit stage), and `docs/voice-integration.md` (the microphone gate of a touch and of a sound).
- The game templates in `kit/templates/` and their sections in `kit/README.md`.
- `content/plan/depth/kinds.json`, the keys `sound` and `bright`.
- The device tests that use the hook `ContentSound.started`, and the rehearsal tests with `LiveStageRig`: the voice mode with a fake socket and fake audio, with no paid call.

## Part 1: the sound files (content, paid calls)

1. Four effect sounds as sound entries of the base, in a folder of their own: `content/entries/games/sounds/NAME/`.

   | Id | What a child hears | Length |
   | --- | --- | --- |
   | `games.sounds.right` | A short bright chime that is glad. | 0.4 to 0.8 s |
   | `games.sounds.wrong` | A soft low sound that says "try again". No buzzer, and nothing that blames. | 0.4 to 0.6 s |
   | `games.sounds.pick` | A soft pop for a picture that the child takes. | 0.4 to 0.5 s |
   | `games.sounds.done` | A short happy flourish for the end of a round. | 1.0 to 1.5 s |

   - Write each entry by the guide, and make each file by its steps with the sound effects API.
   - Keep each effect short. In the voice mode the microphone is closed for the time of the effect and 300 ms more.
   - No picture names an effect. The model does not see an effect, as it sees no sound entry today. Keep this true with a test.
2. One background track, `games.music.play`.
   - What a child hears: one instrumental loop for children of 3 to 7 years. It is calm and bright, with a slow to middle tempo and a simple tune of soft instruments, such as a marimba, a ukulele, or a glockenspiel. No voice, no words, no hard drums, and no sudden loud part.
   - Its length is 30 to 60 s. The end goes into the start with no seam that a person hears.
   - The limits of a sound entry (10 s, 256 KB) do not fit a track. Add the kind `music` to the schema and to the build, with the file `music.ogg` and its own limits: mono Ogg, 20 to 90 s, at most 1.5 MB, a true peak of at most -1 dBTP, and an integrated loudness from -32 to -24 LUFS with the target -28 LUFS. A track then stays under an effect and under a sound.
   - A music entry gets no line in the candidates of the search, and the model never names it.
   - The guide covers only the sound effects API. For the track, open the ElevenLabs documentation first. Use what the key permits: a music API, or the sound effects API if it can make a loop of this length. Write the endpoint, the parameters, and the convert command into the guide, as the guide does for a sound.
   - Open the ElevenLabs terms for the use of a made track inside a published app. Put the link and the plain answer in the pull request. If the terms do not permit this use, make no track, and say so.
   - You cannot hear the track. Measure the level of its first and its last 50 ms and the step at the join, and report them.
3. The paid caps: 12 calls for the effects and 6 calls for the track. Count each call in a file of `evidence/` before you send it. At a cap, leave the entry `planned`, and name it in the pull request. The key comes from `ELEVENLABS_API_KEY`. Do not print it, and do not write it in a file.

## Part 2: the effects in a game (kit and host, tests first)

1. What plays, in both modes:
   - `quiz`: a right tap plays `right`, a wrong tap plays `wrong`, and the end of the round plays `done`.
   - `place`: a tap that takes a picture plays `pick`, a right place plays `right`, a wrong place plays `wrong`, and the end of the round plays `done`.
   - The tap that ends a round plays `done` only.
   - One effect plays at a time. A new effect stops the one before.
   - A finger tap and a spoken press play the same effect.
   - A stored game that a person opens again plays nothing until a tap.
2. The template names the effects. The model writes no line for a sound, so the prompt text does not grow.
3. The host plays the effect that the state names after the action of the tap. Today `MiniAppContent` plays only a sound button, and it reads the name from the state before the tap. Choose the smallest change that plays a sound from the state after the tap. Keep the sound buttons of `show` and `set` as they are.
4. A game plays nothing and shows no fault when the base has no effect entry or the entry has a fault.
5. In the voice mode an effect goes through the present gate (`LocalSoundGate`): the talk sends silence for the time of the effect.
   The gate was tested in a paid talk with a sound button only. An effect can start while Alphy speaks, and the voice can give its line for a right tap at the same time. Write a rehearsal test of this case with `LiveStageRig`: the effect starts, the output of Alphy goes on, and the gate gets the length of the effect. Build no queue and no new mode. If the test shows a fault, stop and report it.

## Part 3: the track (host, tests first)

1. The track plays in a loop while a game screen (`quiz` or `place`) is the open screen in front and the voice mode is off.
2. It never plays in the voice mode. When the voice mode starts, the track stops before the microphone opens.
3. It stops when the person leaves the game, when the app goes to the background, and when the screen locks. It starts again when the person comes back to the game.
4. A card in the chat or in a list does not play it. One open game plays it.
5. It starts and stops with a short fade of about 300 ms. An effect plays over it with its own player.
6. It uses the media volume. It asks for the audio focus as media, it stops when another app takes the focus, and it gives the focus back when it stops.
7. The host knows a game screen as it knows a kit stage today. No word of one game is in the host.
8. This stage adds no setting and no button for the track. Say so in the pull request.

## Hard limits of the build

- The run-time text of the kit must not grow. It is in the source of each stored screen, under the source limit of 65536 bytes (`kit/test/budget.test.js`). If a sound at a change of the state needs run-time bytes, stop, and report the bytes and one way to make room. Do not raise a limit.
- Report the product lines of the host change. If it needs more than 250, stop and report the design first.
- Change the voice session only through the calls that exist (`stageSound`).
- No paid voice run. The owner tests the voice mode on his phone.
- No compatibility code for earlier versions. No deletion of stored data of a person.

## Tests first

- `kit/test/content.test.js`: the kind `music` with each limit, a planned entry, and no line in the candidates; an effect entry with no line in the candidates.
- Kit: for each fixture of `quiz` and `place`, the state names the right effect after a right tap, a wrong tap, a taken picture, and the end. The budget test passes.
- Device, with the hook `ContentSound.started` and a like hook for the track:
  - Each effect after a real finger tap, and one effect after a spoken press.
  - The rehearsal test of Part 2, point 5.
  - The track starts on an open game with the voice mode off. It does not start in the voice mode. It stops at the start of the voice mode, when the person leaves, and in the background.
  - A screen of `set`, `show`, or `read` plays no track.

## Checks at the end, one time each

`bun test kit/test`, `bun content/build.js --check`, `bun kit/build.js --check`, and on the emulator the new test classes, the test classes of the game templates, `StageSetTest`, `StageReadyScreenTest`, and `LibrarySearchTest`. Each must pass. Run a failed test alone one time before you examine it.

## Limits

- Change `content/entries/games/`, `content/schema/`, `content/build.js`, `content/GUIDE.md`, the files that the two build commands write, the kit (`kit/`), the host files of the parts above, and the new tests. Change no file of `content/plan/`.
- Do not add an MP3 file or a file of `evidence/` to Git.
- Documents and comments in the plain English of the repository documents. No name of this task in a comment.
- Write each commit message in the imperative form and in sentence case, with no attribution line.

## The pull request

Open one pull request to `main` with the title "Add the sounds of the games". Its text gives:

- A table of what plays at each event, in the voice mode and with no voice mode.
- A table of the sound files: the id, the text that you sent, the length, the loudness, and the true peak.
- For the track: the endpoint, the parameters, the link to the terms with the plain answer, and the measure of the join.
- The count of paid calls for the effects and for the track.
- The run-time bytes and the prompt tokens before and after, and the product lines of the host change.
- The result of the rehearsal test of an effect while Alphy speaks.
- The test numbers, and each test that you did not run.
- Each thing that you could not build inside the limits, with its reason.

The owner listens to each effect and to the track before the merge, and he tests the voice mode on his phone. A reviewer answers with one fix list as a comment. Correct that list in the same pull request.
