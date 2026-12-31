# தமிழ் குரல் (Tamil Voice) — Offline Android Speech-to-Text

A privacy-first, **100% offline** Android app that listens to Tamil speech and transcribes it in real time using [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) (`ta-te-kn-ml.tzf`, INT4 Zipformer).

## Download APK

- **Direct Download**: [`TamilVoice-v1.0.0-debug.apk`](https://github.com/athnexofficial/TamilVoice/raw/main/apk/TamilVoice-v1.0.0-debug.apk) (61 MB, Android 7.0+, `arm64-v8a` / `armeabi-v7a` / `x86_64`)

## Zero Internet Guarantee

- `AndroidManifest.xml` declares **only** `android.permission.RECORD_AUDIO` — **no `INTERNET` permission**.
- All model files are bundled directly inside the APK (`app/src/main/assets/models/`):
  - `ta-te-kn-ml.tzf` (~41 MiB uncompressed, deflated in APK) — Dravidian quantized INT4 Zipformer pack (Tamil `ta` active)
  - `silero_vad.onnx` (~2.1 MiB) — Silero Voice Activity Detection (MIT)
  - `tinypar.tpar` (~790 KiB) — Automatic paragraph/line-break formatter
- On first launch, the app copies these files once to app-private storage (`filesDir/tinyasr_models/`) so `tinyasr_load_file` can stream tensors directly from disk with low memory usage.

## Features

- **Live Streaming Tamil Transcription**: Captures 16 kHz mono audio with `AudioRecord`, streams 100 ms chunks to TinyASR on a dedicated worker thread pinned to big CPU cores, and displays live partial words followed by second-pass refined final text with punctuation and paragraphs.
- **Offline Audio File Transcription**: Pick any local audio recording via the file icon to decode on-device (`MediaExtractor` + `MediaCodec` + linear resampler to 16 kHz mono) and transcribe to Tamil with `tinyasr_file_*`.
- **Edit, Copy, Share & Save**: Edit transcripts directly, copy to clipboard, share via Android share sheet, or save to local offline notes (`filesDir/saved_notes.json`).
- **Recognition Modes**: Switch between **Balanced (`beam=4`)** for best accuracy and **Fast (`beam=1`, `low_cpu=1`)** for lower battery/CPU usage.

## Architecture

- **UI**: Kotlin + Jetpack Compose + Material 3 (warm ivory / peacock-teal light & dark themes with generous line height for Tamil vowel marks).
- **Native Bridge**: `app/src/main/cpp/tinyasr_jni.c` + `CMakeLists.txt` linking prebuilt `libtinyasr.a` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) compiled with Rust + Android NDK 27 and 16 KB page-size alignment.
- **No external runtime dependencies** inside `tinyasr`.

## Build

```bash
./gradlew assembleDebug testDebugUnitTest
```

The built APK is written to:
`app/build/outputs/apk/debug/app-debug.apk`

Install on a connected Android device with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Attribution

- Speech recognition engine & models: [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) / [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr) (Apache License 2.0)
- Voice activity detection: Silero VAD (MIT License)
