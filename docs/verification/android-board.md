# Android Board

The Inbox tab shows a read-only Board next to the list of what needs you. It
comes from `GET /api/board`. The tests use made-up data and a loopback server.
Do not pair a verification build with a live desktop.

## Tests

From `android/`:

```sh
./gradlew :core:test --tests '*BoardTest*'
./gradlew :app:testDebugUnitTest --tests '*InboxBoardTest*' --tests '*NavigationTest*'
```

`BoardTest` reads the server fixtures `board*.json`: a full Board, an empty
Board, a computer without the route (404, or 403 that asks a client for the
admin scope), and no permission. `InboxBoardTest` drives the real Inbox tab. It
also writes a full and an empty Board, light and dark, to
`app/build/design-screens/`.

## By hand

1. Computer with the Board: **Inbox** and **Board** are titles on the Inbox tab.
   Board lists To do, Working, Needs you and Done, with a count for each.
2. Tap a card of a chat on this phone: the exact thread opens. Back returns to
   the Board. A card without a chat on this phone does nothing.
3. Give a bot work with the Board open: the card moves within a few seconds.
   Pull down to read the Board at once.
4. Board without cards: the title stays, and a text says what shows up here.
5. Stop Seira on the computer and pull down: the error shows above the last
   cards. Start it again and tap **Try again**: the error goes away.
6. Older computer without the Board: only **Inbox** shows.
7. No card has a control to move or close it.
