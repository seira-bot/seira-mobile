# Android default assistant

Android lets the person choose one digital assistant app. Seira is in that list
because `AssistActivity` answers `android.intent.action.ASSIST`. The assistant
gesture shows a panel on top of the current app.

## Rules

- The microphone stays off until the person taps Talk. The first pause after
  words ends the listen. The words go to the chief of staff only after Send.
  The rules of [Walkie](android-walkie.md) for the speech service, the voice and
  the matching answer are the same here.
- The speaker button in the panel turns the voice on and off.
- If the chief of staff changes while words are in the panel, the person must
  choose the new one before Send.
- Another app can send the same intent. So the activity reads nothing from the
  intent, never turns on the microphone by itself, sends nothing by itself and
  never starts a Live call. The assistant role does not change this, because
  Android does not say who sent the intent.
- Without a computer, or without permission for the microphone, the gesture
  opens the app. The chat asks for the microphone when the person taps it.
- During a Live call the panel leaves the microphone to the call.
- Seira asks for no screen content and no screenshot.
- The spoken words are never saved. A panel that the system restores closes.
- The **Default assistant** row in Settings, **Chat**, opens the system page.
  Android does not let an app set this by itself.

The panel is a translucent activity, not a `VoiceInteractionService`. Such a
service must name a speech recognizer, and on Android 11 and older that one
replaces the recognizer of the phone for all apps.

## Covered by unit tests

- `AssistActivityTest`: the intent filter, the dropped intent data, the role,
  the setting before Android 10, the system page, the lock screen, and what
  closes the panel.
- `AssistPanelTest`: the microphone that stays off until a tap; listen, Send and the spoken answer with the real session
  and a loopback server; silence; a tap outside; a Live call; a new chief of staff; the muted voice.

## Needs a real device

1. Open Settings, **Chat**, **Default assistant**. Choose Seira.
2. Return to Seira. The row must show **Seira**.
3. Open another app. Do the assistant gesture (long press on the power button,
   or a swipe from a bottom corner). The panel must show, with the other app
   visible behind it. The phone must not show that the microphone is in use.
4. Tap Talk. Say a sentence and wait. The words must show. Edit a word: the keyboard must
   not cover Send. Turn the voice on. Tap Send. The phone must read the answer.
5. Open the panel again. Tap outside it, use Back, and do the gesture again.
   Each one must close it, and the other app must be usable at once.
6. Send a message and close the panel before the answer. The answer must come as
   a notification.
7. Tap Open chat. The chat of the chief of staff must open.
8. Turn the phone on its side while words are in the panel. They must stay.
9. Force-stop Seira and do the gesture. The panel must show at once. Tap
   Talk: it must listen while Seira connects to the computer.
10. Lock the phone. Do the gesture. Android must ask to unlock first, and the
    panel must show after the unlock.
11. Remove the microphone permission. Do the gesture. The chat must open. Tap
    the microphone: Android must ask for the permission.
12. Sign out of every computer. Do the gesture. The first screen must open.
