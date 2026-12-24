# Android: the last chats before the computer answers

When the app opens, or when the person changes the workspace, the phone shows
the last saved chat list and the last open chat with "Syncing…". The first
live list takes their place. "No chats yet" and the other empty states show
only after the computer answered.

## What a copy holds

- One copy for each paired computer, workspace, signed-in person and set of
  rights. A copy with another owner is not read.
- The rows of the chat list, and the last 50 text messages of the last open
  chat. Secrets are redacted and inline base64 data is removed. Attachments,
  pictures, files, cards, tokens and settings are not part of a copy.
- At most five copies. The least recently opened one is deleted first.
- Files in `noBackupFilesDir/saved-chats`. Android does not back up this
  directory or move it to another phone.

A copy is read-only. It never becomes part of the live state, and no action
is offered on it. A computer that does not send `servedFor` with its fleet
gets no copy, because the phone cannot know who the list belongs to.

## Cleanup

Sign-out, unpairing, removal of a computer and a refused device token delete
the copies of that computer. A deletion and a workspace change both start a
new epoch in `SavedCopyStore`. Each write checks its epoch under the same lock
that commits the file, so a write that finishes late saves nothing. A file
that is damaged, too large or of another format is ignored.

## Isolated verification

From `android/`, with the Android SDK and JDK configured:

```sh
./gradlew :core:test --tests '*SavedCopyTest' --tests '*WorkspacePickerTest'
./gradlew :app:testDebugUnitTest --tests '*SavedChatsTest' --tests '*EmptyStatesTest'
```

`SavedCopyTest` uses the production Session and store with a temporary
directory and answers that the test controls. No network, real token or user
data is used.

## Limits

No physical phone was used. Check these by hand before a release:

- Open the app with the computer reachable: the last list shows first, then
  the live list takes its place without a jump to an empty screen.
- Open the app in airplane mode: the saved list shows without "Syncing…".
- Change between two workspaces: no chat of one shows in the other.
- Sign out, then open the app: no saved chat shows.
