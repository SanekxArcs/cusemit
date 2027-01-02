# Cusemit

A fullscreen clock for everyday use, including Android PWA installation.

## Customize

The side rail opens AMOLED, Background, Clock, Display, and Positioning panels. Changes apply immediately and save on this device. Timers and About use the same controls.

- **Automatic positioning** measures the visible ink of each glyph, fits both viewport dimensions, and includes seconds, AM/PM, labels, outlines, and pixel-shift clearance. Edge spacing is measured in CSS pixels inside device safe areas. Rotation swaps the available dimensions before fitting.
- **Manual** retains independent scale and X/Y offsets. **Floating** supports dragging, two-finger resizing/rotation, and sliders. Changing modes retains the other mode's values.
- **Fonts** can be previewed with the arrows or collection list. Add a Google Fonts family by name and save it offline. A saved indicator requires cached CSS metadata and every downloaded font file; browser storage clearing or eviction can remove saved files.
- **Backgrounds** include solid colors, gradients, local images, and texture overlays. AMOLED always uses a black base and hides base-color controls; optional textures/images still light pixels. Uploads are resized and stored locally.
- **Display** contains time format, seconds, colon pulse, digit animation, rotation, fullscreen, auto-hide, and labels. Timer and AM/PM labels take priority at a shared position.

## Syncing settings between devices

About holds a sync panel backed by [Convex](https://convex.dev). Pressing **Create a sync code** stores this device's appearance settings under an eight-character code; entering that code on another device downloads them. Both devices then share the slot and can upload or download from it.

Nothing transfers on its own. There is no polling, no subscription, and no connection held open — the app talks to Convex only while an Upload or Download button is being pressed, and Upload is disabled unless the syncable settings actually changed since the last sync.

**AMOLED**, **Background**, **Clock**, and **Display** settings travel, along with saved fonts, custom colors and the Gemini API key. **Positioning**, the uploaded background image and its framing, and timers with their full-screen view stay on each device, because a wall tablet and a phone share a look rather than a layout. `src/lib/syncableSettings.ts` holds the exact key list; a device on an older build ignores keys it does not know and keeps its own value for anything the payload omits.

Each upload bumps a revision. If another device uploaded since this one last synced, the upload is refused and the panel offers a download or a deliberate replace, so a stale device cannot quietly overwrite newer settings. A code is the whole credential — anyone holding it can read and write that slot — so treat it like a shared password and disconnect when done.

### Setting it up

```sh
npx convex dev          # provisions a deployment, writes .env.local, watches convex/
```

`convex/schema.ts` and `convex/settings.ts` hold the backend; `convex/_generated` is codegen and should not be edited. Copy `.env.example` to `.env` and fill in `CONVEX_DEPLOY_KEY` to deploy. Production builds need `VITE_CONVEX_URL` at build time, either from the host's environment variables or by wrapping the build: `npx convex deploy --cmd 'npm run build'`. Without that variable the sync panel reports that sync is unavailable and the rest of the app works unchanged.

Existing settings and timer configuration use the original localStorage key. New installs and migrated settings default to automatic fit; prior manual values remain available. Countdown timer runtime is not persisted across reloads.

## Development

```sh
npm install
npm run dev      # the app
npm run convex   # in a second terminal, to work on convex/
```

## Full-screen timers

Swipe left on the clock (or press the right arrow) to see a running timer across the whole screen with its name, and right to go back. Each timer that is running or paused midway gets a page; a finished timer hands the screen back to the clock. The dots, Pause and Reset hide with the other controls. Floating clocks and timers keep their own dragging.

**Timers → Full screen** holds the settings: all active timers or only the one that ends first, opening by itself when a timer starts, hiding those timers on the clock page, the name's position and size, the time of day beside the timer, a progress bar, hiding empty hours, and the transition. **Auto-scroll** shows the clock and the timers in turn, 5 seconds each unless changed, and waits while a panel is open, an alarm rings or a command is being spoken.

## Voice timers

Open **Voice settings**, paste your own Google AI Studio API key and choose **Check key**. Once verified, the microphone appears separately in the bottom-left corner while online. It hides with the sidebar after 10 seconds of inactivity (when auto-hide is enabled), but stays visible during recording/processing. Choose **Hold to talk** to record while pressing and release to send, or leave it off to tap once to start; the recording ends after 2 seconds of silence (**Stop on silence**, 1 to 5 seconds or off) or on a second tap. If nothing is said for 5 seconds the microphone closes and nothing is sent. Live microphone waves appear above the button, followed by a processing spinner. A successful creation command immediately creates and starts its timer, without a confirmation step. The dark notification shows the timer name and duration/target, with **Undo** for 10 seconds to remove only that timer.

Say **“cancel last timer”** to remove the most recently added timer still present (including manually created timers), or **“cancel all timers”** to remove every timer. Both work through the microphone button and hands-free mode, in Ukrainian, Polish and English. Cancellation stops affected alarms and offers **Undo** for 10 seconds, restoring original settings, order, custom sounds and running/paused duration progress frozen at cancellation. Absolute-time timers retain their original target time. Named or ambiguous cancellation requests are not supported yet.

Examples: “Set a tea timer for 5 minutes”, “Set a timer for 30 seconds”, “Set a timer for 18:30”, “Постав таймер на 10 хвилин”, or “Ustaw minutnik na 5 minut”. The parser is instructed to understand Ukrainian, Polish and English. Clock-time requests use the device timezone and the next occurrence unless a date is explicitly given; ambiguous commands are rejected. Durations support seconds, pause and reset; target-date timers count down automatically through the existing alarm flow.

Before upload, the browser decodes each recording and repackages its active audio channel as a complete 16 kHz mono PCM WAV. Empty, corrupt, digitally silent or very short recordings get a local microphone/recording error without using Gemini quota. Quiet audio is not treated as silence. A timer name is optional: a valid timer with no model-supplied name uses “Timer”. If speech was transcribed but the time is unclear, the notification shows what Gemini heard instead of claiming the microphone heard nothing.

The feature calls `gemini-3.5-flash-lite` directly from the browser using audio input and a structured JSON response. Google currently lists free-tier input/output for this model, subject to project quotas, model access and regional availability. A key attached to a billed project can incur charges; the app cannot enforce a free-only billing policy. See Google's [model documentation](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite), [pricing/data-use terms](https://ai.google.dev/gemini-api/docs/pricing) and [API key setup](https://aistudio.google.com/apikey).

**Privacy:** the key is saved immediately in this browser’s localStorage and included in manual settings sync. Browser storage is not encrypted and sync is not end-to-end encrypted: anyone with the sync code can retrieve or replace the key. Keep the code private. **Forget key** removes the local copy; upload changes to remove the synced copy, then download on other devices to clear theirs. Disconnecting does not delete the remote copy. Older payloads without a key preserve this device’s key. The key is never placed in URLs, logs or server environment variables. Each user supplies their own key; never ship a shared key in a frontend build. Restrict your key to the Gemini API and your site's HTTP referrers where supported. Audio is sent to Google only after recording is stopped (including the automatic 15-second limit); no audio/transcript is persisted locally. Google may use free-tier content to improve its products. The timer name and timer settings are saved normally.

Requires internet, microphone permission, and a browser with MediaRecorder on HTTPS or localhost. The recording-mode preference is stored only on this device; the saved key is automatically checked after reload, reconnecting and importing a key. These checks never record audio. Going offline, Cancel, Escape, opening settings/timers, losing window focus or hiding the tab stops the microphone and aborts in-flight interpretation; pending permissions and stale responses cannot create timers. Recordings are limited to 15 seconds / 8 MiB; requests time out after 30 seconds. Quota, key/access, connection and interpretation errors do not change existing timers. Push-to-talk is the default; optional hands-free listening is described below. This is not a safety-critical alarm service.

## Hands-free timers (experimental)

1. Open **Voice settings**, save and verify your Gemini key. No separate wake-word account or API key is needed.
2. Choose **Hey Clock** (recommended), **Computer**, or **One Plus**. Presets use the bundled English model and pre-tokenized phrase text; no voice-example recording, training or model import is required. Say the wake phrase in English; the command can use a language understood by Gemini.
3. Enable **Hands-free listening** and close settings. The first start loads about 21 MB of runtime/model assets; allow up to 90 seconds on a slow connection. Say the wake phrase, wait for the short cue, then speak your timer command. After **1.5 seconds of silence**, Gemini interprets it, the timer starts automatically and the **Undo** toast appears. Voice-created timers auto-delete after finishing. Say “with sound” to request a chime or “without sound” for silence; an unspecified sound preference keeps the normal chime. Silence is adjustable from 1 to 3 seconds. **Turn off after silence** switches listening off once the room has been quiet for 15 minutes (1 minute to 1 hour, or never); steady background noise counts as quiet.

Waiting audio is processed locally by **sherpa-onnx** in a dedicated worker, never sent to Gemini or stored. Only the post-activation command is retained in memory and uploaded to Gemini. The microphone remains open while armed. An energy/noise-floor detector ends capture; it is not speaker identification or a neural VAD. Noise can trigger false wakes or delay sending. Commands have a 15-second cap; no sustained sound after 5 seconds is discarded without Gemini. The microphone button can start/send a command on the same stream.

With auto-hide enabled, the bottom-left microphone and Stop hide alongside the side controls while waiting; a screen tap, touch, pointer movement or keyboard input reveals them again without stopping hands-free listening. Recording and processing keep controls available. A quiet bottom-center hint shows the selected wake phrase; recording opens a centered waveform capsule and interpretation shows a spinner in the same place. Stop, Escape, offline, focus loss, hidden/leaving page, and microphone/engine errors stop listening and cancel pending results. Opening settings/timers pauses listening; closing them resumes it while enabled. Reloading requires explicit opt-in. Daily maintenance reload is deferred while enabled or processing. Background/locked-screen operation is not guaranteed.

Runtime and model files are self-hosted, loaded only after opt-in, and excluded from app-shell precache. There are no wake-word license-server requests. Phrase/silence preferences stay on this device; legacy Picovoice credentials and .ppn models are removed from localStorage on migration. Requires HTTPS/localhost, microphone permission, Web Audio, workers and a modern WebAssembly SIMD-capable browser. The worker is single-threaded (no cross-origin isolation requirement). Models add CPU/memory cost; old Android phones may be slow or unsupported. Audio backlog is bounded and stops the session instead of building an unbounded queue. All runtime/model versions, source URLs, SHA256 archive hashes and licensing are in public/voice/sherpa/NOTICE.md and LICENSE.

Tests cover actual WASM/model initialization, a bundled upstream speech sample, silence timing, cancellation, resource cleanup, credential migration, repeated commands and timer/Undo flow. App flow tests use synthetic PCM and mocked wake/Gemini events. These do not establish recognition accuracy for the preset phrases, or physical OnePlus/all-day performance. Try **Hey Clock** on the target device first.

## All-day displays and recovery

Clock updates have a single lifecycle-aware owner. The clock immediately re-reads the device time on visibility/focus, page restoration and browser resume; a five-second watchdog restarts a ticker that stopped delivering updates. Recovery rebuilds animated digits without reloading the page or resetting running countdowns. Screen wake locks are reacquired after a system release while visible, with a one-second retry after release and a 30-second backoff if the browser refuses a request. Hidden/frozen pages release their lock and stop clock ticks until resumed.

This cannot force Android to run a fully suspended or killed browser process, prevent every GPU/compositor failure, or bypass OS power policies. A screen wake lock keeps the display on; it is not a CPU/system wake lock. Recovery applies once JavaScript is allowed to run again. See Chrome's [page lifecycle documentation](https://developer.chrome.com/docs/web-platform/page-lifecycle-api) and [screen wake lock documentation](https://developer.chrome.com/docs/capabilities/web-apis/wake-lock). A physical-device all-day soak test is still needed for device-specific failures, especially on older Android phones. The existing daily 04:00 reload remains separate and is deferred while countdowns run, a voice command is busy or hands-free listening is enabled.

## Validation

```sh
npm run build
npm test
```

Tests use installed Chrome and a local production preview, and require internet for the initial Google Fonts downloads. They check actual screenshot pixel boundaries across fonts, portrait/landscape, rotations and labels; settings persistence; timers; image import; and offline reload with a saved font and image. Offline behavior is tested against the production build because service workers are not registered in development.

A production build creates a versioned service worker with the complete app shell. The saved-font cache survives app updates. An update prompt lets the user choose when to reload.

A physical Android device is still needed to verify system-controlled fullscreen, browser chrome, display cutouts, wake lock, and multi-touch behavior on that device.

## SEO and link previews

The canonical site is `https://cusemit.o-d.dev/`. Initial HTML includes the page title, description, canonical URL, Open Graph and Twitter metadata, and WebApplication structured data. `public/robots.txt` and `public/sitemap.xml` use the same domain.

`/api/og` is a Vercel Node.js function returning a 1200 × 630 PNG with the UTC time and date at generation. It runs only when the image is requested; the CDN can reuse it for 60 seconds. Social platforms cache link previews independently, so an existing shared image does not tick or necessarily refresh every minute. The image cannot read a visitor's local clock settings or timezone.

The same endpoint works with `npm run dev` and `npm run preview`. Static hosting alone cannot run it. Deploy this repository to Vercel with its root `api/` directory, not only `dist/`. The generated static `public/og-image.png` is a fallback if rendering fails. The service worker excludes API requests so image navigation cannot return cached app HTML.

The image renderer is pinned to `@vercel/og` 0.8.6: version 1.0.2 failed during native Node ESM initialization (`Dynamic require of "fs" is not supported`). No remote fonts or images are fetched when rendering a card.

## Android app

`android/` holds a native Android version (Kotlin and Jetpack Compose, no WebView) with the same features: the clock and its styling, backgrounds, brightness curves, AMOLED protection, timers with alarms, voice and hands-free timers, and sync codes that work in both directions with the web app.

Only the Android app can also understand commands without the internet. **Voice → Speech recognition** offers Gemini as on the web, or a model that is downloaded once and then runs on the device through sherpa-onnx:

| | Download | Needs | Model |
| --- | --- | --- | --- |
| Light | 107 MB | any supported device | [NeMo FastConformer transducer](https://catalog.ngc.nvidia.com/orgs/nvidia/teams/nemo/models/stt_multilingual_fastconformer_hybrid_large_pc), int8, under the NGC Terms of Use |
| Accurate | 671 MB | 64-bit, 6 GB of memory | [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3), int8, CC-BY-4.0 |

The models are not part of this repository or the APK; the app fetches them from sherpa-onnx's GitHub release and Hugging Face and checks their SHA-256. A command is read until two readings agree, and `SpokenTimer.kt` turns the transcript into a command, in English, Polish and Ukrainian. Offline it knows today, tomorrow and the day after, but not other dates.

```sh
cd android
./gradlew :app:assembleDebug          # APK in app/build/outputs/apk/debug
./gradlew :app:connectedDebugAndroidTest   # smoke tests on a connected device or emulator
```

- Needs JDK 17 or newer and the Android SDK (platform 37). Opening `android/` in Android Studio sets both up.
- The first build downloads the sherpa-onnx runtime (49 MB, checked against a pinned SHA-256). The wake-word model is copied from `public/voice/sherpa`.
- Sync uses `VITE_CONVEX_URL` from `.env.local`, or `-PconvexUrl=...`. Without it the app builds with sync switched off.
- `node android/scripts/generate.mjs` regenerates the icons and color palette from `lucide-react` and `tailwindcss`.
- Installed builds update themselves from About → Updates. Releases come from `android-vX.Y.Z` tags, built and signed by `.github/workflows/android.yml`; the steps are in `android/AGENTS.md`.

### Baby monitor

Android only. One device stays in the baby's room and another listens to it over the same Wi-Fi: live sound, camera picture, and "Hold to talk" back.

1. In the baby's room: **Baby → Use this device as the monitor**. It shows a code.
2. On the parent's phone: **Baby → Pair with …**, enter the code once, then **Watch**.

- Sound and picture go straight between the devices over TLS (port 8767), never through the internet. The code proves both ends to each other and pins the monitor's certificate; **New code** locks out every paired phone.
- The microphone and camera run only while a phone is connected, and the clock shows who is. The camera runs only while the picture is on the parent's screen.
- Both ends are foreground services and go on with the screen off. After the baby's device restarts, open Cusemit there once.
- The parent's phone reconnects by itself and sounds an alarm after 15 seconds without sound. The camera has no night vision.
- Settings and pairings are not synced or backed up. The code is in `android/app/src/main/java/dev/od/cusemit/monitor`; `MonitorTest` runs both ends on one device.
