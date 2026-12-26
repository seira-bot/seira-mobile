# Vault on Android and iOS

With Advanced mode on, Settings > Workspace has a Vault page to read only, for a pairing with the admin scope.
`VaultNamesTest`, `VaultScreenTest` (Android) and `VaultNamesTests` (iOS core) cover the rules with a fake computer.
The iOS screen has no automatic test.

The page makes one request, `GET /api/vault`, each time it opens. The answer has names only: the site of each login,
the name of each secret, the bots that may use them, and whether a password manager is connected. An older computer
answers 404, and the page says that the computer needs an update. The page does not show usernames, the source of a
login, when it was last used, or anything of the vaults inside a password manager. It keeps the names only while it
is open.

Check on each phone against a real computer:

1. Turn Advanced mode off. Settings shows no Vault row. Turn it on. The row shows in Workspace, between
   Desktops & browser and Spending. A pairing without the admin scope has no row.
2. Open the page. Compare it with Settings > Vault on the desktop: the same logins and secrets by name, each with the
   same bots. A login with a saved 2FA key says so. No password, secret value, username or code shows.
3. On the computer, let one login be used by one bot, and another by no bot. Open the page again. The first shows the
   name of the bot, and the second says "No bots".
4. Connect 1Password or Bitwarden on the computer. Open the page again. It says that this one is connected.
   Without a password manager, that part is absent.
5. On a computer with an empty Vault, the page says that nothing is saved yet.
6. Tap the rows. Nothing changes: the page has no control that saves, and a line says that the Vault is changed on the
   computer.
7. Open the page in flight mode. It says that the Vault could not be loaded and shows no names. Turn flight mode off.
   The names come by themselves or after "Try again".
8. With the page open, take the admin rights from this pairing on the computer, then turn flight mode on and off. The
   names go away.
9. Switch to another computer. The page shows the names of that computer, never the old ones.
10. Connect to a computer that does not know `GET /api/vault` for a phone. The page asks for an update.
11. With TalkBack or VoiceOver on, each row reads its name and its bots together.
