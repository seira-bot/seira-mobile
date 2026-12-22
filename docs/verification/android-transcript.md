# Android transcript presentation

With JDK 17 and the Android SDK configured, run from `android/`:

```sh
./gradlew :core:test :app:testDebugUnitTest :app:assemblePreview
```

For just the transcript regressions:

```sh
./gradlew :core:test --tests '*TranscriptPresentationTest*' \
  :app:testDebugUnitTest --tests '*TranscriptPresentationTest*' --tests '*LiveTailTest*'
```

The core suite verifies completed-turn folds at every activity level, wire
serialization, terminal patches, legacy/unfinished replies, interleaved turns,
elapsed time, and webhook parsing without changing the stored model prompt.

The app suite mounts the actual ChatScreen and Session in Robolectric using a
synthetic fleet and an isolated loopback server. It checks:

- Completed narration starts collapsed and can be expanded and collapsed.
- The final answer and webhook task remain visible while transport metadata
  stays out of the conversation. Event payloads open only on request.
- Webhook Copy selects the task; text-only Edit and retry is unavailable.
- Switching Activity to Hidden hides live reasoning but retains the working
  indicator. Full/Reduced keep reasoning available; Hidden keeps answer tokens.
- A search hit reveals its intermediate reply inside the completed-turn fold.
- Pasted-text wrappers disappear while their content stays visible. The Claude
  update card displays a loopback server refusal, then its successful retry's
  version and resend guidance; it never runs a real provider updater.

The native graphics fixture writes screenshots under
`android/app/build/outputs/transcript-screenshots/`. The checked-in
[before](assets/android-transcript/before.png),
[collapsed](assets/android-transcript/collapsed.png), and
[expanded payload](assets/android-transcript/payload-expanded.png) images
show the same synthetic conversation.

The preview APK is debug-signed with its own application ID and is written to
`android/app/build/outputs/apk/preview/app-preview.apk`. No real computer is
paired during these tests. Robolectric coverage and a successful APK build do
not establish physical-device pairing, live webhook delivery, or HTTPS behavior.

## Local evidence — 2026-09-18

- New core and Compose regressions reproduced unfolded narration, raw webhook
  metadata, and live reasoning remaining visible after selecting Hidden.
- After the fixes, all 548 core tests and 919 app tests passed, including a
  search hit in the 12th intermediate reply of a turn spanning several screens.
- The preview APK assembled successfully; its signature and separate preview
  application ID were verified with the Android SDK tools.
- Before/after screenshots from the native graphics fixture were visually
  inspected. All conversation state and HTTP responses were synthetic.

## Chat screen redesign — 2026-11-19

- `ChatDesignTest` checks the header, user bubble width, bot reply, activity
  pill, table card, approval buttons, stream caret and + sheet.
- `ChatScreenshotTest` writes `chat` and `chat-sheet` in light and dark to
  `android/app/build/design-screens/` at 390 by 844 dp. All data is synthetic.
- Robolectric has no camera, so the Camera tile does not show in the sheet image.
- Full run: 1210 app tests, 0 failed. `assembleDebug` and `lintDebug` pass.

## Place card

A bot line with `uiPlace` shows a card with the place and its path. Open shows
only where this app has the screen: for example Automations, the calendar,
Settings, Connected apps (admin pairing) and the bot's profile tabs. Any other
place, and an id that this build does not know, shows the text of the message.

- `UiPlaceTest` (`:core`) and `UiPlaceTests` (Swift) decode the field, an older
  line without it, and an unreadable value.
- `UiPlaceCardTest` (`:app`) checks the card, the steps, the fallback, the
  unchanged text line, and Open in the whole app.
- By hand: ask a bot where the AI settings are. The card shows "Settings → AI"
  without Open. Ask where the automations are. Open shows Threads & Routines, and
  Back returns to the chat.
