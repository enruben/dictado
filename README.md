# Dictado

**Offline Spanish voice dictation for Android, delivered as a floating bubble that works in any app.**

Tap a text field, tap the bubble, and speak. The words appear where the cursor is. Speech recognition
runs entirely on the device with [TinyASR](https://huggingface.co/TelegramMessenger/TinyASR). The app
has no network permission, so audio and text never leave the phone.

**[Download the latest APK](https://github.com/enruben/dictado/releases/latest)** (arm64, Android 10+)

---

## Features

- **Works everywhere.** Chats, browsers, notes, email, and terminal apps that take keyboard input.
- **Fully offline.** No account, no server, no `INTERNET` permission.
- **Live text in the field.** Words appear in the text field while you speak. The provisional part
  is corrected in place as the model hears more, and becomes final at each pause.
- **Punctuation and capitalization** come from the model. You do not need to dictate them.
- **Minimal.** One bubble, one tap to start, one tap to stop. You can drag the bubble anywhere; it
  keeps its position.
- **Live waveform.** While you dictate, the bubble shows bars that move with your voice, so you can see
  that the microphone hears you.
- **Small and fast.** A 37 MB INT4 model. On a mid-range phone it loads in under a second and runs
  about 13 times faster than real time.

## How it works

```mermaid
flowchart LR
    A[Text field gets focus<br/>or keyboard opens] --> B[Bubble appears]
    B -->|tap| C[AudioRecord<br/>16 kHz mono float]
    C --> D[tinyasr session<br/>streaming Zipformer + VAD]
    D -->|partial| E[Provisional words<br/>rewritten in place]
    D -->|commit| F[Final words<br/>stay in the field]
```

| Layer | Component | Notes |
| --- | --- | --- |
| UI | `DictationService` (accessibility service) | Draws the bubble as an accessibility overlay. No "draw over other apps" permission. |
| Input | `InputMethod.commitText` | Android 13+ accessibility input method. Types like a keyboard, so it also works in terminals and custom editors. |
| Input (fallback) | `ACTION_SET_TEXT`, then clipboard paste | For standard fields when no input connection is active. |
| Live text | `LiveText` | Keeps final words and rewrites only the provisional part that changed, so a growing sentence is mostly appended. |
| Audio | `AudioRecord`, `VOICE_RECOGNITION` source | Fed to the recognizer in chunks of the model's native size. |
| Bridge | `jni.c` | Thin JNI layer over the tinyasr C API. Pins the recognizer thread to the big CPU cores. |
| Engine | [tinyasr](https://github.com/dkaraush/tinyasr) (Rust, vendored) | Streaming Zipformer with end-of-turn detection and Silero VAD. Picks NEON, `dotprod` or `i8mm` kernels at run time. A sentence ends 0.48 s after a pause when the model hears its end, and after 1.6 s of silence in any case. |
| Model | `en-es-it-pt` TinyASR pack | Recognition runs with language `es`. |

## Performance

Measured on a Samsung Galaxy A54 (Exynos 1380, Android 16):

| Metric | Value |
| --- | --- |
| Model load (cold) | ~0.7 s |
| Processing time for 320 ms of audio | ~25 ms (about 13x real time) |
| APK size (arm64-v8a) | ~43 MB |

TinyASR reports a Spanish word error rate of 4.9 % on FLEURS and 6.4 % on Common Voice 17.

## Requirements

- An arm64 Android device with Android 10 (API 29) or later. Android 13+ is recommended: it adds
  input through the input connection, which terminal apps need.
- To build:
  - JDK 21 (a JRE is not enough; Gradle finds a local JDK 21 automatically)
  - Android SDK with platform 36 and NDK `29.0.14206865`
  - Rust with the Android target: `rustup target add aarch64-linux-android`

## Build

```sh
git clone https://github.com/enruben/dictado.git
cd dictado
./gradlew assembleRelease
```

The build does two extra steps on its own:

1. It compiles `third_party/tinyasr` with `cargo` for `aarch64-linux-android`, using the NDK's clang.
2. It downloads the model files from Hugging Face at a pinned revision. It checks their SHA-256 and
   unpacks them into the APK assets. This happens only once.

### Signing

Release builds use your own key when these Gradle properties are set outside the repository, for example
in `~/.gradle/gradle.properties`:

```properties
dictado.storeFile=/path/to/release.jks
dictado.storePassword=...
dictado.keyAlias=...
dictado.keyPassword=...
```

Without them, the release APK is signed with your local debug key, so it still installs.

The APKs on the [releases page](https://github.com/enruben/dictado/releases) are signed with the Dictado
release key. Its certificate SHA-256 fingerprint is:

```
30:F4:4A:AB:F9:53:58:1C:7F:73:8E:42:23:0C:3A:FB:DA:0D:40:AE:F9:2F:BE:A7:32:6F:CA:ED:9E:33:34:5D
```

Check it with `apksigner verify --print-certs dictado-<version>.apk`.

## Install and set up

Download `dictado-<version>.apk` from the [latest release](https://github.com/enruben/dictado/releases/latest)
and open it on the phone, or install your own build:

```sh
adb install -r app/build/outputs/apk/release/app-release.apk
```

Android 13 and later may block the accessibility switch for apps installed from a browser. If the switch
is greyed out, open *Settings > Apps > Dictado*, tap the three-dot menu, and choose *Allow restricted settings*.

Then open **Dictado** on the phone (the interface is in Spanish):

1. Tap **Permitir micrófono** (allow microphone) and accept.
2. Tap **Activar la burbuja** (enable the bubble) and turn on **Dictado** under *Accessibility*.

You can also do both from a computer:

```sh
adb shell pm grant app.dictado android.permission.RECORD_AUDIO
adb shell settings put secure enabled_accessibility_services app.dictado/app.dictado.DictationService
```

The second command replaces the list of active accessibility services. If you use others, add
`app.dictado/app.dictado.DictationService` to the existing value, separated by `:`.

## Usage

| Bubble | Meaning |
| --- | --- |
| Blue | Ready. Tap to start dictating. |
| Red, pulsing with your voice | Recording. Tap to stop. |
| Grey | Loading the model or finishing the last sentence. |

The bubble appears when a text field has focus or the keyboard is open, and hides when neither is
true. Drag it to move it.

## Project layout

```
app/
  build.gradle.kts            Android build, cargo build of tinyasr, model download
  src/main/
    cpp/jni.c                 JNI bridge to the tinyasr C API
    java/app/dictado/
      Asr.kt                  Model loading and native calls on one pinned thread
      DictationService.kt     Bubble, recording and text insertion
      LiveText.kt             Final and provisional text in the field
      MainActivity.kt         Setup screen and test field
    res/xml/accessibility_service.xml
third_party/tinyasr/          Vendored tinyasr source (Rust), one small patch (see UPSTREAM.md)
```

## Configuration

- **Language.** `Asr.LANG` selects the language. The bundled model also recognizes English
  (`en`), Italian (`it`) and Portuguese (`pt`). For other languages, choose another pack from the
  [TinyASR model list](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models) and change
  `fetchModels` in `app/build.gradle.kts` and the asset name in `Asr.kt`.
- **CPU threads.** `jni.c` uses the big cores, up to four threads.

## Limitations

- arm64-v8a only.
- One language for each build. It does not detect the language automatically.
- The app must stay enabled as an accessibility service. Some apps block accessibility input in
  sensitive fields, such as password fields.

## Credits

- [tinyasr](https://github.com/dkaraush/tinyasr) and the
  [TinyASR models](https://huggingface.co/TelegramMessenger/TinyASR), Apache License 2.0.
- [Silero VAD](https://github.com/snakers4/silero-vad), MIT License.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
