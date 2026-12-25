# AI on Android and iOS

With Advanced mode on, Settings > Workspace has an AI page to read only, for a pairing with the
admin scope. `AiSettingsTest`, `AiSettingsScreenTest` (Android) and `AiSettingsTests` (iOS core)
cover the rules with a fake computer. The iOS screen has no automatic test.

The page reads `GET /api/config` and `GET /api/instances`, and shows its values only when both
answers arrive. These answers can hold a part of a key, an email, a base URL, a sign-in link and a
path. The app reads only the fields that the page shows. A name that looks like one of those values
gives way to the name of the product, or to "Other AI".

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no AI row. Turn it on. The row shows in Workspace.
   A pairing without the admin scope has no row.
2. Open the page. Compare the names, the order and the values with Settings > AI on the desktop:
   Providers, AI pool, When a limit is reached, Backup model, and Rotate accounts at the usage
   limit. The page lists each account of a provider on its own row, and has no Other services,
   Routing and extraction, or Images.
3. Sign one AI out and turn another one off on the desktop. Open the page again. They read
   "Needs sign-in" and "Turned off".
4. Give an account your email address as its name. The page shows the name of the product.
5. Tap the rows. Nothing changes: the page has no control that saves.
6. Turn on flight mode, then open the page. It says that the settings could not be loaded.
   Turn flight mode off and tap "Try again".
7. Switch to another computer. The page shows the values of that computer, never the old ones.
8. With TalkBack or VoiceOver on, each row reads its name and its value together.
