# Sound Recorder

A small, focused Android voice recorder. It does one thing well: capture clean,
long recordings and keep them where you can find them again.

Built with Kotlin and Jetpack Compose, targeting Android 13 (API 33) and above.

## Features

- **Record, pause, resume, stop.** Pause is real: the audio is written as one
  continuous file, with the paused span left out.
- **Records in the background.** A foreground service of type `microphone` keeps
  the recording running when you leave the app, with pause/resume/stop controls
  in the notification.
- **Built for long recordings.** Audio is streamed straight into the final file,
  so length is limited by free storage, not by memory. Roughly 86 MB per hour.
- **Your recordings, in the usual place.** Files land in `Music/SoundRecorder/`
  and appear in the system Files app and any music player. No lock-in, no
  database of its own.
- **Trim without re-encoding.** Pick a start and end point and save the cut as a
  new file. The samples are copied, not re-encoded, so there is no quality loss
  and the cut takes a second even on a two-hour recording. The original stays.
- **Play, rename, share, delete** from a single list, newest first.
- **Light and dark themes.** Follows the system by default, or pick Light or Dark
  from the app bar; the choice is remembered.

## File format: M4A (AAC-LC in an MP4 container)

Recordings are saved as `.m4a` — AAC Low Complexity audio at 48 kHz, 192 kbit/s.

That combination was chosen over the alternatives for these reasons:

| Format | Verdict |
| --- | --- |
| **AAC-LC in MP4 (`.m4a`)** | **Chosen.** Transparent quality for speech and music at 192 kbit/s, roughly a quarter the size of CD-quality WAV, playable on Android, iOS, Windows, macOS, browsers and every editor worth using. Natively encoded by `MediaRecorder` in hardware, so a two-hour recording costs almost no battery. |
| PCM WAV | Lossless, but ~635 MB per hour and no metadata or seek index. Fine for studio work, wasteful for a voice recorder. |
| MP3 | Universally playable but a generation behind on quality per bit, and no encoder ships in the Android platform — it would mean bundling a library. |
| Opus / Ogg | Excellent quality per bit, but weaker support outside browsers and Linux (iOS and several editors need extra code) and `.opus` files confuse some share targets. |
| AMR / 3GP | Legacy telephony formats: 8–16 kHz, noticeably muffled. Only worth it for the smallest possible files. |

At 192 kbit/s a one-hour recording is about 86 MB, and quality stays high enough
for music as well as speech. `MediaRecorder` writes mono AAC-LC, which is what
microphone capture is anyway.

## Build

Requirements: JDK 17 or newer, Android SDK with the **Android 17 (API 37.2)**
platform and build-tools 36.0.0, and Android Studio (or a working Gradle install).
The current AndroidX/Compose libraries require `compileSdk 37` with
`compileSdkMinor = 2`; `targetSdk` stays at 36, which is what Google Play
requires for new apps.

```bash
git clone https://github.com/marcuspage5715/sound-recorder.git
cd sound-recorder
./gradlew assembleDebug          # APK at app/build/outputs/apk/debug/
./gradlew installDebug           # install on a connected device
```

Set `ANDROID_HOME` (or add `sdk.dir` to `local.properties`) if Gradle cannot find
the SDK.

## Architecture

```
app/src/main/java/com/marcuspage/soundrecorder/
├── MainActivity.kt              Single activity, hosts the Compose tree
├── audio/
│   ├── RecorderEngine.kt        MediaRecorder wrapper + StateFlow of recording state
│   ├── RecorderService.kt       Foreground service (type: microphone) + notification
│   ├── PlaybackController.kt    MediaPlayer wrapper for playback and progress
│   └── AudioTrimmer.kt          Lossless cut via MediaExtractor + MediaMuxer
├── data/
│   ├── RecordingsRepository.kt  MediaStore read/write, pending-row recording
│   ├── SettingsStore.kt         Theme preference
│   └── ThemeMode.kt
├── ui/
│   ├── RecorderScreen.kt        The whole UI
│   ├── TrimDialog.kt            Start/end range picker
│   ├── RecorderViewModel.kt     State holder
│   └── theme/Theme.kt           Material 3 light and dark colour schemes
└── util/Formatters.kt           Duration, size and date formatting
```

`RecorderEngine` is a process-wide singleton: the service and the activity read
the same `StateFlow`, so rotating the device or leaving and re-entering the app
never loses the recording or the timer.

## Permissions

| Permission | Why |
| --- | --- |
| `RECORD_AUDIO` | Capture from the microphone. Requested the first time you tap record. |
| `POST_NOTIFICATIONS` | Show the ongoing recording notification (required from Android 13). |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | Keep recording while the app is in the background. |

Nothing leaves the device. There is no analytics, no network permission in the
manifest, and recordings are only shared when you explicitly share them.

## Platform behaviour worth knowing

- Recording starts only from the visible app. Android 14+ does not allow an app
  to start a `microphone` foreground service from the background, so the service
  is always started by the activity, and the microphone permission is checked
  before the service is created.
- While recording, the MediaStore row is marked `IS_PENDING`, which hides the
  in-progress file from other apps. It is published when you stop.
- A recording shorter than about a second produces no usable audio;
  `MediaRecorder.stop()` throws in that case and the empty file is deleted
  rather than left in your library.

## Battery

Recording a three-hour meeting should not cost more than it has to:

- The work happens in a foreground service, which is how Android expects a
  recorder to stay alive. No `PARTIAL_WAKE_LOCK` is taken and the `WAKE_LOCK`
  permission is not even declared — an active audio capture already keeps the
  CPU awake, so a wake lock would only be redundant.
- The notification is refreshed at most once per second, not on every level
  meter tick, so a long meeting does not generate thousands of notification
  updates.
- The service is `START_NOT_STICKY`. If Android stops it, it does not restart
  itself in the background; whatever was captured is saved on the way out.
- Encoding is done in hardware by the platform's AAC encoder, and the UI holds
  no wakelock or timer of its own.

## Licence

MIT. See [LICENSE](LICENSE).
