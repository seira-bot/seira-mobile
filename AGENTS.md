# Seira mobile agent notes

This repo holds the Seira phone apps: `ios/` (SwiftUI) and `android/` (Kotlin,
Compose). The server and the wire contract live in `seira-bot/seira`.

## Protocol

- The contract is `packages/phone-protocol` and
  `server/testing/fixtures/phone-jobs.json` in `seira-bot/seira`.
- Captured server responses live in `ios/Tests/CompanionCoreTests/Fixtures/`.
  The Android `:core` tests read the same folder.
- Change the server first. Then capture with
  `node scripts/capture-companion-fixtures.mjs --out <empty folder>` in a
  `seira-bot/seira` clone, and copy only your change into the fixtures. The
  fixtures are trimmed, so do not copy the captured files over them. The
  `phone-protocol-sync` skill has the steps.
- Keep `ios/Sources/CompanionCore` and `android/core` in step. The Android
  `:core` module is a port of the Swift package.

## Build and test

- iOS needs macOS and Xcode. Follow `ios/TESTING.md`.
- Android needs JDK 17 and an Android SDK. Follow `android/README.md`.
- Before you claim that a change works, run the matching list in
  `docs/verification/`.

## macOS CI runs

This repo is public, so the standard macOS runners (`macos-latest`, `xcode-27`) cost nothing.
A `*-xlarge` runner costs money. Do not use one.
A macOS run is slow, and only a few macOS jobs can run at one time.
All bots and contributors share that queue.

- Do not use a CI run to find compile errors one at a time.
- Before you start a new run, read the full log and the result bundle of the failed run.
- Fix every failure that you find. Then start one new run.
- To fix a failure, run only the failed part: `ui_test_classes`, `store_devices` or `store_tests`.
- If you have no Mac, use CI as your iOS build. Follow the rules above.
- After three failed runs in a row on one branch, stop and ask a maintainer for help.
- Run the Android unit tests and the debug build on your own machine before you push. CI is the last check.
- Start `ios-testflight.yml` only for a build that goes to testers.

## Comments

Write a comment only for what the code cannot say:

- a license or attribution notice;
- a fact forced by something outside this code (a vendor, SDK, OS, store
  rule or protocol behaviour), with its version when it has one;
- the doc comment of a public contract;
- a link to an upstream issue;
- a security invariant or a known open risk.

Do not narrate what the next line does, restate a name, record history, point
at other files, draw banners or leave commented-out code.

## Local details stay local

A committed file must work on any machine and must not describe one person's
machine or private workflow.

- Never commit an absolute home path, a host name, an SSH alias, a private IP
  address, a user name, signing material, or a secret.
- Keep store signing keys, `google-services.json`, provisioning profiles and
  App Store Connect keys out of git. Load them from CI secrets or local files.
- Keep specs, plans, done notes and research in `internal/` (gitignored).
- Put notes for your own machine in `AGENTS.local.md` (gitignored).
- `node scripts/check-local-leaks.mjs` finds these details in the lines you
  add. The pre-commit hook in `scripts/git-hooks/` runs it on staged lines.
  Put your own user name, host aliases and LAN addresses in `.leakcheck.local`,
  one regular expression per line.
