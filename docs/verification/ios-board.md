# iOS Board

The Inbox tab shows the Board next to the updates. It comes from `GET /api/board?goals=1`. A menu on a card moves it with
`POST /api/board/move`. The tests use made-up data. Do not pair a verification build with a live desktop.

## Tests

`BoardTests` in `ios/Tests/CompanionCoreTests` reads the server fixtures `board*.json`: a full Board, an empty Board, a
computer without the route, no permission, and the answers to a move. `board-goals.json` holds the hand-offs of three
goals. `SessionRuntimeIsolationTests` checks that a
Board belongs to one computer. `BoardUITests` drives the Inbox tab against bundled data and records screenshots. It
runs only by hand:

```sh
gh workflow run ios.yml --ref <branch> -f ui_tests=true -f ui_test_classes="BoardUITests"
```

To open the same data in a debug build, launch it with `-store-preview -board-preview -board-preview-kind full`. The
other kinds are `goals`, `empty`, `missing`, `refused` and `offline`.

## By hand

1. Computer with the Board: the Inbox tab has a switch between **Inbox** and **Board**. Board lists To do, Working,
   Needs you and Done.
2. Tap a card of a chat on this phone: the exact thread opens. A card without a chat on this phone does nothing.
3. Menu of a card in Needs you: **Move to Done**. Menu of a todo with a bot in To do: **Start now**. Menu of a finished
   todo with a bot: **Move to To do**, which asks first because the result is cleared. Other cards, and todos of an
   automation, have no menu there.
4. Finish a todo on the computer while its menu is open on the phone, then tap the action: the card stays and shows why
   it did not move.
5. Computer with the Board but without the move route: no card has a menu.
6. Ask a bot for work that it splits between other bots: the Board shows one card with the goal and, for example,
   **2 of 3 done · 1 needs you**. Tap it: its parts show as rows, the ones that need you first. Tap a part: its chat
   opens, and Back goes over the thread list of the bot to the goal, then to the Board. Needs you counts each question of a goal.
7. Computer with an older Seira: each hand-off shows as its own card.
8. With VoiceOver, the menu reads **Move** and the title of the card. A move that fails is read aloud.
