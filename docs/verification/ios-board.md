# iOS Board

The Inbox tab shows the Board next to the updates. It comes from `GET /api/board?goals=1`. A menu on a card moves it with
`POST /api/board/move`. The tests use made-up data. Do not pair a verification build with a live desktop.

## Tests

`BoardTests` in `ios/Tests/CompanionCoreTests` reads the server fixtures `board*.json`: a full Board, an empty Board, a
computer without the route, no permission, and the answers to a move. `board-goals.json` holds the hand-offs of three
goals. `NeedsYouTests` checks the one number of the Inbox tab, the Board and the app icon with `board-needs-you.json`
and `board-needs-you-answered.json`. `SessionRuntimeIsolationTests` checks that a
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

## Needs you

The Inbox lists the chats that wait for an answer, then the failed runs, failed hand-offs and stuck work of the Board's
Needs you column. The Inbox tab, Needs you on the Board and the app icon show the number of these items. Turn on
notifications for Seira first. The icon changes only while the app is connected.

1. On the computer, make one question of a bot, one failed hand-off, one failed run of an automation and one todo with
   no bot. The Inbox tab and Needs you on the Board show 3. Go to the home screen: the icon shows 3. The todo is in
   To do.
2. The question shows once in the Inbox, as a card to answer. The failed run is in Needs you and not in **Updates**.
3. Tap the failed hand-off in the Inbox: its chat opens. A row without a chat on this phone does nothing.
4. Answer the question: all three numbers are 2. Then use **Move to Done** in the menu of the other two: all three are 0,
   the Inbox says **All caught up**, and the icon has no number.
5. Let a bot send a reply and do not open it: the three numbers do not change.
6. Ask for an approval in a group chat: it shows in the Inbox and in Needs you on the Board, and counts once.
7. With 3 on the icon, close the app, block `/api/board` for a short time and open the app: the icon keeps 3. Until the
   Board is read, the Inbox tab shows the number of chats that wait, and the Inbox does not say **All caught up**. After
   three failed reads the icon shows the number of the tab. Unblock the route and open the app again: all show 3.
8. Change to another computer, then unpair the phone: the number of the old computer goes away both times.
9. Computer without the Board: the Inbox has only the chats that wait for an answer, and the tab and the icon show their
   number.
