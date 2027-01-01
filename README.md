# Excellence (EX)

A personal AI companion for Android, built phone-only: native Kotlin, no heavy
on-device ML, no heavy animations. Runs on Android 9 (API 28) and Android 11
(API 30+).

- **Package:** `com.excellence.assistant`
- **Brain:** Gemini API (model configurable, default `gemini-2.5-flash`), API key
  entered in-app and stored encrypted with Android Keystore — never hardcoded,
  never committed, never sent anywhere except Google's API.
- **Overlay:** draggable bubble over other apps; tap opens the EX card, long
  press pauses watching. The bubble pulses in Coach mode when a local stuck
  signal fires — it never opens by itself.
- **Screen understanding:** one frame via `AccessibilityService.takeScreenshot`
  (API 30+) or MediaProjection + VirtualDisplay + ImageReader (API 28–29),
  combined with the accessibility screen text and current app, sent to Gemini
  vision.
- **Memory/tasks/notes/chat:** Room database on device.
- **WhatsApp assistant:** drafts replies in your tone from incoming
  notifications. Send only through the notification's RemoteInput after you tap
  Send. Never auto-sends, skips groups unless enabled, ignores OTP/bank alerts.
- **Gallery search:** indexes photos in small, pausable background batches
  (thumbnail → Gemini caption + keywords → Room), then ranks your words against
  captions and keywords.
- **Safety:** banking/password/OTP apps and fields are never captured or sent;
  clear-memory button; stop-watching button stops overlay, capture and
  accessibility processing.

## Build

GitHub Actions (`.github/workflows/build.yml`): JDK 17, `chmod +x gradlew`,
`./gradlew assembleDebug`, uploads the artifact `EX-debug`
(`app/build/outputs/apk/debug/app-debug.apk`).

Local: `./gradlew assembleDebug` (JDK 17 required).

## Permissions to grant (in order)

1. Overlay (draw over apps) — bubble + cards.
2. Accessibility — screen text + screenshot + stuck signals.
3. Notification access — WhatsApp reply drafts.
4. Photos — gallery indexing.
5. Contacts — dial by name.
6. Microphone — voice input.

Then set the Gemini API key in Settings → Set key, pick model/mode, and test
with **Test AI**.

## Phase 2 (scaffold only)

`phase2/` contains interfaces and TODOs for: approved tap/swipe/type actions,
Google Calendar, Gmail, flyer template filling, and the automatic morning
brief. None of it runs in Phase 1.
