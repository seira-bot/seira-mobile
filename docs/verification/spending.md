# Spending on Android and iOS

With Advanced mode on, Settings > Workspace has a Spending page to read only, for a pairing with the admin
scope. `SpendingReportTest`, `SpendingScreenTest` (Android) and `SpendingReportTests` (iOS core) cover the rules
with a fake computer. The iOS screen has no automatic test.

The page makes one request for each period: `GET /api/usage` with `groupBy=bot` and `splitBy=model`. It adds up
the split to show the models. The names of the models come from `GET /api/instances`; without them the page shows
the ids. As on the desktop, a list has the eight bots or models with the most tokens, and a period is a number of
days in UTC. An older computer answers 404, and the page says that the computer needs an update. Single runs,
chats, "Needs a look" and the CSV export are not on the page.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Spending row. Turn it on. The row shows in Workspace.
   A pairing without the admin scope has no row.
2. Open the page. It shows "This month". Compare Cost and Tokens with the summary of Settings > Spending on the
   desktop, and the two lists with "Where it went" by bot and by model: the same names, order and numbers.
   The desktop counts whole runs that you may see, and the phone counts the work inside the period. So a run that
   crosses midnight UTC at an end of the period, or a chat that is hidden from you, gives a small difference.
3. Choose each period on both. The numbers match. While a period loads, the page shows no numbers of another one.
4. With an AI signed in with a subscription, a line below the summary says which part is not billed.
   With a model that has no price, a line says how many turns the total leaves out.
5. On a computer with a monthly spend limit, the page shows how much of it is used this month, also when another
   period is chosen. On a computer without one, that part is absent.
6. Choose a period in which no bot worked. The page says that nothing was spent.
7. Tap the rows. Nothing changes: the page has no control that saves, and a line says that budgets and limits are
   changed on the computer.
8. Turn on flight mode, then choose another period. The page says that spending could not be loaded.
   Turn flight mode off. The numbers come by themselves or after "Try again".
9. Switch to another computer. The page shows the numbers of that computer, never the old ones.
10. Connect to a computer that does not know `GET /api/usage` for a phone. The page asks for an update and shows no
    period.
11. With TalkBack or VoiceOver on, each row reads its name and its value together, and the chosen period is read.
