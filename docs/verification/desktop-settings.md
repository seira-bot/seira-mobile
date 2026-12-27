# Desktops & browser on Android and iOS

With Advanced mode on, Settings > Workspace has a Desktops & browser page to read only.
`DesktopSettingsTest`, `DesktopSettingsScreenTest` (Android) and `DesktopSettingsTests`
(iOS core) cover the rules with a fake computer. The iOS screen has no automatic test.

The page reads `GET /api/config`. The search engine is not in that answer, so the page does
not show it. Cloud VM shows only for an older computer that still sends `box`.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Desktops & browser row. Turn it on. The row
   shows in Workspace.
2. Open the page. Compare the names, the order and the values with Settings > Desktops &
   browser on the computer. Repeat computer tasks without AI shows only for a Mac.
3. Tap the rows. Nothing changes: the page has no control that saves.
4. On the computer, turn the built-in browser off and add a browser profile. Open the page
   again. It shows both changes.
5. Turn on flight mode, then open the page. It says that the settings could not be loaded,
   and shows no row as turned off. Turn flight mode off and tap "Try again".
6. Switch to another computer. The page shows the settings of that computer.
