# Android: open another workspace from the picker

The workspace picker opens another workspace of a paired computer. Only a phone
that pinned the transport key of its computer may ask for it. The request and
the proof of the computer go through the encrypted session
([android-encrypted-session.md](android-encrypted-session.md)). The phone moves
over after that proof. It also moves over when the list of the computer, read in
the same session, names another open workspace, as before.

A pairing without a pinned key keeps the read-only list.

## Automated checks

From `android/`:

```sh
./gradlew :core:test --tests '*WorkspacePickerTest' --tests '*WorkspaceSwitchFlowTest' --tests '*EncryptedSessionTest'
./gradlew :app:testDebugUnitTest --tests '*WorkspaceListTest'
```

They use a computer on loopback. They use no real relay, computer or phone.

## Steps on a real phone and a real computer

Use a computer with two workspaces that both have a chat. Turn on "Can open
other workspaces" for the phone in Settings → Phone & devices.

1. Tap the name of the workspace on the phone, then tap the other workspace. The
   sheet says "Opening…" and closes. The chats of the other workspace show, and
   no chat of the first one stays.
2. Send a message. It arrives in the workspace that the phone shows.
3. Start a long turn on the computer, then tap the first workspace. The picker
   says what the computer waits for. When the turn ends, the phone moves over by
   itself while the picker is open.
   Repeat it and tap "Cancel": the phone says that the switch was cancelled, and the
   turn goes on. Repeat it and tap "Open now": the phone asks first, then the turn
   stops and the phone moves over.
4. Start a long turn and pick another workspace on the computer itself. The phone
   shows no "Cancel" on the row that waits.
5. Repeat step 1 with mobile data only.
6. Put the phone in airplane mode directly after a tap. Turn it off. The phone
   shows the workspace that is open on the computer.
7. Turn "Can open other workspaces" off, then tap a workspace in a picker that
   was already open. The phone says that the computer does not allow it.
8. Tap a notification from the first workspace while the second one is open. No
   chat of the wrong workspace opens.
9. Do "Change between two workspaces" in
   [android-saved-copy.md](android-saved-copy.md).

Write the app version, the phone, the Android version, the network and the
result of each step in the pull request or the issue.

## Limits

- The steps above have not been done yet. Only the automated checks have run.
- "Cancel" shows only when the computer says that it can cancel that switch. A
  computer with an older version of Seira does not say so.
