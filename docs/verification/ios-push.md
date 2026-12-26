# iOS push alerts for the closed app

The app can register this phone with each computer, and the computer asks Apple to alert it when the app is closed. It is
off in released builds: `SEIRA_REMOTE_PUSH` in `ios/project.yml` is `"NO"`. The app then asks Apple for no token and
makes no push request.

## Tests

From `ios/`:

```sh
swift test --filter "PushRegistrationTests|PushNotificationIdsTests"
```

They check what a computer gets, when it gets it again, that a removal follows an older registration, an older
computer, and that the token is in no text. `SessionEncryptedTransportTests` runs `Session` with the setting off and on.

## Before it goes on

1. Give the App ID the Push Notifications capability, make new provisioning profiles, and add the `aps-environment`
   entitlement. The push relay needs the Apple key.
2. Answer the App Store privacy questions again: the app then sends a device token to the computer, to Seira's push
   relay and to Apple.
3. A tap on an alert must open the computer that sent it, when that computer is not the active one.
4. An alert that arrives while the live connection is open must not show a second banner.
5. A computer that serves several workspaces has one registration for each workspace. The app registers again only for
   a new pairing, a new token or changed switches, not for a workspace switch.
6. A changed switch reaches a computer that is not the active one only when the phone connects to it again.
7. The app registers also when iOS does not allow it to show notifications. Decide if it should.

## By hand

Use an iPhone, because a simulator does not show that Apple delivers. Turn on "Alerts when the phone app is closed" on
the computer, and set `SEIRA_REMOTE_PUSH` to `"YES"` in a local build.

1. Pair. The computer lists the phone as registered for alerts.
2. Close the app and let a bot ask for approval. One alert arrives. Open the app: there is still one alert.
3. Turn off "Needs your OK" on the phone, close the app, and let a bot ask again. No alert arrives.
4. Remove the computer in the app. No alert arrives any more.
5. Turn the computer off, remove it in the app, and turn it on. No alert arrives.
