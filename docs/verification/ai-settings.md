# AI on Android and iOS

With Advanced mode on, Settings > Workspace has an AI page to read only, for a pairing with the
admin scope. `AiSettingsTest`, `AiSettingsScreenTest` (Android) and `AiSettingsTests` (iOS core)
cover the rules with a fake computer. The iOS screen has no automatic test.

The page reads `GET /api/config` and `GET /api/instances`, and shows its values only when both
answers arrive. These answers can hold a part of a key, an email, a base URL, an account id, a
sign-in link and a path. The app reads only the fields that the page shows. A name that looks like one
of those values gives way to the name of the product, or to "Other AI".

Routing and extraction, and Images, read `decider` and `imageGen`. A provider that this app does not
know reads "Other AI". Neither that one nor a custom endpoint shows a model.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no AI row. Turn it on. The row shows in Workspace.
   A pairing without the admin scope has no row.
2. Open the page. Compare the names, the order and the values with Settings > AI on the desktop:
   Providers, AI pool, When a limit is reached, Backup model, Rotate accounts at the usage limit,
   Routing and extraction, and Images. The page lists each account of a provider on its own row,
   shows the model of an image provider by its id, and has no Other services.
3. Sign one AI out and turn another one off on the desktop. Open the page again. They read
   "Needs sign-in" and "Turned off".
4. Give an account your email address as its name. The page shows the name of the product.
5. In Routing and extraction, compare the switch, the provider that decides now, and Who answers in
   rooms. While another key stands in for the provider that you picked, the page names the one that
   decides. Without a key the page reads "Not set up" and names no provider.
6. In Images, set a custom backup provider. The page reads "Custom endpoint" and shows neither its
   address nor its model. Set the backup to None. The page reads "None".
   Remove the key of the base provider while the backup has one. Status reads "Ready with the backup
   only". Pick a GPT-Image-2.6 model of OpenAI. Detail level shows below Images per reply, with the
   desktop's value. With another model the row is absent.
7. Connect to an older computer that sends neither group. The page ends at Rotate accounts at the
   usage limit.
8. Tap the rows. Nothing changes: the page has no control that saves.
9. Turn on flight mode, then open the page. It says that the settings could not be loaded.
   Turn flight mode off and tap "Try again".
10. Switch to another computer. The page shows the values of that computer, never the old ones.
11. With TalkBack or VoiceOver on, each row reads its name and its value together.
