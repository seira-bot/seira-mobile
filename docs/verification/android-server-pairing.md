# Android server QR pairing

Android now accepts the `/pair#code=…` links printed by `seira serve`
and `seira pair`, as well as the existing desktop companion QR format.
A scan fills a confirmation screen; no request is sent until the user confirms.
The manual form also accepts the server's twelve-character code. Remote public
addresses require HTTPS; HTTP supports `.ts.net` tailnet names, `localhost`,
`.local` names, and local IP literals (private, loopback, link-local, or IPv6
ULA). Use HTTPS or a `.local` name for other local DNS names. The same guard
runs before manual redemption and requests using a saved server bearer.

Run from `android/`, with the Android SDK and JDK configured:

```sh
./gradlew :core:test :app:testDebugUnitTest :app:assemblePreview
```

For focused checks:

```sh
./gradlew :core:test --tests '*Server*PairingTest' \
  :app:testDebugUnitTest --tests '*ServerPairingScreenTest'
```

The core tests cover link validation, exact origin retention, credential-free
identity preflight, server redemption, persisted identity/scopes, separate
bearer storage, server refusals, idempotent retry after a lost response or 429,
replaced server rejection, inactive-server shares and refused descriptor redirects.
Public HTTP never receives a probe or credential; correcting the address to
HTTPS retains the unsubmitted code.
Legacy desktop companion links and stored connections remain supported.

`ServerPairingScreenTest` mounts the real Compose pairing screen and Session
against a disposable loopback server. It injects decoded QR content through
the same invite receiver used by the scanner, confirms that scanning makes no
network requests, taps confirmation, and checks the `/api/auth/pair` request
and saved connection. It also types a server code and retries a 503 with the
same code and attempt id. Scanned and typed codes also survive a 429 refusal
with the same attempt id and the server's retry message. The tests do not
exercise camera hardware or QR decoding.

From the repository root, the existing server contract suite launches its own
isolated harness and verifies pairing, bearer access, event streams and revocation:

```sh
pnpm exec vitest run server/remote-sessions.test.ts
```

Never pair a verification build with the user's live workspace. For a physical
camera check, generate the code from a disposable server and scan that code
inside the Android app. This change does not register arbitrary HTTPS links
with Android's system link handler.

## Local verification — 2026-09-18

- 556 core tests and 919 app tests passed with no failures or skips.
- The five pairing-screen tests also passed with native graphics enabled.
- `:app:assemblePreview` succeeded; the APK's v2 signature verified.
- All 19 `server/remote-sessions.test.ts` tests passed against the isolated harness.
- `pnpm typecheck` passed.
- A second code review found no remaining actionable findings after the retry,
  inactive-share and redirect regressions were added.

The screenshots are real Robolectric renders: the baseline is from main at
`0c327bca`, and the updated form and server confirmation are from this change.
The differing addresses are disposable fixtures.

| Before | After |
| --- | --- |
| ![Six-digit-only form](assets/android-server-pairing/before.png) | ![Desktop or server code form](assets/android-server-pairing/after.png) |

![Confirmation before redeeming a server QR](assets/android-server-pairing/server-confirmation.png)

### Repository-wide checks

`pnpm test` was not fully green: Vitest completed with 7,348 passing tests,
2 failures, 60 skipped and 1 todo. The failure in
`server/delta-context.e2e.test.ts` (delegate source session replay, line 963)
reproduced in a pristine worktree at base `0c327bca`. The Electron case in
`server/local-computer-proxy.test.ts` timed out in the full run but passed
when rerun on both pristine main and this patch. Neither server test nor its
implementation is changed here.

Because that failure stopped the chained command, the remaining stages were
run separately: broker tests (9 passed), Electron node tests (347 passed,
3 skipped), and the packaged-server smoke all passed. Lint and locale checks
also passed. This records the baseline failure; it does not waive or claim a
green repository-wide suite.

### Review follow-up

Public HTTP link and request regressions, plus the 429 retry regression, failed
before the follow-up fix. After it, all Android suites passed again (counts
above), including scanned and manual 429 retry with an unchanged request body.
Correcting a rejected public HTTP origin to HTTPS also succeeds with the same
unsubmitted code. The server's rate-limit message remains visible. The new
transport restriction applies to server sessions; legacy companion behavior
is unchanged. Independent review found no remaining actionable findings.

Final run: `/tmp/moca198-review-final.log`. The earlier repository-wide
baseline failures above remain documented; that suite was not rerun for
these Android-only follow-up changes.

### Seira design pass

The pairing screen now follows the Seira design: a viewfinder with a torch
button, one status line, and a bottom card. The scan, address, code and
confirmation steps keep their existing behaviour and tests.

- Entering the screen still asks for no permission and starts no search.
  The camera starts when the person taps Scan QR Code. The nearby search
  starts when they tap Enter a code instead.
- The torch button appears only on a phone that has a flash unit. It has a
  48 dp target and a label that names the action.
- The connected card is drawn by `PairConnectedCard`. The root screen leaves
  pairing as soon as pairing succeeds, so the card is verified from its own
  render and screenshot, not from a live pairing.
- `PairDesignTest`, `SettingsDesignTest` and `SettingsPairScreenshotTest`
  cover the new surface. Light and dark renders are written to
  `android/app/build/design-screens/`.

### Sign in with email

Use a test server with email sign-in on, an HTTPS or Tailscale address, and a
mailbox that you can read. The server must say `emailSignIn` and
`appEmailSignIn` in its environment.

1. Enter the server address. **Sign in with email** appears under the code entry.
2. Enter the same address as `http://<LAN address>`. No email action appears, and
   the app sends no request for it.
3. Tap **Sign in with email**. The card names the server: the host, with the port
   only when it is not 443 for HTTPS or 80 for HTTP.
4. Enter an address on the server's sign-in list and tap **Send code**. The card
   asks for the 8-digit code and says to use it only if the email names the same
   server. Compare that name with the email's subject.
5. Enter a wrong code. The server's message shows, the address stays and the code
   field clears. Enter the right code. The app opens the server.
6. Paste `https://<host>/pair?email=<address>` into the address field. The app
   chooses the server and fills the address. It sends nothing until you tap
   **Send code**.

`EmailSignInTest` (`:core`) covers the requests, the protected-route rule, the
refused redirect, the time limits and the server name.
`ServerPairingScreenTest.emailSignInIsNeverOfferedOverALocalHttpAddress` covers
the screen on a local HTTP address.
