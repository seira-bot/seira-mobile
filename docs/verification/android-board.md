# Android Board

The Inbox tab shows the Board next to the list of what needs you. It comes from
`GET /api/board?goals=1`. A menu on a card moves it with `POST /api/board/move`. The tests use made-up data and a loopback server.
Do not pair a verification build with a live desktop.

## Tests

From `android/`:

```sh
./gradlew :core:test --tests '*BoardTest*' --tests '*NeedsYouTest*'
./gradlew :app:testDebugUnitTest --tests '*InboxBoardTest*' --tests '*NavigationTest*'
```

`BoardTest` reads the server fixtures `board*.json`: a full Board, an empty
Board, a computer without the route (404, or 403 that asks a client for the
admin scope), and no permission. It also reads the answers to a move: refused, a
card that is gone, and a computer without the route. `board-goals.json` holds the
hand-offs of three goals. `NeedsYouTest` checks the one number of the Inbox tab,
the Board and the app icon with `board-needs-you.json` and
`board-needs-you-answered.json`. `InboxBoardTest` drives the real Inbox tab. It
also writes a full Board, an empty one, one with menus and one goal, light and dark, to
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
10. Give a bot a goal that it splits between teammates: one card shows how many
    parts are done and how many need you. Its parts do not show as cards. Tap it:
    the parts show as rows, those that need you first. Tap a row: its thread
    opens. Back returns to the goal, and Back again to the Board.
11. Two parts of one goal ask you something: **Needs you** counts two.
12. Older computer that has no goals: every hand-off shows as its own card.

## Needs you

The Inbox lists the chats that wait for an answer, then the failed runs, failed
hand-offs and stuck work of the Board's Needs you column. The Inbox tab, **Needs
you** on the Board and the app icon use the number of these items. Android gets
the icon number only with a notification, and the launcher decides if it draws
it. Use a launcher that shows numbers, and turn on notifications for Seira.

1. On the computer, make one question of a bot, one failed hand-off, one failed
   run of an automation and one todo with no bot. The Inbox tab and **Needs you**
   on the Board show 3. The todo is in **To do**.
2. The question shows once in the Inbox, as a card to answer. The failed run is
   in Needs you and not in the news.
3. Tap the failed hand-off in the Inbox: its chat opens. A row without a chat on
   this phone does nothing.
4. Answer the question: both numbers are 2. Use **Move to Done** in the menu of
   the other two: the tab has no number, the Inbox says
   **All caught up**, and the failed run does not come back as news. Pull down in
   the Inbox to read the Board again at once.
5. With two things in Needs you, put the app in the background and let a bot send
   a reply: the notification carries 2, and the reply does not add to it. Then let
   an automation fail: its notification carries 3. When the computer takes longer
   than two seconds to send the Board, the number is the one from before.
6. Computer without the Board: the Inbox has only the chats that wait for an
   answer, and the tab and the icon use their number.
