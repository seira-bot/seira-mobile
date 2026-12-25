# Android: the encrypted session of a pinned pairing

A phone that pinned the transport key of its computer sends everything through
one encrypted session: the event stream, requests, uploads, downloads, the live
browser, push registration, notification replies, widgets, reminders and the
share sheet. When no session opens, the phone stays offline. It never uses the
plain or the hosted address of that computer again.

A pairing without a pinned key and a pairing with a Seira server work as before.
A paired phone that learns the key later moves over at once, without a new
pairing.

## Automated checks

From `android/`:

```sh
./gradlew :core:test --tests '*E2e*' --tests '*EncryptedSessionTest'
./gradlew :app:testDebugUnitTest --tests '*CoreCopyTest'
```

`EncryptedSessionTest` runs the production `Session`, HTTP client and tunnel
against `FakeComputer`, a listener on loopback that keeps a list of everything
that arrives outside a session. It uses no real relay, computer or phone.

## Steps on a real phone and a real computer

Use a computer that supports encrypted sessions, Seira Relay turned on, and a
test workspace. On the computer, watch the listener with a packet capture on the
companion port. A session shows as one WebSocket to `/v1/e2e`; the relay path
does not touch that port. No capture may show `/api/` or `Authorization` from
the phone, except in step 1, before the update.

### An existing pairing moves over

1. Pair the phone with an app version before this one, on the home Wi-Fi. Open a
   chat.
2. Install this version over it. Open the app. The computer connects without a
   new pairing and the chats are there.
3. Look at the capture: from the first start of the new version there is one
   `/v1/e2e` connection and no plain request.

### On the home Wi-Fi

4. Send a message with a photo. Open a large file from a chat. Both arrive whole.
5. Open the live browser, tap and scroll in it, then leave the screen. The app
   stays open and the chat still updates.
6. Leave the app open for five minutes without a tap. Send a message from the
   computer. It appears on the phone at once.

### Tailscale and away from the local network

7. Turn Wi-Fi off and Tailscale on. The computer comes back by itself.
8. Turn Tailscale off, so that only mobile data is left. The computer comes back
   through Seira Relay. Repeat steps 4 and 5.
9. Go back to the home Wi-Fi with a chat open. The capture shows a new
   `/v1/e2e` connection.
10. Turn on airplane mode. The app says "You're offline." Turn it off. The
    computer comes back without a tap.

### Background work, away from the local network

Close the app from the list of recent apps before each step. Keep Wi-Fi and
Tailscale off.

11. Reply to a chat from its notification. The reply appears on the computer.
    Repeat ten times and write down each failure: the reply waits only a few
    seconds for the connection.
12. Add a widget and let it refresh. Tap an action on it.
13. Let a reminder fire and use its action.
14. Share a photo from the gallery to a bot of the active computer, then to a
    bot of another paired computer.
15. Let a bot finish while the phone is locked. The push notification arrives.

### Failures

16. Put the computer to sleep. The app says that the computer is asleep or
    offline. Wake it. The app reconnects within a minute.
17. On the computer, set the phone to Wi-Fi and Tailscale only. With mobile data
    only, the app says "This phone is set to Wi-Fi and Tailscale only."
18. Remove the phone on the computer while the app is open. The app asks for a
    new pairing and does not try again by itself.
19. Pair again. Then replace the transport key of the computer, or point its
    address at another computer. The app says "Couldn't verify your computer."
    The capture on the other computer shows a handshake and nothing after it.

### Pairings that must not change

20. A computer from before encrypted sessions, so without a pinned key: it
    connects on the local network and through its hosted address as before.
21. A pairing with a Seira server: sign in, chat and sign out as before.

Write the app version, the phone, the Android version, the network and the
result of each step in the pull request or the issue.

## Limits

- The steps above have not been done yet. Only the automated checks have run.
- A pinned pairing that has no direct route which allows a session, and no relay
  route, cannot connect. The app asks for a new pairing on the same Wi-Fi.
- The first request of a new pairing, which redeems the pairing code, still goes
  over the pairing address and not through a session.
