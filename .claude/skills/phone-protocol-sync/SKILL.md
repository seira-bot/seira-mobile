---
name: phone-protocol-sync
description: "Use when a phone app change needs a new or changed server field, route, or event, when a CompanionCore or android core model does not match a server response, or when the fixtures in ios/Tests/CompanionCoreTests/Fixtures must change."
---

# Change the phone protocol

The server owns the contract. The phone apps follow it. Change the server first, then take the new data from a capture, then change both apps in one pull request.

| Part | Where |
|---|---|
| Wire types | `packages/phone-protocol/src/` in `seira-bot/seira` |
| Routes that a phone may call | `companion/src/routes.ts` in `seira-bot/seira`. The sidecar refuses a route that this file does not list. |
| Routes that a Team Cloud member's phone may call | `CLIENT_ALLOW` in `server/request-auth.ts` in `seira-bot/seira`. A route that it does not list stays admin-only. |
| Contract fixture for phone jobs only | `server/testing/fixtures/phone-jobs.json` in `seira-bot/seira`, checked by `server/phones/fixture.test.ts` |
| Server responses that the apps decode | `ios/Tests/CompanionCoreTests/Fixtures/` in this repo. The Android `:core` tests read the same folder. |
| iOS client | `ios/Sources/CompanionCore/`, views in `ios/App/` |
| Android client | `android/core/` (a port of the Swift package), views in `android/app/` |

## Steps

1. **Server.** In a `seira-bot/seira` clone, change `packages/phone-protocol/src/` and the server. For a new route, add it to `companion/src/routes.ts`. If a Team Cloud member's phone may call it, also add it to `CLIENT_ALLOW` in `server/request-auth.ts`. Run:
   ```sh
   pnpm exec vitest run server/phones/ companion/test/routes.test.ts server/request-auth.test.ts
   pnpm typecheck
   ```
   Also run the tests of each server file that you changed. If the capture in step 2 does not set up data that shows your change, extend `scripts/capture-companion-fixtures.mjs` in the same pull request. Open that pull request first. The phone change waits until it merges.
2. **Capture.** In the `seira-bot/seira` clone, on a commit that has the server change, after `pnpm install`, capture into a new empty folder outside this repo:
   ```sh
   node scripts/capture-companion-fixtures.mjs --out <empty folder>
   ```
   The script runs a real harness against a temporary home folder and the fake engine. It does not read your Seira data. It writes up to 16 files. Ids, times, colors, and texts are different in each capture.
3. **Port only your change.** Do not copy the captured files over the folder. The fixtures in this repo are trimmed to what the tests read, and the script does not write some of them (for example `options-card.json`, `phone-workspaces.json`, and `suggested-replies-cases.json`). The capture also writes `task-suggestions.json`, which this repo does not use.
   - Search the capture for your new or changed key. Copy only that key and its value. Take the value from the capture. Do not write a value from memory.
   - Some fixtures are samples of an older server. For example, `bots-full.json` has no avatar fields, and `testOldAndNewAvatarProfilesDecodeTogether` checks that. Do not add a new field to such a sample.
   - Put a new field in its own fixture (for example `bot-avatar-profile.json`). Start that file from one object of the capture. Remove the keys that your test does not read, and keep the new key with its captured value. Keep a test that decodes the older sample without the field.
   - Then check the result:
     ```sh
     git diff ios/Tests/CompanionCoreTests/Fixtures
     node scripts/check-local-leaks.mjs
     ```
     The diff must show only your new or changed keys.
4. **Both clients.** Change `ios/Sources/CompanionCore/` and `android/core/` in the same pull request. Keep names and decoding rules the same on both sides. Then change the views in `ios/App/` and `android/app/`.
5. **Older servers.** Make a new field optional, with a default. An older desktop omits it, and the phone must still work.
6. **Tests.** Android, from `android/`: `./gradlew cleanTest :core:test` (`gradlew.bat` on Windows). iOS, with a Mac: `swift test --package-path ios`. Without a Mac, CI runs the Swift tests on the pull request. Then use the `verify-seira-mobile` skill.

## Protocol names

Some identifiers keep the old upstream name, for example the `openmausbot://` scheme and the `_openmausbot._tcp` service. Change such a name only after the server changes it.

## Common mistakes

| Mistake | Result |
|---|---|
| Phone change before the server merges | The fixtures describe a server that does not exist. |
| A new route without an entry in `companion/src/routes.ts` | The phone gets a refusal from every desktop. |
| A new route without an entry in `CLIENT_ALLOW` | The phone of a Team Cloud member gets a refusal. |
| A fixture value written from memory, not from a capture | The test passes, but the real server sends other data. |
| Captured files copied over the whole folder | The trims and the older-server samples are lost, and thousands of changed lines hide your change. |
| A required new field | The phone fails against every desktop that has not updated. |
| Swift change without the Kotlin port | The Android app reads the response in a different way. |
