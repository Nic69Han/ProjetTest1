# Testing Grappin

Two layers:

| Layer | Where | Runs | What it cannot see |
|---|---|---|---|
| JVM unit tests and Paparazzi screenshots | `app/src/test` | `./gradlew testDebugUnitTest` | Anything that needs a real Android: Room's schema validation, MediaStore, the foreground service, Media3, per-app language |
| On-device smoke tests | `app/src/androidTest` | `./gradlew :app:connectedDebugAndroidTest` | Real-world networks, other OEM behaviour, notifications, yt-dlp sites |

## On-device smoke tests

| Test | What it proves |
|---|---|
| `LaunchAndNavigationTest` | The app starts on the Downloads tab without crashing; Downloads, Player and Settings navigate and come back; Back leaves a Settings sub-page without closing the app |
| `RoomMigrationDeviceTest` | A v1 database (the oldest the app migrates from) opens with `ALL_MIGRATIONS` (the list `GrappinApp` registers), Room's schema validation passes, old rows survive, every DAO table is queryable and writable; a fresh database validates too |
| `DownloadEndToEndTest` | A local MockWebServer (3 MB, Range, ETag / If-Range) is added through `MainViewModel` like the Links tab, reaches COMPLETED, lands in MediaStore `Download/Grappin` with the right size and SHA-256, and the app's delete path removes it. A second test pauses mid-way, resumes and checks the final bytes |
| `PlayerPlaybackTest` | A generated tone placed in `Download/Grappin` reaches `STATE_READY`, plays (position advances) through `PlayerController` and `PlaybackService`, then pauses |
| `LanguageSettingTest` | Settings > Language > Francais shows French strings (tabs, page), then switches back to the system language |

The tests are independent and clean up what they create (files in Downloads, download rows, the temporary database,
the language). They poll with timeouts instead of sleeping. They use the app's real `Application`, database and
`DownloadEngine`, so they share the app's data on the device: use an emulator or a test phone, not a phone whose
downloads you care about (the tests only touch what they create, but they do add and remove files in `Download/Grappin`).

They assume an English device locale (labels are looked up as "Downloads", "Settings", ...), which is the default of the
emulator images. The Android 13+ notification permission is granted by the tests, so no dialog covers the app.

### Run locally

1. Start an emulator (or plug in a device with USB debugging) of **API 29 or higher** (the tests use MediaStore Downloads; the app itself moves to minSdk 30). API 34 `google_apis` x86_64 is what CI uses.
2. Build for its CPU. The project builds arm64-v8a only by default (phones), which an x86_64 emulator cannot install:

   ```
   ./gradlew :app:connectedDebugAndroidTest -PemulatorAbi=true
   ```

   `-PemulatorAbi=true` builds only the x86_64 APK. On an arm64 device or an arm64 emulator (Apple silicon) leave it out.
   `-PallAbis=true` also works (all ABIs plus the universal APK) but builds much more than needed.
3. One test class: `./gradlew :app:connectedDebugAndroidTest -PemulatorAbi=true -Pandroid.testInstrumentationRunnerArguments.class=app.grappin.RoomMigrationDeviceTest`
4. Results: `app/build/reports/androidTests/connected/debug/index.html`.

Just compiling the tests (what a machine without an emulator can check): `./gradlew :app:assembleDebugAndroidTest -PemulatorAbi=true`.

### In CI

The `device-tests` job of `.github/workflows/android-jdownloader.yml` runs on every push to `jdownloader` (and on manual runs), in
parallel with `build`:

- `ubuntu-latest` with KVM enabled (the udev rule documented by `reactivecircus/android-emulator-runner`), API 34 `google_apis` x86_64.
- The AVD and its quick-boot snapshot are cached (`actions/cache`, key `avd-...-api34-google_apis-x86_64-v1`); change the `-v1` suffix to rebuild it. The first run, or a run after a key change, creates the AVD in an extra step.
- Gradle runs `:app:connectedDebugAndroidTest -PemulatorAbi=true`. Only the x86_64 APK is built: it is the only one the emulator can run, and the other ABIs would multiply the native yt-dlp / python / ffmpeg payload. This is a narrower switch than `-PallAbis=true` on purpose; the `build` job still builds arm64 only.
- Nothing is uploaded when the tests pass. On failure the job uploads `device-test-reports` (HTML and XML test results plus the last 5000 logcat lines) for 7 days; that upload never fails the job (`continue-on-error`).

If the job fails with a timeout while waiting for the emulator, re-run it: the runner's hardware is shared and a cold boot can be slow.
