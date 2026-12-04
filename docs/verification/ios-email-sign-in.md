# iOS email sign-in

Use a server that offers email sign-in in the app, or a test server with the same capabilities.
The server must use HTTPS or Tailscale.
Delete the app first, or remove the paired computer, so the pairing screen shows.

Run `EmailSignInTests` and `ServerPairingTests`. Then check by hand:

1. Open the pairing screen. Enter the server address. Tap "Continue".
2. The card shows "Sign in with email" under "Connect".
3. Tap "Sign in with email". Enter an address that has no access. Tap "Send code". The server message shows and the address stays.
4. Enter an address that has access. Tap "Send code". The text above the code field shows the address.
5. Enter a wrong code. Tap "Sign in". The server message shows and the code field is empty.
6. Tap "Send a new code". Enter the new code. Tap "Sign in". The pairing screen closes and the server opens.
7. Choose a server with no email sign-in. The "Sign in with email" button does not show.
8. Open a link `https://<host>/pair?email=<address>` in the manual address field. The card shows the email address field with the address filled, and "Send code".
9. Scan a QR code with the same link. The result is the same as step 8.
10. Tap "Use a sign-in code instead". The code entry shows again.
11. Enter a server address that uses plain HTTP on the local network. The "Sign in with email" button does not show.
12. On the email address step, a line under the field reads "Signing in to" and the server host. A port shows only when it is not 443 for HTTPS or 80 for HTTP.
13. On the code step, a line under the field reads "Use the code only if the email names" and the same host. The host and port match the sign-in email exactly.
14. Change the app language. Every new text changes.
15. Put a server behind a redirect that points to another host. Tap "Send code". An error shows and no code is sent to the other host.
