# iOS side button in Japan

From iOS 26.2, a person in Japan can choose the voice app that opens when they
press and hold the side button. `ActivateSeiraIntent` puts Seira in that list.

## Rules

- The side button starts a Live call with the chief of staff, the same as the
  Talk to Seira shortcut. The first call still shows the Live disclosure.
- A `seira://` link never starts a call. Only an intent of the app does.
- The intent is not in the Mac app, and does nothing on an older iOS.

## Before a signed build

The App ID `bot.seira.app` needs the Side Button Access capability. Enable it in
the Apple developer portal. Without it, a signed build can fail because the
provisioning profile does not hold the entitlement.

## Covered by unit tests

`SideButtonIntentTests`: the intent asks for a confirmed call, and a link does not.

## Needs a real iPhone

The simulator has no side button setting. For the App Store version, the Apple
Account must be set to Japan and the iPhone must be in Japan. For a development
build, install the provisioning profile on the test iPhone.

1. Open the Settings app and choose Seira for the side button.
2. Pair Seira with a computer and accept the Live disclosure once.
3. Open another app. Press and hold the side button. Seira must open and start a
   Live call with the chief of staff.
4. Press and hold the side button while the call screen is open. The same call
   must stay, and no second call may start.
5. Force-quit Seira. Press and hold the side button. The call must start after
   Seira connects to the computer.
6. Lock the iPhone. Press and hold the side button. No chat may show before the
   unlock.
7. Delete the app, install it again and pair it. Press and hold the side button.
   Seira must show the Live disclosure, not start a call.
8. Unpair every computer. Press and hold the side button. Seira must open on its
   first screen.
