# Android Board

The Inbox tab shows the Board next to the list of what needs you. It comes from
`GET /api/board`. A menu on a card moves it with `POST /api/board/move`. The tests use made-up data and a loopback server.
Do not pair a verification build with a live desktop.

## Tests

From `android/`:

```sh
./gradlew :core:test --tests '*BoardTest*'
./gradlew :app:testDebugUnitTest --tests '*InboxBoardTest*' --tests '*NavigationTest*'
```

`BoardTest` reads the server fixtures `board*.json`: a full Board, an empty
Board, a computer without the route (404, or 403 that asks a client for the
admin scope), and no permission. It also reads the answers to a move: refused, a
card that is gone, and a computer without the route. `InboxBoardTest` drives the real Inbox tab. It
also writes a full Board, an empty one and one with menus, light and dark, to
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
7. Menu of a card in Needs you: **Move to Done**. Menu of a todo with a bot in
   To do: **Start now**. Menu of a finished todo with a bot: **Move to To do**,
   which asks first because the result is cleared. Other cards, and todos of an
   automation, have no menu there.
8. Finish a todo on the computer while its menu is open on the phone, then tap
   the action: the card stays and shows why it did not move.
9. Computer with the Board but without the move route: no card has a menu.
