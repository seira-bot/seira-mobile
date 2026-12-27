# People on Android and iOS

With Advanced mode on, Settings > Workspace has a People page to read only, for a pairing with the admin scope.
`PeopleSummaryTest`, `PeopleScreenTest` (Android) and `PeopleSummaryTests` (iOS core) cover the rules with a fake
computer. The iOS screen has no automatic test.

Both the page and the Settings screen ask `GET /api/people/summary`. Settings asks once per connection and keeps only
whether the row shows: a computer that is not shared and My Cloud have no row. The page asks when it opens, when the
connection is lost or comes back, and on "Try again", and keeps the list only while it is open. An older computer
answers 404, and the page asks for an update.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no People row. Turn it on. The row shows in Workspace, after Data. A pairing
   without the admin scope has no row.
2. Open the page on a server with people. Compare it with Settings > People on the desktop: the same addresses and
   roles in the same order. Each person who is signed in shows when they were last seen and the number of devices.
   Someone with no device says "Not signed in now".
3. Add an `@domain` entry on the computer. Open the page again. It says "Everyone at" with the domain. A person who
   came in through it says so.
4. On the free plan, the page shows how many places are used and how many the plan allows. With Premium it shows no
   limit. The page has no link to buy anything.
5. On a computer whose people an organization's Admin manages, the page says so and shows who signed in there.
6. On a computer that is not shared, and on My Cloud, Settings shows no People row. Share the computer and open Settings
   again: the row shows. Stop the sharing with the page open and open the page again: there is no list.
7. On a Team Cloud, the page says that the list is not kept there.
8. Tap the rows. Nothing changes: a line says that people are changed on the computer, and that bot access is set there.
9. Open Settings, then turn flight mode on and open the page. It says that the people could not be loaded. Turn flight
   mode off. The list comes by itself or after "Try again".
10. With the page open, take the admin rights from this pairing on the computer, then turn flight mode on and off. The
    list goes away.
11. Switch to another computer. The page shows the people of that computer, never the old ones.
12. Connect to a computer that does not know the request. The page asks for an update.
13. With TalkBack or VoiceOver on, each row reads the address and its details together.
