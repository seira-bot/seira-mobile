# Import & export on Android and iOS

With Advanced mode on, Settings > Workspace has an Import & export page, for a pairing with the admin scope. Import in
the New menu, after Templates, opens the same page. The page only says where each import and export is: a computer
refuses a phone that asks for one. `ImportExportScreenTest` (Android) covers the rows, their order and who has the page.
`HomeDrawerScopeTest` covers Import in the New menu. The iOS screens have no automatic test.

The page makes no request, so it is the same for every computer. A computer older than 0.1.233 has no "Move in from
another server".

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Import & export row. Turn it on. The row shows in Workspace, between
   Spending and Data. A pairing without the admin scope has no row.
2. Open the page. Compare it with Settings > Import & export on the desktop: the same two parts, and the rows in the
   same order. On the desktop, Grok Bot is a row under "Move from another AI".
3. Tap the rows. Nothing happens. A line at the top says where to go on the computer.
4. Turn on flight mode and open the page. It shows the same rows.
5. With the page open, switch to a computer whose pairing has no admin scope. The page closes.
6. With TalkBack or VoiceOver on, each part and each row reads its name.
7. Open the New menu: "New" in the drawer on Android, + in the home bar on iOS. Import is the row after Templates. On
   iOS, New chat in that menu has it too. Tap Import. The page opens, and going back returns to the home screen, not to
   Settings. In Simple mode, and for a pairing without the admin scope, there is no Import.
