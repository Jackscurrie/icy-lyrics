# Installed release smoke tests

This independent Android library generates a self-instrumenting test APK. It has
no app/project dependency, `targetProjectPath`, app class imports, or production
keep rules. UIAutomator observes the already-installed, signed, non-debuggable
APK from another process. The release under test is the exact distributable APK.

Build from `android-v2` (coordinate with other Gradle builds):

```powershell
.\gradlew.bat :release-smoke:assembleDebugAndroidTest
```

Install the desired final release APK separately, then install the test APK onto
a dedicated test emulator. Always supply the selected emulator serial:

```powershell
adb -s emulator-5554 install -r release-smoke/build/outputs/apk/androidTest/debug/release-smoke-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w `
  -e icyTargetPackage com.icy.lyrics `
  -e icyExpectedVersion 1.3.3 -e icyExpectedVersionCode 16 `
  -e icyTv false -e icyAllowListenerGrant true `
  com.icy.lyrics.releasesmoke.test/androidx.test.runner.AndroidJUnitRunner
```

For GitHub use `com.icy.lyrics.github`, version `1.3.3`, code `16`. For TV use
`com.icy.lyrics`, version `1.2.4`, code `13`, and `-e icyTv true` on a TV emulator.
The phone and TV Play APKs share a package ID, so test them on separate emulators.

`icyAllowListenerGrant` defaults to false. Opt in only on an owned disposable
emulator: the suite grants notification-listener access to the specified Icy
package when necessary, restores any grant it added, and refuses to grant on a
physical device. Without opt-in, onboarding/Android Settings navigation still
runs; main-screen tests require access to have already been granted. No app data,
accounts, files, or Spotify library entries are modified.

The suite checks expected version/code, non-debuggable status, cold launch,
notification-access instructions and settings navigation, app Settings, and Back.
TV uses D-pad navigation to Settings. The additional TV player/media-menu test
requires a real Spotify MediaSession and reports skipped when none is available;
it never fabricates a Spotify session or silently counts unavailable coverage as
passing. It changes TV view/menu selection without pausing, seeking, or skipping
the playing track. Existing debug instrumentation covers app-internal fixtures;
these external checks separately validate the optimized release artifact.

UIAutomator 2.4.0 is the pinned official stable release:
https://developer.android.com/jetpack/androidx/releases/test-uiautomator
