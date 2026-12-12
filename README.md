# Prompter

A teleprompter for filming talking-head videos on a phone's front camera. The script sits
right under the lens, the text follows your voice (or scrolls at a set speed), and each
take is trimmed and saved to the gallery.

There are two versions. Both have no accounts, no server, no ads and no tracking.

| | Android app | iPhone web app |
|---|---|---|
| Where | `android/` (Kotlin, Jetpack Compose, Camera2, Media3) | `web/` (plain HTML/CSS/JS, installable PWA) |
| Get it | APK built by GitHub Actions | https://andriusfitnese.github.io/prompter/ |

## Install the Android app

1. Open the repository's **Actions** tab, choose the latest green **Android APK** run and
   download the **prompter-apk** artifact (a zip containing `prompter-1.0.N.apk`).
   From a PC with `gh`:
   ```powershell
   gh run download --repo andriusfitnese/prompter --name prompter-apk
   ```
2. Copy the APK to the phone (USB, Google Drive or Telegram to yourself all work) and tap it.
3. The first time, Android asks to allow installs from that app (Files, Drive, Chrome…).
   Tap **Settings** and turn on **Allow from this source**, go back and tap **Install**.
4. Open Prompter and allow the camera and microphone.

**Updating:** install the newer APK the same way, over the old one. Scripts and settings
are kept. This only works while every build is signed with the same key (see
[docs/release-key.md](docs/release-key.md)).

**Optional, over USB:** with Google's [platform-tools](https://developer.android.com/tools/releases/platform-tools)
(adb) and USB debugging on, run `adb install -r prompter-1.0.N.apk`. Nothing depends on it.

## Open the web app on an iPhone

1. In **Safari**, open https://andriusfitnese.github.io/prompter/
2. Tap the **Share** button, then **Add to Home Screen**, then **Add**.
3. Open Prompter from the home screen icon (not from Safari). It runs full screen and
   works offline after the first load. Allow the camera and microphone when asked.

**Updates:** they arrive by themselves. When a new version has been published, the app
picks it up the next time it's opened with a connection and reloads once on the home
screen. The version number is at the bottom of the settings.

**Saving videos:** after trimming, tap **Save to Photos** and choose **Save Video** in the
share sheet. (Safari only lets a page save to Photos through the share sheet.)

## How it works

- **Scripts:** a blank line starts a new take (hook 1, hook 2, body, CTA…). Scripts are kept
  on the phone. On Android, share text from any app to Prompter to start a script. On
  iPhone, paste it in.
- **Recording:** a full-screen front camera with three lines of the script right under the
  lens: the line just read (faded), the current line with the current word highlighted,
  and the next line. Tap the upper half of the text to go back a line, the lower half to go
  forward. In set-speed mode, tapping the line being read pauses and resumes.
- **Review:** after each take, the start and end handles are already placed just before
  your first word and just after your last, using the audio level. Drag them over the
  filmstrip and waveform, nudge them a frame at a time, preview, then **Save** or **Redo**.
  The take is kept until it has been saved, so a failed trim or save never loses it.

### Listening while recording

Most phones let only one thing use the microphone. If the recorder and the speech
recogniser each open it, one of them goes silent. So Prompter opens the microphone
**once** and gives a copy of the audio to the recogniser:

```
                      ┌─► AAC encoder (48 kHz, 192 kbps) ─► MP4 file
microphone ─► app ────┤
                      └─► 16 kHz copy ─► bounded queue ─► recogniser ─► follower
```

The recorder never waits for the recogniser: if the recogniser falls behind, its queue
drops old audio, and the recording carries on untouched. If recognition fails, or hears
nothing for 8 seconds while you're clearly talking, the prompt switches to set speed with
a short note and the take keeps recording.

The **follower** matches the last few words heard against the script just ahead of where
you are. It only moves forward, at most 12 words at a time. A single common word never
pulls it far ahead. It copes with stumbles, repeated or skipped words, ad-libs and word
endings (including Lithuanian ones). The same logic is in `web/js/core` and
`android/core`, and both are tested against the same cases in `shared/test-vectors`.

## Where the two versions differ

| | Android | iPhone web app |
|---|---|---|
| Camera and recording | Camera2 at 1920×1080, 30 fps, H.264 at 16 Mbps, AAC 192 kbps, encoded by the app | Safari's MediaRecorder at up to 1920×1080, H.264 (about 12 Mbps), AAC |
| Voice following, English | Built-in Vosk model, fully offline | Vosk compiled to WebAssembly, downloaded once (about 40 MB) and then offline. **Experimental on iPhone**, so set speed is the default there |
| Voice following, Lithuanian | Android 13+: the phone's own recogniser, fed the app's audio (offline if the phone has the Lithuanian pack). Older Android: set speed | Set speed only (see below) |
| Trimming | Media3 Transformer: only the frames from the start handle to the next keyframe are re-encoded; the rest is copied | WebCodecs and mediabunny: the same smart cut. Without WebCodecs (iOS before 16.4) it cuts at the nearest keyframe before the start |
| Saving | Straight into Movies/Prompter in the gallery | Share sheet → Save Video (to Photos) |
| Share text in | Yes (Android share menu) | No (paste instead) |

**Lithuanian offline:** there's no small offline Lithuanian speech model for Vosk. The only
offline Lithuanian models found are about 1 GB, too big for a phone app or a web page. So:
on Android 13+ Lithuanian uses the phone's own recogniser through the same shared-mic
pipe (on-device when Google's Lithuanian speech pack is installed, otherwise Google's
online recogniser). On older Android and on iPhone, Lithuanian uses set speed. On iPhone,
Safari can't run its own recogniser while the page is recording: a second microphone user
silences the first.

## Repository

```
android/            Android app (Gradle; built only in GitHub Actions)
  core/             shared logic in plain Kotlin, unit tested
  app/              the app: camera/, record/, speech/, trim/, save/, ui/, data/
  speechcheck/      CI test: real Vosk recogniser + follower on synthesised speech
web/                web app (no build step); web/js/core is the shared logic
shared/test-vectors JSON cases that both versions' tests run
reference/          the original prototype
docs/               signing key, phone checklists
.github/workflows/  android.yml (tests + signed APK), web.yml (tests + GitHub Pages)
```

**Builds:** every push to `main` runs both workflows. `android.yml` runs the unit tests and a
speech check (desktop Vosk listens to espeak-ng speech, with a pause and an ad-lib, and the
follower must track it), then builds and signs the APK. `web.yml` runs the web tests and
publishes `web/` to GitHub Pages together with the speech model.

```powershell
gh run list --repo andriusfitnese/prompter
```

```powershell
gh run view --repo andriusfitnese/prompter --log-failed
```

**Web app on a PC:** run `node tools/serve.mjs` and open http://localhost:8080. Add `?demo`
to use a test pattern instead of the camera. Run the tests with `npm test` in `web/`.

**Phone checks:** [docs/checklist-android.md](docs/checklist-android.md) and
[docs/checklist-iphone.md](docs/checklist-iphone.md).

**Diagnostics:** Android has a Diagnostics section at the bottom of the settings. It shows
the camera size and clock, which recogniser ran, and how each trim was done. Include it
when reporting a problem.
