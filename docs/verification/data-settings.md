# Data on Android and iOS

With Advanced mode on, Settings > Workspace has a Data page to read only, for a pairing with the admin
scope. `DataSettingsTest`, `DataSettingsScreenTest` (Android) and `DataSettingsTests` (iOS core) cover the
rules with a fake computer. The iOS screen has no automatic test.

The page reads `threads` and `decisions` of `GET /api/config`. The computer leaves out a limit that is off,
so the page says "Turned off" only when the answer has a `threads` object. Storage, the space of each bot,
Trash and Activity are not on the page, because no route for them is open to a phone.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Data row. Turn it on. The row shows in Workspace.
   A pairing without the admin scope has no row.
2. Open the page. Compare each value with Settings > Data on the desktop: Clear old conversations
   automatically, Event log cleanup (Delete old event logs, Limit each event log), and Approval history.
3. Turn the three limits off on the desktop ("Never" for the conversations) and open the page again. Each
   row reads "Turned off".
4. Set the limit of each event log to 0.25 MiB. The page reads "0.25 MiB".
5. Start the computer with the days of the approval history set outside the app
   (`SEIRA_DECISION_RETENTION_DAYS`). A line below the days says that Seira can't change them.
6. Connect to an older computer that sends neither `threads` nor `decisions`. The page says that the
   computer does not send these settings.
7. Tap the rows. Nothing changes: the page has no control that saves.
8. Turn on flight mode, then open the page. It says that the settings could not be loaded.
   Turn flight mode off and tap "Try again".
9. Switch to another computer. The page shows the values of that computer, never the old ones.
10. With TalkBack or VoiceOver on, each row reads its name and its value together.
