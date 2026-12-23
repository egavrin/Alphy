# Alphy

Alphy is a personal Android assistant. It follows the system language and text size. The interface supports English and Russian. See the [interaction and design guide](docs/resonance.md) for user journeys, visual roles, accessibility checks and data boundaries.

## Features

- **Assistant** accepts a typed or dictated question in one conversation. Add context, start voice mode, review a proposed phone action, or stop a reply. Connect a service for AI answers.
- **Memory** organizes private records in Me, Health, People, Learning, Work, Finances and Life. Save a note, recording, photo or document without choosing an area. Open a source, correct it, ask a private question in English or Russian, or save a view. Due dates and optional follow-ups appear in Coming up. See the [Memory guide](docs/memory-guide.md).
- **Workspace** reopens generated apps, lessons and automations. You can pin items, revise an app, and continue a saved lesson. The existing app host runs native controls and isolated JavaScript.

**Memory → ⋯ → Memory settings → Remember from chat** starts each area in **Suggest**. Either the phone or the connected model can suggest a sentence from a new message. Review the note, close an area, or choose **Save at once**. [Saving suggestions](docs/remember-from-chat.md) and granting access to stored facts have separate controls.

For a first offline session, open **Memory → +**. New material can stay in the Inbox. Use **Memory → ⋯ → Memory settings** to opt into grouping, follow-ups, reminders or screen protection. A private question returns matching excerpts from saved sources. Tap the status line under the title of Memory to choose what the AI service can see. Open a record and choose **⋯ → Do not show to AI** to keep it private. Model-requested search starts off. See [Cloud memory](docs/cloud-memory.md) for what the provider receives. File transfer and AI access have separate controls. See [architecture and verification](docs/personal-memory.md).

Alphy stores conversations and app data on the device. Android Keystore protects the provider credential, private Memory content, linked replies and the action journal. Ordinary chat history and exported text have different storage rules. See [cloud integration](docs/cloud-integration.md) before sharing sensitive material.

## Requirements

- An ARM64 device with Android 16 or later (API 36 or later).
- Git LFS, JDK 17 and Android SDK platform 37.
- A supported provider key for cloud chat and generation. Available functions depend on the provider. Alphy accepts OpenAI, Anthropic, OpenRouter or DeepSeek. Requests may incur charges. Review access in Settings before connecting.

## Build

Clone the repository with its native dependency:

```sh
git clone --recurse-submodules https://github.com/egavrin/Alphy.git
cd Alphy
git lfs pull
```

Set `ANDROID_HOME` to the Android SDK directory, or set `sdk.dir` in `local.properties`. Then build the debug APK:

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app uses the application ID `com.alpha.assistant` and the device label `Alphy`.

## GitHub updates

Alphy checks public GitHub releases, including prereleases, once per day when the app enters the foreground. [Alphy releases](https://github.com/egavrin/Alphy/releases)
Open «Настройки» → «Обновления Alphy» to check at any time, read release notes, and download an update.
Android continues the download when you leave Alphy and retries interrupted transfers using the saved bytes.
If you explicitly stop Alphy in Android settings or Task Manager, reopen Alphy and select Download to resume.
After the download, select «Установить обновление» to open the Android installer.
If Android requires permission for Alphy to install apps, grant it and return to Alphy to select «Установить обновление».
If you use Alpha 2, install the first updater build (Alpha 3) over your current app through Android.

For each release, publish one APK named `Alphy-v<version>.apk` under the public tag `v<version>`.
Use a semantic version that matches the APK's `versionName` and a `versionCode` greater than the previous release.
Use the application ID `com.alpha.assistant` and the same signing certificate as the previous release.
GitHub provides the asset size and SHA-256 digest that Alphy uses to verify the download.

## Voice

The APK includes GigaAM for English and Russian dictation and Silero for Russian speech. Dictation works without a key. Voice mode requires OpenAI. Phone mode recognizes speech locally and sends text for an AI reply. GPT-Live sends microphone audio to OpenAI. Listening for Alphy’s name is off by default for new installs. See [voice integration](docs/voice-integration.md).

## Tests

Run the Android instrumentation tests on an owned ARM64 emulator. The following example selects `emulator-5556`.

```sh
python3 tools/compose_acceptance/run.py suite --serial emulator-5556 --label LABEL
```

The command builds both APKs, installs them with `adb install -r` on the selected emulator, and verifies the installed SHA-256 hashes. It records the emulator API level, build fingerprint, and WebView version. The build uses `JAVA_HOME=/opt/homebrew/opt/openjdk@17` and `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`. Use the `--adb` option for a different adb path. `LABEL` names a new evidence directory in `evidence/alphy-ui/`. Add test classes or methods after the label to run only those tests. Use the suite runner to retain app data and credentials between runs.

Some workflows require device permissions, Google Play services, or a speech service. See the documents in [`docs/`](docs/) for feature details and test limits.

### Update installer workflow

Use a disposable ARM64 emulator with the Alpha 4 debug APK and its instrumentation APK.
Use a compatible Alpha 5 fixture with application ID `com.alpha.assistant`, version name `0.1.0-alpha.5`, and version code `5`.
Sign the fixture with the same key as the installed Alpha 4 APK.
Replace the example emulator serial and fixture path with your values.

```sh
serial=emulator-5570
fixture=/path/to/Alphy-v0.1.0-alpha.5.apk
test=com.alpha.assistant.ui.AppUpdateWorkflowTest
runner=com.alpha.assistant.test/androidx.test.runner.AndroidJUnitRunner

adb -s "$serial" shell run-as com.alpha.assistant mkdir -p files/update-test
adb -s "$serial" exec-in 'run-as com.alpha.assistant sh -c "cat > files/update-test/Alphy-v0.1.0-alpha.5.apk"' < "$fixture"

adb -s "$serial" shell appops set com.alpha.assistant REQUEST_INSTALL_PACKAGES default
adb -s "$serial" shell am instrument -w -r -e class "$test#returnsFromInstallPermissionWithVerifiedUpdate" "$runner"

adb -s "$serial" shell appops set com.alpha.assistant REQUEST_INSTALL_PACKAGES allow
adb -s "$serial" shell am instrument -w -r -e class "$test#opensAndroidInstallerWithVerifiedUpdate" "$runner"

adb -s "$serial" shell appops set com.alpha.assistant REQUEST_INSTALL_PACKAGES default
adb -s "$serial" shell run-as com.alpha.assistant rm files/update-test/Alphy-v0.1.0-alpha.5.apk
```

For an actual replacement, add `-e holdInstaller true` before `"$runner"` in the installer test command.
Confirm installation within 90 seconds after the test reports that the installer is open.
Android ends the test process when it replaces the app.
Verify the installed version and retained data after replacement.

## License

Alphy's own source code is available under the [MIT License](LICENSE). Third-party components retain their own licenses.
