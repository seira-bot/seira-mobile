# Android default assistant

Android lets the person choose one digital assistant app. Seira is in that list
because `AssistActivity` answers `android.intent.action.ASSIST`.

## Rules

- The assistant gesture opens a new message to the chief of staff. The
  microphone stays off until the person taps it in the chat.
- Another app can send the same intent. So the activity reads nothing from the
  intent, never turns on the microphone, never sends a message and never
  starts a Live call. The assistant role does not change this, because Android
  does not say who sent the intent.
- Seira asks for no screen content and no screenshot.
- The **Default assistant** row in Settings, **Chat**, opens the system page.
  Android does not let an app set this by itself.

## Covered by unit tests

`AssistActivityTest` covers the intent filter, the dropped intent data, the
microphone that stays off for an untrusted launch with the role and the
permission, the role, the setting before Android 10 and the system page.

## Needs a real device

1. Open Settings, **Chat**, **Default assistant**. Choose Seira.
2. Return to Seira. The row must show **Seira**.
3. Do the assistant gesture (long press on the power button, or a swipe from a
   bottom corner) on the home screen and in another app. The chat must open.
   The microphone must stay off until you tap it.
4. Lock the phone. Do the gesture. Android must ask to unlock first.
5. Sign out of every computer. Do the gesture. The first screen must open.
