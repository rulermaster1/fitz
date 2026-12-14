# Contributing to Fitz

Thanks for helping. Fitz is licensed GPL-3.0-or-later; by submitting a contribution you agree it is licensed under
the same terms.

## Reporting bugs

The easiest way is from inside the app: **Hub › System › Report a bug**, or ask Fitz to "file a bug about …".
It prepares a report with scrubbed diagnostics that you review before anything is sent. You can also open an issue
directly using the bug template. Please never paste API keys or personal data into issues.

## Development setup

- JDK 17+ and the Android SDK (compileSdk 36). Android Studio works, but the Gradle wrapper is enough.
- `./gradlew assembleDebug` builds; `./gradlew testDebugUnitTest` runs the unit tests.
- Test on a device or emulator with the accessibility service enabled. To exercise the agent loop without a paid API
  key, run `python3 tools/mock_llm.py` and set the Custom provider's URL to `http://10.0.2.2:8765/v1`
  (emulator → host).
- Read [docs/DESIGN.md](docs/DESIGN.md) before UI work: colours, type, spacing and motion tokens are defined there
  and in `ui/theme` / `ui/motion`. Keep battery rules (§8) in mind: nothing runs, animates or listens while idle.

## Pull requests

- Keep changes focused; one feature or fix per PR, with a short description of what and why.
- Run the unit tests and build before submitting; include screenshots for UI changes.
- New tools for the agent must declare an honest `riskFor()` level; anything irreversible goes through confirmation.
- Never commit secrets: `local.properties`, keystores and `keystore.properties` are git-ignored — keep it that way.

## Releases

Maintainers only. The release key never enters the repository.

1. Create `~/.fitz/keystore.properties` pointing at your keystore (`storeFile`, `storePassword`, `keyAlias`,
   `keyPassword`).
2. Bump `versionCode` and `versionName` in `app/build.gradle.kts` and add a section to `CHANGELOG.md`.
3. Run `scripts/release.sh`. It builds and signs the release APK, writes its SHA-256, and publishes a GitHub release
   tagged `v<versionName>` with assets `fitz-<versionName>.apk` and `fitz-<versionName>.apk.sha256` — the names the
   in-app updater looks for.

Every release must be signed with the same key, or installed apps will refuse the update.

## Triage

Reports filed from the app carry a hidden marker (`<!-- fitz-report:<id> -->`). Fitz finds its users' issues by that
marker through GitHub's public API (no token) and shows each reporter whether the fix is in their installed version.
It reads only the issue's state, labels and milestone, so please triage with these conventions:

- **Fixed:** set the issue's **milestone** to the version that ships the fix, named as the bare version (`0.9.1`, not
  `Release 0.9.1`), and close it as completed. If milestones aren't practical, add a label `fixed-in:0.9.1` instead
  (the label wins over the milestone and counts even while the issue is still open).
- **Status labels:** `planned`, `in-progress`, `needs-info` (the reporter is asked to reply on the issue).
- **Not fixing:** `wontfix` or `duplicate` (or close as *not planned*).
- Type labels set by the templates: `bug`, `enhancement` (feature request), `change` (change request); reports
  drafted by the agent also get `agent-report`, crash reports `crash`.

The app compares versions as semver against the installed version and the latest GitHub release, so a fix shows as
"included in your version", "update available", or "not released yet". Publish the release (see Releases) for an
"update available" status to appear.
