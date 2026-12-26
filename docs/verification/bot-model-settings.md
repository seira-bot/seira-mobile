# Backup models and prompt cache of a bot

In Advanced mode, Bot settings on Android and iPhone changes "Backup models for
this bot" and "Keep prompt cache warm". Each change goes to the computer at
once, with `PATCH /api/bots/:id/model`. On iPhone, "Move up", "Move down" and
"Remove" are in the menu at the end of each backup's row. Use a test phone and a test computer.

## Automatic checks

- Android, from `android/`: `./gradlew :core:test :app:testDebugUnitTest`.
  `BotModelChangeTest` covers the requests, the answers and the AIs on offer.
  `BotModelEditorsTest` covers the screen.
- iPhone, from `ios/`: `swift test`. `BotModelChangeTests` reads the same
  fixture, `bot-model-changes.json`. That fixture is written from the server's
  code. It is not a capture of a running server.

No automatic test drives the iPhone screen.

## Admin phone

Pair with `seira pair` to a computer with two or more AIs signed in. Turn on
Advanced mode and open a bot's settings. Keep the same bot open on the computer.

1. Choose an AI under "Add a backup AI". It joins the end of the list, and the
   computer shows it too.
2. Choose another model for that backup. The computer shows the new model.
3. Add a second backup and tap "Move up" on it. The order changes on both.
4. Add backups until the list has five. "Add a backup AI" goes away.
5. Tap "Remove" on a backup. The others move up.
6. Set "Keep prompt cache warm" to On, to Off, and back to "Same as Settings".
   The computer follows each time.
7. Disconnect the computer from the network and make a change. The old value
   comes back, with a sentence that says it was not saved.
8. Turn on TalkBack or VoiceOver. On Android each button names its
   backup; on iPhone the menu does. A refused change is read out.

## Phone without the admin scope

Pair with `seira pair --client`. Android shows both values with "Change this on
the computer." The iPhone shows no Model section.

## Older computer

Pair with a Seira version from before the server accepted these changes. Make a
change. The old value comes back, and the page says to update Seira on the
computer.
