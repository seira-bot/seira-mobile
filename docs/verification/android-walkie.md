# Android Walkie

Walkie is the hold-to-talk screen that the New chat sheet opens. The phone
recognizes the words with the same recognizer as the composer, and reads the
answer with the text-to-speech engine that the person chose in Android. The
words leave the phone only after Send. Never use your everyday workspace for a
verification build.

## Unit suites

From `android/`, with a JDK 17 in `$JAVA_HOME` and the Android SDK configured:

```sh
./gradlew :core:test --tests '*WalkieTest'
./gradlew :app:testDebugUnitTest --tests '*Walkie*' --tests '*DeviceSpeakerTest' \
  --tests '*SpeechDictationTest' --tests '*NavigationTest' --tests '*HomeDrawerScopeTest'
```

`:core` covers which messages are the answer and how Markdown sounds. `:app`
covers the hold-to-talk listen, the screen with the real session and a loopback
server, and the voice with a fake engine. Set `WALKIE_SHOTS` to a folder to get
PNG files of the screen.

## On a phone

The tests use a fake recognizer and a fake voice. Do these steps on a phone:

1. Open New chat and tap Walkie. Allow the microphone. Pick a bot.
2. Hold the button, say two sentences with a pause of three seconds between
   them, and let go. The card shows both sentences. The chat on the computer
   shows nothing yet.
3. Edit a word and tap Send. The card says that the bot works on it. When the
   turn ends, the phone reads the answer.
4. Tap Stop while the phone speaks. It becomes silent. Tap Replay. It starts
   again from the first word.
5. Ask for something that needs an approval. The phone reads the question while
   the bot waits. Walkie does not answer the question; Open chat does.
6. Turn Voice off and send again. The answer is on the card and the phone stays
   silent.
7. Send, then leave the app before the answer. The phone stays silent. Return
   and tap Replay.
8. Play music, then Replay. The music pauses or becomes quieter, and returns.
9. Start a Live call from a chat. New chat does not show Walkie.
10. Turn on TalkBack. One double tap on the button starts the listen, and the
    next one stops it.
11. Set Voice language in Settings to a second language. Walkie hears and reads
    in that language, if the engine has it.
12. Turn the phone on its side, and open the keyboard in the review step. The
    Send button stays visible.
