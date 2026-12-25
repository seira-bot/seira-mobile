# Announcements on Android and iOS

With Advanced mode on, Settings > Help has an Announcements row. `AnnouncementsTest`,
`AnnouncementsScreenTest` (Android) and `AnnouncementsTests` (iOS core) cover the rules
with a fake computer. The iOS screen has no automatic test.

The computer must send `branded` in `GET /api/announcements`. An older computer does not,
and the row stays hidden.

Check on each phone against a real computer:

1. Turn Advanced mode off. Help shows no Announcements row. Turn it on. The row shows after
   What's new, with a dot when a card is unread.
2. Open the page. The cards are the newest first, with the date, and with "Sponsor" beside
   the date of a sponsor card. Compare them with the desktop: cards whose button opens a
   place of the desktop app are not on the phone.
3. Tap the button of a card. The address opens in the browser.
4. Go back. The dot is gone, and it stays gone after a restart of the app.
5. Switch to another computer. Its row has its own dot.
6. Turn announcements off on the computer, then open Settings again. The row is gone.
7. Turn on flight mode, then open the page. It says that the announcements could not be
   loaded. Turn flight mode off and tap "Try again".
8. Change the language of the app. Cards that have that language change with it. The dates
   stay the same as on the desktop, which dates a card in UTC.
9. With TalkBack or VoiceOver on, the row reads "New announcements" while it has the dot.
