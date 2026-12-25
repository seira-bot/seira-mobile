# iOS encrypted session

A pairing that pins the key of its computer sends everything inside one encrypted session. It is off in released
builds: `EncryptedTransport.isOn` in `ios/Sources/CompanionCore/EncryptedRoute.swift`. The widgets and the share
extension do not use the session yet, and the computer refuses the token of the phone outside a session after the
first one. So a phone that ran these steps needs a new pairing before it goes back to a released build.

## Tests

From `ios/`:

```sh
swift test --filter E2eLinkTests
```

The fake computer and the fake relay come from the wire spec. The tests check that a route sends nothing before its
session, that requests and streams share one session, that a lost session comes back, and that a computer without the
pinned key gets nothing. No test runs `Session` itself with the switch on.

## By hand

Use a computer and a phone that are not in daily use. Set `EncryptedTransport.isOn` to `true` in a local build.

1. Pair with the QR code on the same Wi-Fi. The chats load. The computer shows the phone as connected over Wi-Fi.
2. Install the local build over a released build that is already paired. The chats load without a new pairing.
3. Send a message, send a picture, open a file, and play a voice note.
4. Open the live browser and the desktop of a bot. Move the pointer and type.
5. Make a Live call, then end it. The computer shows no call afterwards. Do the same with the app in the background.
6. Close the lid of the computer for a minute, then open it. The phone says that it cannot reach the computer, and
   connects again by itself.
7. Move the phone from Wi-Fi to mobile data with Tailscale on, and back. The chats go on after a few seconds.
8. Turn Tailscale off and stay on mobile data. The phone connects through Seira Relay, or says why it cannot.
9. Put the app in the background for five minutes, and open it. The chats go on after a few seconds.
10. With the app in the background for a minute, answer an approval from the Live Activity on the lock screen.
11. Turn on airplane mode. The phone says that it is offline.
12. Remove the phone on the computer. The phone asks for a new pairing.
13. Capture the Wi-Fi traffic during step 3. No request and no `Authorization` header is readable.
