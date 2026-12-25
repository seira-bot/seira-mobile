# iOS encrypted session

A pairing that pins the key of its computer sends everything inside one encrypted session. It is off in released
builds: `EncryptedTransport.isOn` in `ios/Sources/CompanionCore/EncryptedRoute.swift`. The app, the widgets and the
share extension each open their own session. The computer refuses the token of the phone outside a session after the
first one, so a phone that ran these steps needs a new pairing before it goes back to a released build.

## Tests

From `ios/`:

```sh
swift test --filter E2eLinkTests
```

The fake computer and the fake relay come from the wire spec. The tests check that a route sends nothing before its
session, that requests and streams share one session, that a lost session comes back, and that a computer without the
pinned key gets nothing. They also run the requests of a widget action in one session, and check that no extension
makes a client outside `ShortLivedComputer`, `EncryptedRoute` and `plainClient`, and that `Session` makes no request
around `ready`, `withClient` and `perform`.

`SessionEncryptedTransportTests` runs `Session` in the app on a simulator with the switch on: the event stream, a
request, an upload, a lost session, and a refused computer after a relaunch. No test runs a widget or the share
extension itself with the switch on.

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

### Widgets and the share extension

Quit the app before each step except step 19, so that only the extension reaches the computer. Do the steps on Wi-Fi, and steps 14,
15 and 17 again on mobile data with Tailscale off.

14. Answer a question from the Needs You widget. The bot goes on, and the row leaves the widget.
15. Send a saved prompt from the Quick task widget, and tap **Run now** in the Routines widget. The widgets say that
    each one was sent or started, and the computer shows each one once.
16. Leave the Crew widget alone until it reads the computer again. Its rows match the computer.
17. Share a link, then a picture and a file, to a bot. The label next to the computer names the route, and the bot gets
    each share once.
18. Put the computer to sleep and share a link. The sheet says that it could not reach the computer. Wake the computer
    and tap the button to try again. The link arrives once.
19. Keep the app open with a chat, and use a widget and the share sheet. The chat stays connected.
20. Remove the phone on the computer, then share a link. The sheet asks for a new pairing.
21. Capture the Wi-Fi traffic during steps 14 and 17. No request and no `Authorization` header is readable.

### Refusals, the first pin and the Mac

22. Give the saved pairing the address of a test program that accepts the session and answers with a wrong message 2,
    as the forged computer in `SessionEncryptedTransportTests` does. Another computer that runs Seira is not enough:
    it refuses the phone before that message. The phone says that it could not verify the computer. Quit and open the
    app, and change to another computer and back. The phone says the same each time, and the test program gets no new
    connection. Pair again: the chats load.
23. Pair with a released build, then install the local build and open the app, the live browser and a chat at once.
    Capture the Wi-Fi traffic: after the first encrypted session, no request leaves outside it.
24. Use a phone that has only the hosted route to its computer, without Seira Relay. The app and the share sheet say to
    pair again with a new QR code.
25. On a Mac, run the Mac Catalyst build and repeat steps 1, 3, 14 and 17. The sandbox allows the listener on 127.0.0.1
    that a session needs only with the entitlement `com.apple.security.network.server`, which the app and both extensions
    have.
