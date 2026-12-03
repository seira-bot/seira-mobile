---
name: verify-seira-mobile
description: "Use after a change under android/ or ios/ in seira-bot/seira-mobile, before you say that it works, push, or open a pull request, and when the Android, iOS, or Names CI job fails."
---

# Verify the Seira phone apps

Run the checks of the platform that you changed on your own machine first. CI is the last check, not the first. A macOS run is slow, and all contributors share the macOS queue.

Never pair a verification build with your own live desktop, and never send test messages to your real bots. The suites use synthetic data and loopback servers.

## Every change

```sh
git config core.hooksPath scripts/git-hooks
node scripts/check-local-leaks.mjs
node scripts/check-legacy-names.mjs
node --test scripts/check-legacy-names.test.mjs
```

For a change under `ios/`, also run this check. It needs only bash, so it works without a Mac. On Windows, run it in Git Bash:

```sh
bash scripts/check-ios-view-shims.sh
```

The pre-commit hook runs the leak check on staged lines. Put your own user name, host names, and LAN addresses in `.leakcheck.local` (gitignored), one regular expression per line.

## Android (`android/`)

You need JDK 17 and an Android SDK with the platform `android-37.0` (`sdkmanager "platforms;android-37.0"`). Run from `android/`:

```sh
./gradlew cleanTest :core:test :app:testDebugUnitTest :app:assembleDebug :app:verifyReleaseLauncherManifest
node ../scripts/check-release-signing.mjs
```

This is the same set as `.github/workflows/android.yml`. Keep `cleanTest`: a fast `BUILD SUCCESSFUL` without it can mean that no test ran.

- On Windows, use `gradlew.bat` with the same arguments. `check-release-signing.mjs` starts `./gradlew` itself and does not run on Windows. CI runs it. If you change the release signing setup, run it on macOS or Linux.
- If Gradle runs out of memory, add `--max-workers=2 -Pkotlin.compiler.execution.strategy=in-process`.

| You changed | Also do |
|---|---|
| Strings in `app/src/main/res/values` | Translate each new or changed key in every language in the same PR. From the repo root, run `node scripts/android-locale.mjs check`. It prints `<code>: missing <key>` and `<code>: stale <key>`. For each language code, write a JSON file with only those keys (`{"<key>": "<text>"}`) and run `node scripts/android-locale.mjs import --lang <code> --in <file.json>`. Run `check` again: it must print `0 problems`. The `Android strings` workflow runs `check` on each pull request that changes the strings. |
| `android/core` | Make the same change in `ios/Sources/CompanionCore`. Use the `phone-protocol-sync` skill. |

## iOS (`ios/`)

| You changed | Also do |
|---|---|
| Text in a SwiftUI view | Add the key to `ios/App/Localizable.xcstrings` with every language. The key is the English text. Write `%@` for an inserted text and `%lld` for an inserted integer, for example `Hide %@'s threads`. Then run `node --test scripts/ios-strings.test.mjs` from the repo root, on any machine. It checks only the keys in the catalog, so it does not find a key that you forgot to add. The `iOS strings` workflow runs it on each pull request that changes the catalog. |
| `ios/Sources/CompanionCore` | Make the same change in `android/core`. Use the `phone-protocol-sync` skill. |

### With a Mac and Xcode

From the repo root:

```sh
swift test --package-path ios
cd ios && xcodegen generate
```

Then build what CI builds on each pull request. Copy the `xcodebuild` command of these two steps in `.github/workflows/ios.yml`, and replace `$RUNNER_TEMP` with a local folder:

- "Build the app, the extensions and the UI test bundle" (scheme `SeiraCompanion`, iOS Simulator).
- "Build the app and the Mac UI test bundle for Mac Catalyst" (scheme `SeiraCompanionMacStore`).

Then run the step "No Swift expression or body over the type-check limit" on the log of the first build. It fails when one expression or body takes more than 1500 ms to type-check.

Run `xcodegen generate` again after a pull that adds a file to `ios/App/`. `ios/TESTING.md`, from Stage 1, has the simulator and device steps.

### Without a Mac

Use CI as your iOS build. A pull request that changes `ios/**` starts `ios.yml`. CI runs `xcodegen generate` itself.

1. Push one complete change.
2. When the run fails, read the full log. The build step prints every compile error:
   ```sh
   gh run view <run id> --log-failed
   ```
3. Fix every failure that you find. Then push again.
4. UI tests run only when a person starts `ios.yml` by hand. This needs write access to the repo. Without it, ask a maintainer in the pull request. Start only the classes that you need. A class is a file in `ios/UITests/` whose name ends in `UITests.swift`, without `.swift`. Separate the names with spaces:
   ```sh
   gh workflow run ios.yml --ref <branch> -f ui_tests=true -f ui_test_classes="ThreadNavigationUITests ApprovalCardUITests"
   ```
   When the UI tests fail, the run keeps the result bundle as the artifact `ios-ui-tests-<run id>-<attempt>`. Get it with `gh run download <run id>`.

Follow the macOS CI rules in `AGENTS.md`.

## Feature behavior

Before you say that a feature works, run the matching list in `docs/verification/` (for example `android-threads.md`, `ios-transcript.md`). Each list names the tests and the manual steps.

## Common mistakes

| Mistake | Result |
|---|---|
| Gradle without `cleanTest` | A cached result. You did not run the tests. |
| New English string on one platform only, or a changed string without new translations | The app shows English or an old text in another language. |
| iOS compile errors found one CI run at a time | Many slow macOS runs. Fix all errors from one log. |
| Change in `android/core` without `CompanionCore` | The two apps read the same server data in different ways. |
| `xcodegen generate` not run after a new file in `ios/App/` | The Xcode project does not compile the new file. |
