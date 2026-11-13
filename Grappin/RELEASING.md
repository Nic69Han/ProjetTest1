# Releasing Grappin

## Versions (SemVer 2.0.0)

`version.properties` is the single source of truth (`version=1.0.0` is the version being prepared). Gradle reads it for `versionName` and
`versionCode`. `-PversionName=...` is a local tool only (to try a pre-release build without editing the file): it goes through the same
validation but bypasses the tag check, and CI never uses it.

Allowed forms, anything else fails at configuration time with a clear message:

| Form | Meaning |
| --- | --- |
| `X.Y.Z` | stable release |
| `X.Y.Z-alpha.N` | early test build |
| `X.Y.Z-beta.N` | beta |
| `X.Y.Z-rc.N` | release candidate |

`N` starts at 1 (no leading zeros). Precedence is the SemVer one: `1.1.0-alpha.1 < 1.1.0-beta.1 < 1.1.0-beta.2 < 1.1.0-rc.1 < 1.1.0 < 1.1.1-beta.1 < 1.2.0`.
Build metadata (`+...`) is never written in `version.properties`; only debug builds add it (see below).

## versionCode

```
versionCode = major * 1_000_000 + minor * 10_000 + patch * 100 + stage
stage: alpha.N = 10 + N (N 1..29)   beta.N = 40 + N (N 1..29)   rc.N = 70 + N (N 1..28)   stable = 99
```

Limits: major <= 999, minor <= 99, patch <= 99. `rc.29` is refused because it would equal the code of the stable release (99).
Examples: `1.0.0` = 1000099, `1.1.0-beta.2` = 1010042, `1.1.0` = 1010099. The code therefore grows in SemVer order, pre-releases included,
so Android never sees an update as a downgrade. The rule lives in one place (`buildSrc/.../AppVersioning.kt`, unit-tested against
`Version.compareTo`); the workflow gets the numbers from `./gradlew -q printVersion`.

## Cutting a beta

1. Set `version=1.1.0-beta.1` in `version.properties`.
2. Write `release-notes/1.1.0-beta.1.md` (it is what the GitHub release and the in-app "What's new" show; the release fails without it).
3. Update `CHANGELOG.md` (Unreleased section), commit.
4. `git tag v1.1.0-beta.1 && git push origin v1.1.0-beta.1`.

The workflow refuses a tag that does not equal `version.properties`, then builds, signs and publishes a GitHub release in
`Nic69Han/Grappin` flagged **pre-release** (never "latest").

## Promoting to stable

Do not re-tag the beta: set `version=1.1.0` (after the last `-rc.N`), write `release-notes/1.1.0.md`, commit and tag `v1.1.0`.
A stable tag is published with `--latest`. Users on the beta channel receive it as an update (1.1.0 > 1.1.0-rc.2).

## What users receive

- Stable channel (default of a stable build, "Beta updates" off): only the GitHub "latest" release, so no pre-release, ever.
- Beta channel ("Beta updates" on): the best of the 15 most recent releases, pre-releases and stable alike, if newer than the installed one.
- The channel is the user's explicit choice, stored under its own key (`betaUpdatesChoice`, written only when the switch is toggled; the old
  `betaUpdates` key was saved with every settings change and is ignored). The first time a pre-release build runs without a choice, it records
  "beta on". So a tester who installs the following stable release stays on the beta channel (the update sheet of that stable release says so and
  points to Settings > Updates to turn it off).

## Debug and local builds

Debug builds are named `<version>+debug.<short git sha>` (`+debug` without git). The `+...` part is build metadata and is ignored when versions
are compared, so the updater treats the build as exactly `<version>`. The versionCode is the same as the release code of that version. Android
refuses to install a *lower* code over a higher one; with an equal or higher code the install is an update. In practice a debug build still
cannot replace a release (different signing keys: Android asks to uninstall first), and a release APK installed over a debug build needs the same.

## CHANGELOG

`CHANGELOG.md` follows Keep a Changelog. `release-notes/<version>.md` is what the GitHub release shows (and the app's update sheet); the
changelog is the developer-facing history.
