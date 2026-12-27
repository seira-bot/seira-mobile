# Phone & devices on Android and iOS

With Advanced mode on, Settings > Workspace has a Phone & devices page to read only, for every pairing.
`PairedPhonesTest`, `PhoneDevicesScreenTest` (Android) and `PairedPhonesTests` (iOS core) cover the rules with a fake
computer. The iOS screen has no automatic test.

The page asks `GET /api/companion/devices` when it opens, when the connection is lost or comes back, and on
"Try again". An older computer answers 403 or 404.
A server answers 404 also to a phone that was paired before servers marked phones, until that phone pairs again. The
page keeps the list only while it is open.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Phone & devices row. Turn it on. The row shows in Workspace, before AI.
   A pairing without the admin scope has the row too.
2. Pair two phones. Open the page. It shows both names. This phone is first and says "This phone". Each one says when
   it was last seen. For a phone that is connected now, the desktop says "Connected" in place of the time.
3. Turn Same Wi-Fi and Anywhere on and off on the computer, and open the page again after each change. The page shows
   the same states.
4. Tap the rows. Nothing changes: a line says that phones are paired and removed on the computer. Pairing and
   notifications on the phone stay where they are.
5. Open the page in flight mode. It says that the paired phones could not be loaded. Turn flight mode off. The list
   comes by itself or after "Try again".
6. Switch to another computer. The page shows the phones of that computer, never the old ones.
7. Pair with a server directly. The page shows the phones of that server and no part about the ways in. Without the
   admin scope it shows only this phone, and says that it may not see the others.
8. Connect to a computer that does not know the request. The page asks for an update.
9. Change the language of the app. The time since a phone was seen is in that language.
10. With TalkBack or VoiceOver on, each row reads its name and its value together.
