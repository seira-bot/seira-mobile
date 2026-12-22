# iOS thread navigation

Use disposable simulators and synthetic data. Do not pair these checks with
the user's running desktop or mutate their conversations.

## Chat and thread list

Use an isolated computer with a test bot and a test room.
Use a signed test build on an iPhone for notification delivery.
Record the revision, iOS version and results in the pull request.

1. Tap a bot tile in Simple mode. Check the last chat.
2. Tap Back. Check the thread list. Swipe from the left edge. Check Home.
3. Repeat in Advanced mode with a room. Use the swipe first and Back second.
4. Open a thread from the Home chevron. Enter a draft. Tap + and then Threads.
5. Compare the Active, Waiting on me and Done counts with their rows.
   Check the waiting, working and failure pills. Check the time and the last loaded message.
6. Check that a closed thread with work in progress stays active.
   Open another thread. Return to the first thread. Check the draft.
7. Open Manage threads. Select a thread. Check the title in the chat.
8. Use New thread for a bot and a room. Check that each new chat starts empty.
   Check that a busy room prevents a change to another thread.
9. Open a notification for a sibling thread. Check its owner, the chat and the two Back steps.
   Try a deleted thread. Check that no chat opens.
10. Open a direct message. Verify that Back returns directly to Home.
11. Delay a send in the test environment. Include a test attachment.
    Return to the list. Reopen the chat. Verify that Send stays disabled until the request ends.
    Complete the send. Check for one message and an empty composer.
12. Repeat the test. Change the text while the send is in progress.
    Check that the new text remains after success.
    Simulate a failure. Check that the draft and attachment remain available for another attempt.
13. Open a notification for a hidden routine run. Check that the app keeps the current screen.

## Room threads

Use a test room on an isolated computer that sends `threadRootId` and
`replyCount` on room pages.

1. Long-press a room message. Tap Reply in thread. Check the full-screen thread
   view: Back to room, the message pinned at the top, no replies, and the reply
   box with the keyboard up.
2. Send a reply with Also send to room off. Check the reply in the thread and
   not in the room. Tap Back to room. Check the pill "1 reply" under the message.
3. Open the thread from the pill. Turn on Also send to room and send. Check that
   the room shows the reply with "Replied in a thread", and that the toggle is
   off again. Tap that line. Check that the same thread opens.
4. Long-press a message in the group chat. Check that the menu has Reply in
   thread and no Reply.
5. Type in the reply box and do not send. Tap Back to room. Open the thread
   again. Check that the words are still there. Do the same after a refused send.
6. In a chat with one bot, and in a bot-to-bot room, long-press a message. Check
   that the menu has Reply and no Reply in thread. Tap Reply and send. Check that
   the message shows the quote.
7. Open a chat with an older reply from the desktop that quotes a message. Check
   the quote above it. Tap it. Check that the chat goes to the original message,
   or opens its thread when the room does not show the original.
8. Pair with a computer without room threads. Check that the room shows no
   pills and that every message still shows. A reply from the thread view shows
   in the room.

`swift test --filter RoomThreadsTests` covers decoding, the room filter, the
pill count, the reply action of a message and the send body.
`swift test --filter ChatRulesTests` covers the quotes. `ThreadDraftsTests`
covers the unsent reply of a thread.

## Core and existing server contract

From `ios/`, run `swift test`. Thread navigation cases cover folder order,
search, legacy computers, orphaned folders, routine filtering, unread counts,
runtime projection and loading full history after a background SSE tail.

From the repository root:

```sh
pnpm exec vitest run server/paired-thread-targets-api.test.ts server/independent-threads-api.test.ts server/bot-projects-api.test.ts server/thread-capacity-api.test.ts
```

These server tests launch isolated fake-provider fixtures. They cover thread
ownership, simultaneous turns, thread-scoped stop/settings, paired requests,
folders and capacity. They do not drive the native iOS UI.

## Native UI

Generate the Xcode project with `cd ios && xcodegen generate`. Create a fresh
iPhone or iPad simulator, then run the `SeiraCompanion` scheme's UI tests
against that explicit simulator ID. For example, from `ios/`:

```sh
xcodebuild -project SeiraCompanion.xcodeproj -scheme SeiraCompanion \
  -configuration Debug -destination 'platform=iOS Simulator,id=SIMULATOR_ID' \
  -derivedDataPath /tmp/omb-ios-threads-build CODE_SIGNING_ALLOWED=NO test
```

`ThreadNavigationUITests` launches with `-store-preview -threads-preview`.
`App/ThreadPreview.json` is a synthetic, offline UI fixture: Pepper has two
threads in Email, one unfiled thread, and one hidden routine run. No companion
client, tokens or provider process are started. This fixture is separate from
the captured server contract fixtures under `Tests/CompanionCoreTests/Fixtures`.
`App/ThreadPreviewPages.json` supplies offline sibling transcripts, so the
switching check can assert that the body as well as the title changes. The
bulk-delete UI checks add `-threads-preview-deletion` to update that synthetic
fleet in memory; `-threads-preview-deletion-fails-weekend` refuses the second
delete to check partial results. These flags are compiled only in Debug.
They launch with Advanced mode on (`-companion.prefs.advancedMode YES`),
because the Simple home shows bots as tiles and has no thread list. In
Advanced mode, Pepper's threads open from the chevron at the start of its row
(`row-threads-toggle.preview-pepper`). The list under the row has its own
**Threads** header (`threads-toggle.preview-pepper`). Tests open a bot with the
identifier `chat-row.<bot id>`, which the Simple tile and the Advanced row
share. `-reset-list-density` drops a density saved by an earlier run; the
folder-switching and home-search checks also run in comfortable.

`RosterDensityUITests` launches with `-store-preview -roster-preview`.
`App/RosterPreview.json` is another synthetic, offline fleet: an unsectioned
Chief of Staff, a pinned bot, Pepper with three threads (one in an Email
folder, one queued) and a hidden routine run, a bot waiting on you, a working
bot, groups, a bot-to-bot chat and named sections with their own Chief. It
checks that the Simple home shows bots as tiles with no thread control; that,
in Advanced mode, Pepper's chevron lists its threads under the row and hides
them again; that folding a department hides its bots in both modes and opening
it brings them back; and that the first group title clears the header's
buttons and the last row, scrolled to the end, sits wholly above the floating
Updates bar. **Settings → List density** shows only in Advanced mode. Compact
(the default) hides the preview line under each bot name; comfortable shows it.
The choice is remembered across launches.

Check on iPhone and iPad:

1. Turn on Advanced mode. Expand Pepper's threads with the chevron of its row,
   then its Email folder. Each visible thread opens directly; the
   routine run is absent. Check working, queued and unread labels.
2. Search by folder and thread name, then clear the search.
3. Enter an unsent draft in Gmail. Tap + and then Threads.
   Open iCloud. Check that the input does not contain the Gmail draft.
   Go back to the list. Open Gmail. Check the original draft.
   With the opening island animation enabled, open All threads from the chat menu.
   Select another thread. Return to Home. Tap the main row for Pepper.
   Check that the last selected thread opens again.
   Restart the app and repeat the check.
   Select a specific thread on Home. Check that the app opens that thread.
   `BotThreadSelectionTests` separately check durable storage, per-computer
   and per-bot isolation, deleted-thread fallback, and unchanged room behavior.
4. Open Updates. Active sibling threads must have distinct entries and titles.
5. Go offline. Open a listed bot thread. Go back to the list.
   Tap New thread. Check the error and confirm that the list stays open.
   Open Manage threads. Check that a failed rename keeps the entered title.
6. Select two idle threads for deletion, confirm the count, and check that the
   current working thread and its transcript remain. Repeat with the synthetic
   second-delete failure: only the first thread disappears and the remaining
   one stays selected with a visible partial-result error.

Keep the `.xcresult` bundle and screenshots as evidence. Shut down and remove
only the disposable simulators you created.

For a focused iPhone check, start the [iOS workflow](../../.github/workflows/ios.yml) on the branch under review.
Select `ui_tests`. Set `ui_test_classes` to `ThreadNavigationUITests SwipeBackUITests`.
The workflow creates a simulator and removes it after the run.
It keeps screenshots for seven days. If the UI tests fail, it also keeps the result bundle.
Pull request checks run the unit tests and build the UI tests.
Start the UI tests separately.

The offline UI checks do **not** prove real-device pairing, HTTPS/Tailscale,
live network reconnects, dictation or attachment uploads. Validate those with
the [iOS end-to-end runbook](../../ios/TESTING.md) against an isolated companion
before claiming them tested. No new server routes or pairing changes are
introduced by the thread UI.

## Recorded local pass — 2026-09-11

- Xcode 26.6 Debug simulator build succeeded.
- 383 CompanionCore tests and 17 isolated server integration tests passed.
- All five native UI cases passed on iPhone 17 Pro and iPad Pro 13-inch (M5),
  using disposable iOS 26.5 simulators. Search also preserves the previously
  expanded bot when it is cancelled.
- Retained results: `/tmp/omb-ios-threads-iphone-acceptance.xcresult` and
  `/tmp/omb-ios-threads-ipad-clean.xcresult`, including screenshots.
- No physical-device, live pairing or provider verification was performed.

## Last opened thread regression — 2026-09-20 UTC (2026-09-21 IST)

Choosing iCloud, returning to the roster, and tapping Pepper used to reopen
Gmail. The new regression failed against the original implementation, then
passed after persisting the phone's choice. It also terminates and relaunches
the fixture app before checking the bot row again.

- 465 Swift core tests passed, including persisted selection, connection/bot
  isolation, deleted-thread fallback, and unchanged room selection.
- All 9 thread-navigation UI cases passed on a disposable iPhone 17 Pro;
  relaunch persistence and explicit thread navigation also passed on a
  disposable iPad Pro 13-inch (M5), both using iOS 26.5.
- Local evidence: `/tmp/moca229-ios-red.xcresult`,
  `/tmp/moca229-ios-green.xcresult`, and `/tmp/moca229-ipad.xcresult`.

| Reopening Pepper before the fix | Reopening Pepper after choosing iCloud |
| --- | --- |
| ![Gmail reopened](assets/mobile-thread-selection/before.png) | ![iCloud restored](assets/mobile-thread-selection/after.png) |
