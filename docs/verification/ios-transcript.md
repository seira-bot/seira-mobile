# iOS transcript presentation

Run the core checks with `cd ios && swift test`. `TranscriptPresentationTests`
exercises wire decoding, completed-turn folding at each activity level, live
terminal patches, legacy and unfinished replies, and webhook parsing. Stored
webhook prompts retain their model-facing trust boundaries.

For the native UI, generate the project with `xcodegen generate` inside `ios/`,
create a disposable iOS simulator, then run:

```sh
xcodebuild -project SeiraCompanion.xcodeproj -scheme SeiraCompanion \
  -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
  -resultBundlePath /tmp/omb-ios-transcript.xcresult \
  -parallel-testing-enabled NO \
  -only-testing:SeiraCompanionUITests/TranscriptPresentationUITests \
  CODE_SIGNING_ALLOWED=NO test
```

The tests launch `-store-preview -chat-presentation-preview`, using
`App/ChatPresentationPreview.json` without an API client or paired computer.
`-chat-reasoning-preview` adds the runtime frame in
`App/ChatReasoningPreview.json`. These launch flags are Debug-only.

The same suite uses `-chat-update-preview` and `App/ChatUpdatePreview.json`
to check that pasted-text wrapper lines disappear while the notes remain,
and that the Claude update card offers its manual command and Copy action.
This scene has no API client and cannot run an updater on any computer.

Check that completed narration starts inside a “Worked for 4s” fold and can
be expanded and collapsed while the final answer stays visible. Webhooks
show the task without envelope metadata; their payload opens on demand.
Hidden activity suppresses live reasoning while retaining the working
indicator, and Full keeps the reasoning control available. The tests attach
screenshots of the collapsed transcript and expanded webhook payload.

The existing `scripts/verify-ios-thread-navigation-ci.sh` also runs this suite
on disposable iPhone and iPad simulators. Keep the result bundles, then shut
down and delete only the simulator IDs created for verification.

## Web addresses

An address in backticks is a link when it is the whole code span. In your own
message each `http(s)` address is a link, and all other characters stay as typed.

- `MarkdownAutolinksTests` checks which code spans and which words become a link.
- By hand: ask a bot for an address in backticks. Tap it: the browser opens. Ask
  for `curl https://example.com` in backticks: a tap does nothing.
- By hand: send `**https://example.com/a**`. The asterisks show, the address is
  underlined, and a tap opens it. Turn on Advanced mode and the bot color for your
  messages, and read the link again.

## Videos in a message

MP4, MOV and WebM videos go out as files of up to 100 MB each. The app uploads them
from a copy on the phone, so they do not count for the 50 MB of photos and documents
in one message. A video over 25 MB can be sent, but its card does not open on the phone.

- `MessageAttachmentsTests` checks the types, the limits and that a Live Photo stays
  a photo. `VideoPreviewTests` checks the name and type of a picked video.
- `VideoUploadTests` uploads to a local computer: a whole video with its progress, a
  lost connection, a cancelled upload, and a size over the limit.
  `SessionRuntimeIsolationTests` and `ThreadDraftsTests` check that a cancelled upload
  sends no message and keeps the draft.
- By hand: in **Photos**, pick a photo and a video together and send them. The chat
  shows the photo and a video card. Tap the card: the video plays.
- By hand: send a video of about 90 MB. Its chip shows the percentage. Send it again
  and tap the X of the chip: the upload stops and the draft stays. Do the same and turn
  on airplane mode: a message says that the send failed, and the draft stays.
- By hand: pick a video over 100 MB from **Photos**, and again from **Files**. The
  message names the limit, and the draft stays.
- By hand: share a video of about 90 MB from the Photos app to Seira and send it. The
  sheet shows the percentage. With Xcode attached, the memory of the extension stays flat.

## Place card

A bot line with `uiPlace` shows a card with the place, its position and the
clicks on the computer as numbered steps. Open shows only where this app has
the screen and the pairing may open it: Search, Automations and its calendar,
Settings, Connected apps (admin pairing), and in a bot's own chat its profile
tabs and its computer. An id that this build does not know, or an empty id,
shows the text of the message in the card without Open. A room thread shows
the card without Open.

- `UiPlaceTests` (`swift test`) checks the decoding, which lines draw a card,
  the text rules, the fallback and the screen for each place id.
- `TranscriptPresentationUITests/testPlaceCardShowsStepsAndOpensAScreenOfThisApp`
  launches with `-chat-place-preview`. It checks a card without Open and a
  card with Open, opens Automations, and goes back to the chat.
- By hand: ask a bot where the AI settings are. The card shows "Settings → AI"
  without Open. Ask where the automations are. Open shows Automations, and
  Back returns to the chat. Ask where the calendar of the automations is. Open
  shows Automations on Calendar. Ask for the Library tab of the bot. Open
  shows the bot's page on Library.
- By hand: ask for the Apps panel on a phone with an admin pairing, then on a
  phone without one. Only the first shows Open.

## Works on in the + sheet

With Advanced mode on, the + sheet of a direct chat has a **Works on** row
between Teach a task and Before <bot> acts. It shows where the bot works. A place
that was chosen for this chat only wins over the place of the bot.

- `WorksOnRowTests` checks every value, the read-only row, a working bot, a place
  chosen for one chat, and the new value after a change. `WorksOnChoiceTests` and
  `WorksOnClientTests` check a 403 and a refusal in the server's words.
  `AdvancedChatTests` checks the order, a group and Basic mode.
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

When the last call of this chat stopped and its bar is still there, the sheet says
the same reason as the bar.

- `CallModeRulesTests` checks Advanced and Simple mode, a direct chat and a group,
  the rule of the call button, and each reason. `AdvancedChatTests` checks the order.
- By hand: remove the OpenAI key on the computer and open the sheet. It says that
  the computer has no key. Start a call on the computer. The sheet says that the
  computer is on a call. Tap Live call settings, then Done: the Call mode sheet
  is still there.

## Burst card

A line of kind `burst` shows a preview with Run, Edit and Cancel. After Run it
shows the progress with Show tasks, and with Retry failed and Cancel all when
they apply. A line without a readable card shows the text of the message. A
computer that answers "no route" to `GET /api/bursts/:id` also gets the text.
The app asks this once, when the first card shows.

- `BurstCardTests` and `BurstClientTests` (`swift test`) check the decoding,
  the rules, the button runner, the requests and the missing route.
- `SessionRuntimeIsolationTests` checks the calls of the app session.
- `TranscriptPresentationUITests/testBurstCardsShowThePlanTheProgressAndTheFailureOfAPress`
  launches with `-chat-burst-preview`. It checks both cards and a failed press.
- By hand: ask a bot for `/burst` with a few tasks. Edit the plan, save, and
  press Run. Open Show tasks, then open the conversation of one part. Press
  Cancel all. Compare each step with the card on the computer.
- By hand: pair a computer without the route. The chat shows the text line.

## Swipe on an approval card

A swipe to the right on a plain permission card asks to allow it once, and a
swipe to the left asks to deny it. The question, with Confirm and Cancel, takes
the place of the buttons on the same card. Only Confirm sends an answer. A card
that sends something out, a card held for another reason than the question of
the provider, and "Always allow" keep their buttons only.

- `CardSwipeTests` checks the distance, the fling, the left edge, the cards
  that can be swiped, and when a confirmation is void: the card changed, or
  another computer is active. It also calls both VoiceOver actions. For that it
  turns on accessibility automation in the simulator with a private function,
  in the test bundle only. The test fails when SwiftUI builds no accessibility
  tree.
- `ApprovalSwipeUITests` launches with `-approval-swipe-preview` and
  `-listing-demo`, without a live connection. It checks both sides with the
  outcome on the card and the reply for that answer, Cancel, a vertical scroll
  that starts on the card, a swipe along a button, and a card that does not
  swipe.
- By hand: turn on VoiceOver and focus the title of the card. The Actions rotor
  has Allow once and Deny. Each one opens the question and moves the focus to
  it.
- By hand: start a swipe at the left edge of the screen. The chat goes back and
  the card does not move.

These checks prove native presentation with synthetic data. They do not
exercise a physical iPhone, pairing, or actual webhook delivery.

## Local evidence — 2026-09-18

- Before the fix, the new core regressions failed on unfolded narration and
  raw webhook previews. After the fix, all 465 core tests passed.
- All three UI cases passed on a disposable iPhone 17 Pro / iOS 26.5 simulator,
  including expansion and collapse, Hidden reasoning, and Full reasoning.
- Result bundle: `/tmp/omb-chat-presentation-ui.xcresult`. Exported screenshots
  in `/tmp/omb-chat-presentation-screenshots/` were visually inspected.
- The disposable simulator was shut down and deleted. No user data was used.

## Review regressions — 2026-09-18

- Task markers inside untrusted webhook data cannot override the configured or
  default task. Missing, blank and malformed trusted prefixes keep the raw
  message. The regression failed before the change in Swift, Kotlin and the
  desktop parser; all three pass after the fix.
- All 466 Swift core tests and all three simulator presentation tests passed.
  Expanded narration now tails only its last bubble. The expansion case was
  rerun to capture the screenshot below.
- Evidence: `/tmp/moca204-review-ui.xcresult`,
  `/tmp/moca204-expanded-ui.xcresult`, and
  `/tmp/moca204-expanded-screenshots/`. The disposable simulator was deleted.
- The desktop renderer suite passed all 1,792 tests, including its parser
  regression. This is not a claim that the entire server/desktop suite passed.

![Expanded narration](assets/ios-transcript/narration-expanded.png)
