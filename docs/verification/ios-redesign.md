# iOS redesign: iPhone and iPhone Duo

Use a simulator with the bundled offline fleet. The check needs no computer.

Run `HomeTabBarUITests`, `BoardUITests`, `EstatesUITests`, `DepartmentDeleteUITests`, `DuoLayoutUITests`, `RosterDensityUITests`,
`TeamMemoryUITests`, `ThreadNavigationUITests`, `LiveCallUITests` and `ImageAttachmentLayoutUITests`. Then check by
hand, on iOS 26 or later and on iOS 16 or 17, in Basic and in Advanced mode, in light and in dark.

## iPhone

1. Home: the glass pill on the left shows the computer with a green dot when it is live. It opens Computers,
   Pair a computer and the workspace pages. The capsule on the right holds + and Settings.
   In Advanced mode the workspace pages include Estates; in Basic they do not. With `-board-preview`, Estates lists
   two apps, and Delete asks first and then shows a refusal. `-board-preview-kind` with `empty` shows the empty
   page, and `missing` shows the line for a computer that does not offer the list.
2. Chats, Basic: Bots first with the chief and its orange crown, then each department, then Group chats.
   Tiles are 70 points with a dot for waiting, working or a problem.
3. Chats, Advanced: plain rows, the chief first with no highlight and a gold crown. The chevron opens threads.
4. Long press a bot: Open chat, Profile, Talk, New thread, Pin, Change look.
5. A department's "…" opens a menu with Add bots and New bot here. On a server paired with admin access it also has
   Rename and Delete department. Delete asks first; Cancel changes nothing. For an admin, a computer that says which
   departments are paused adds Pause or Resume department. Pause asks first, Resume does not, and the row changes
   only after the computer answers. An older computer shows no such row. With `-department-delete-preview` and
   `-board-preview`, the servers are made up.
6. When a bot works, the updates pill sits above the tab bar. Tap it: the updates sheet opens.
7. Inbox: decisions stack as cards. Swipe left: the card goes to the back. Swipe right: a confirmation asks
   before anything is sent. Nothing is answered by a swipe alone.
   With `-board-preview`, an Inbox | Board switch sits under the title. The Board lists To do, Working, Needs you
   and Done. Tap a card with a chevron: its chat opens. `-board-preview-kind` with `empty`, `refused` or `offline`
   shows the empty Board, the permission text and the load error. `missing` hides the switch.
8. Automations: List and Calendar segments. Tap a routine: Run now, Edit, Pause or Resume, Delete.
9. Search: title, chips, grouped results, the field at the bottom. Swipe back.
10. Chat: the pill in the middle shows the role and Idle or Working. Your messages are on the accent, a bot's
    replies sit on a panel with its face beside them. The composer is a glass +, a glass field and a glass call.
11. Bot profile: the large face, Message and Change look, then the segments.
12. Settings, Team map, Computers, Connected apps and AI usage: a round glass Back and the title in the middle.
13. Live call: the glow behind the face, glass buttons, the red End.
14. Turn on Reduce Motion, Reduce Transparency, VoiceOver and the largest text size. Nothing is cut or lost.

## iPhone Duo

There is no iPhone Duo simulator in Xcode 26. Launch with `-duo-form closed`, `-duo-form tall` or
`-duo-form open` (landscape) to draw each layout on an ordinary simulator.

1. Closed and Tall: the column on the right holds + and Settings, the updates face, the tabs as icons and
   search. A chat opens beside the column and the column stays.
2. Open: the list on the left of the fold, the chief's chat on the right, the column on the far right. Tap a bot:
   its chat replaces the right side and the list stays.
3. On the device: check that the real screens are told apart as above, with no layout on a normal iPhone in
   landscape.
