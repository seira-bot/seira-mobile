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

## Videos in a message

MP4, MOV and WebM videos go out as files, up to 100 MB for one video. Photos and
documents keep their own limits, and 50 MB together. A video does not count there.

- `MessageAttachmentsTest` checks the types and the limits. `VideoSendTest` checks
  that a video goes out from the disk in small parts, a cancelled upload, and a
  second try after a lost connection. `AttachmentImportTest`
  checks a pick of photos and videos, and that a video over the limit is refused.
  `ShareItemLoaderTest` checks a shared video and the share target.
- By hand: in **Photos and videos**, pick a photo and a video together and send
  them. The chat shows the photo and a video card. Tap the card: the video plays.
- By hand: pick a video over 100 MB from **Photos and videos**, and again from
  **Files**. The message names the limit, and the draft stays.
- By hand: share a video from the gallery to Seira and send it.
- By hand: send a video of 25 MB to 100 MB. The message box counts up in percent.
  Tap **Cancel**: the draft stays. Send it again, and turn off the network during
  the upload: an error shows and the draft stays. Do the same from the share sheet.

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

## Web addresses

An address in backticks is a link when it is the whole code span. In your own
message each `http(s)` address is a link, and all other characters stay as typed.

- `MarkdownAutolinksTest` checks which code spans and which words become a link.
- `MessageRowMenuTest` (`:app`) checks the tap, the long press on a link, and the
  ink of the link in your own message.
- By hand: ask a bot for an address in backticks. Tap it: the browser opens. Ask
  for `curl https://example.com` in backticks: a tap does nothing.
- By hand: send `**https://example.com/a**`. The asterisks show, the address is
  underlined, and a tap opens it. Turn on Advanced mode and the bot color for your
  messages, and read the link again.
- By hand: hold a link. The message menu opens, and the link does not.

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

## Works on in the + sheet

With Advanced mode on, the + sheet of a direct chat has a **Works on** row
between Teach a task and Before <bot> acts. It shows where the bot works. A place
that was chosen for this chat only wins over the place of the bot.

- `WorksOnRowTest` (`:core`) checks every value, the read-only row, a working
  bot, a place chosen for one chat, and the new value after a change.
- `ComposerRulesTest` and `WorksOnPlusSheetTest` (`:app`) check the order, a
  group and Simple mode, the sheet, a 403 and a refusal in the server's words.
- By hand, with a phone paired with `seira pair`: tap Works on, then Work
  without a computer. The sheet and the row show Off. While the bot works, the
  choices are off and the sheet says why. With `seira pair --client`, or with a
  phone paired through the desktop app, the row shows the value and is no button.

## Call mode in the + sheet

With Advanced mode on, the + sheet of a direct chat has a **Call mode** row after
Before <bot> acts, with the value Live. It opens a sheet: Live is what a phone
uses, Take turns is in Seira on the computer, and a row opens the Live call
settings. When a call cannot start, the sheet says why: this phone is on a call,
another device is on a call, or the computer has no key for Live calls.

- `CallModeRulesTest` (`:core`) checks Advanced and Simple mode, a direct chat and
  a group, and each reason. `LiveCallRulesTest` checks the rule of the call button.
- `ComposerRulesTest` and `CallModePlusSheetTest` (`:app`) check the order, a group
  and Simple mode, the sheet with and without a key, and the way to the settings.
- By hand: remove the OpenAI key on the computer and open the sheet. It says that
  the computer has no key. Start a call on the computer. The sheet says that a call
  is running there.

## Burst card

A line of kind `burst` shows a preview with Run, Edit and Cancel. After Run it
shows the progress with Show tasks, and with Retry failed and Cancel all when
they apply. A computer that answers "no route" to `GET /api/bursts/:id` gets
the text of the message instead. The app asks this once, when the first card
shows.

- `BurstCardTest` and `BurstClientTest` (`:core`) check the edit of a task with
  line breaks, the button runner, the missing route and a refused pairing.
- `RunCardsRenderTest` (`:app`) checks the cards, the plain text, the edit sheet
  after a failed Run, and what a screen reader gets.
- By hand: ask a bot for `/burst` with a few tasks. Edit only the instructions,
  save, and check that the number of tasks did not change.
