# You and your bots on Android and iOS

With Advanced mode on, Settings > Workspace has a "You and your bots" row. The page shows
values of the desktop page with the same name. It has no control that saves.
`YouAndBotsTest`, `YouAndBotsScreenTest` (Android) and `YouAndBotsTests` (iOS core) cover the
rules with a fake computer. The iOS screen has no automatic test.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no "You and your bots" row. Turn it on. The row
   shows in Workspace.
2. Open the page. Compare each value with Settings > You and your bots on the desktop: your
   name, the effort for new bots, and the limits, in the desktop's order.
3. Clear "Memory for bots" on the desktop and open the page again. The row reads "Auto" and
   the number of GB that the desktop shows. The row is absent when the desktop has none.
4. Connect a computer with an older version of Seira. A value that it does not send has no row.
5. Turn on flight mode, then open the page. It says that the settings could not be loaded.
   Turn flight mode off. The values show, also after "Try again".
6. Switch to another computer. The page shows the values of that computer.
   On a Team Cloud, a member who is not an admin sees no Limits, as on the desktop.
7. With TalkBack or VoiceOver on, each row reads its name and its value together.
