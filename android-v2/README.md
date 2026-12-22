# Icy Lyrics Android v2

A clean Android rewrite of Icy Lyrics for Android 13+ phones and Android 11+ Google TV devices. It lives beside the original `android/` prototype, which remains untouched. Public Google Play phone and TV flavors retain the existing application id: `com.icy.lyrics`.

## What is implemented

- Spotify-only now-playing discovery and transport control through Android's `MediaSession` notification-listener access. Playback does not depend on Spotify Web API polling.
- Portrait player with artwork, title/artist, transport controls, seek bar, source badge, and animated lyrics.
- Four bounded landscape modes in desktop order: artwork, artwork with titles, mixed, and lyrics. Tap the left/right screen edges to move between them; the mixed/lyrics transition retains and moves one live lyric scene.
- Desktop lyric behavior for static, line-synced, and syllable-synced lyrics: timing gradients, analytic word/letter springs, held-word letter emphasis, Reveal, interludes, background vocals, duet lanes, RTL text, transliterations, focus transitions, and tap-to-seek.
- Desktop-style Kawarp artwork background using an Android runtime shader. The background can be animated, held as a static blurred image with no scheduled frames, or turned off for plain black.
- Durable per-track TTML import and a local library for viewing/removing saved lyrics. Full `spotify:local:` URIs are preserved as keys.
- A built-in mobile Lyric Creator in both GitHub and Play Store builds for editing, word timing with **Start**, **Commit**, and **End**, safe unfinished previews, local saves, recoverable drafts, and TTML export.
- Global lyric timing from -5000 ms through +5000 ms in 10 ms increments, plus an overriding remembered value for each active Bluetooth output device.
- Privacy-safe diagnostics with provider attempts, selected source/sync type, errors, copy/share/clear actions, a 200-event limit, and seven-day retention.
- Optional floating lyrics overlay over Spotify, with its own appearance settings, rotating album-art button, and vertical resize grip.

## Lyric lookup order

Strict priority (the default) uses:

1. Saved local TTML (`ldb`)
2. Icy Lyrics Database (`icy`) at `https://jackscurrie.com/api/ttml`
3. LRCLIB
4. Apple Music-backed result (`aml`)

Each source has its own settings toggle. The optional **Prefer better sync** policy keeps local TTML absolute, then checks enabled remote sources sequentially and chooses the highest timing resolution returned. It stops as soon as a source supplies syllable timing.

The Icy Lyrics Database adapter anonymously sends only the complete Spotify track URI in an exact-match POST. It parses the returned TTML locally so word timing is preserved. The app performs that request only when a different song is loaded or the user explicitly reloads lyrics. Concurrent app/overlay/car surfaces share a serialized cache lookup, successful results remain in the on-device cache for 30 days, and misses remain cached for one hour. Rate limits and server errors fall through without automatic Icy retries. The dedicated TV build has one additional fallback: if Spotify TV omits its track ID, it sends the displayed song title to the public Icy catalog and accepts a URI only for one unambiguous exact title/artist match. Album, duration, and ISRC must also agree whenever both sides provide them. This fallback is disabled with the Icy source switch and is not enabled in either phone release or the iOS build.

LRCLIB removes known Spotify quality badges from artist metadata, validates exact responses, tries album/artist/broad/title-only searches, handles reordered or featured artist credits with album/duration corroboration, prefers synchronized representations at equal match confidence, and versions away cache rows written by the older matching policy. Static hits are rechecked for newly available timing, and rejected identities are not negative-cached.

The automatic Spicy Lyrics database source and the direct Spotify lyric source are no longer part of Android resolution. Spotify account integration remains only because the optional Apple Music fallback is still transported through Spicy Lyrics and because it can resolve a notification that lacks a Spotify ID. Spotify's Web API itself supplies playback/catalog data, not lyric text. Local TTML, Icy Lyrics Database, and LRCLIB do not need Spotify authorization.

## Local setup

Create `local.properties` (it is ignored by the repository) with the Android SDK path and, optionally, the public client id from your Spotify developer app:

```properties
sdk.dir=C\:\\path\\to\\Android\\Sdk
spotifyClientId=your_public_client_id
```

For the optional Apple Music fallback:

1. In the Spotify developer dashboard, register `http://127.0.0.1/callback` as a redirect URI. Leave the port out of the registered URI; the app adds a short-lived dynamically assigned port to each authorization request, as Spotify permits for loopback IP literals.
2. Build with the public client id above. Do not put a client secret in this app.
3. Enable **Apple Music** in Icy Lyrics settings, approve the one-time token-sharing explanation, and connect Spotify.

Authorization requests only `user-read-currently-playing` and uses Code + PKCE, a CSRF state value, a loopback-only callback, refresh tokens, and Android Keystore-backed AES-GCM storage. There is no exported OAuth activity or custom URI scheme. See Spotify's [PKCE](https://developer.spotify.com/documentation/web-api/tutorials/code-pkce-flow), [redirect URI](https://developer.spotify.com/documentation/web-api/concepts/redirect_uri), [refresh token](https://developer.spotify.com/documentation/web-api/tutorials/refreshing-tokens), and [currently playing](https://developer.spotify.com/documentation/web-api/reference/get-the-users-currently-playing-track) documentation.

## Build

### Android 1.3.3 / TV 1.2.4 release hardening

Phone releases use `phone-release.properties` (1.3.3, code 16). TV uses
`tv-release.properties` (1.2.4, code 13). Play phones and TV share a package ID,
so their uploaded version codes must be distinct and greater than previous uploads.

Release builds enable R8 optimization, obfuscation, and resource shrinking.
The GitHub car activity calls the shared renderer directly. Packaging retains
each release's mapping file. AABs also embed the mapping for
Play crash reports. Do not disable shrinking to work around a failing release test.

The DataStore 1.2.0 native counter is rebuilt from pinned, unmodified AndroidX
sources with NDK **28.2.13676358** and CMake **3.22.1**. Install these SDK packages
before building. Its official Kotlin API and persistence format are unchanged.
The hash-verified dependency transform removes only the four obsolete native
counter files, then `:datastore-counter` supplies all four rebuilt ABIs. See
[`datastore-counter/UPSTREAM.md`](datastore-counter/UPSTREAM.md) for provenance,
licenses, and the future dependency-upgrade procedure.

After device testing, package the phone pair and TV respectively:

```powershell
.\scripts\package-phone-release.ps1
.\scripts\package-tv-release.ps1
```

Both scripts require Python 3 for native-code verification and preserve existing
artifacts and signing identities. Nothing is uploaded.
Run `python scripts/verify-native-release.py <apk-or-aab> ...` to inspect the actual
packaged native code, not just ZIP alignment.

App-internal instrumentation uses the debug variants, including
`ReleasePersistenceDeviceTest`: it exercises real Room/DataStore storage, creator
serialization, and the rebuilt native counter, but is not evidence that an optimized
APK works. R8 may inline or remove internal symbols that those tests reference.

Test the signed, non-debuggable release APKs separately with the independent
`:release-smoke` module on isolated emulators. That self-instrumenting UIAutomator
harness interacts with the installed app externally; it does not require test-only
activities, reflection keep rules, or shared test-runner classes inside the release.
Keep the release APK's optimization, signing identity, and debuggable setting
unchanged during these checks. Validate phone and TV on their supported API levels,
including a 16 KB page-size device/emulator for the native-code checks.

The Android phone app has two public release channels built from the same source and the same version name/code:

- **GitHub release** (`github`, `com.icy.lyrics.github`): every shared phone feature, plus Android Auto. The `:android-auto` module and its projected-display integration are included only here.
- **Play Store release** (`play`): every shared phone feature, without any Android Auto module or car manifest declarations. The existing application id remains `com.icy.lyrics`.

All future phone updates must build and verify both channels together. The Lyric Creator, overlay, database fixes, renderer, settings, and other phone features live in shared source sets; they must not be developed as separate copies. Only Android Auto belongs in the GitHub-only source set/module. Android TV remains its separate `tv` device flavor and is not replaced by this phone-channel split.

From this directory, validate both phone channels with:

```powershell
.\gradlew.bat :app:testPlayDebugUnitTest :app:testGithubDebugUnitTest :app:lintPlayDebug :app:lintGithubDebug :app:verifyPlayDistributionBoundary :app:verifyPhoneDistributionParity
```

Build the release pair together with:

```powershell
.\gradlew.bat :app:assemblePhoneReleasePair
```

This verifies the distribution boundary and matching phone versions, then builds the GitHub release APK and Play Store release AAB. For an individual diagnostic build, the underlying tasks are `:app:assembleGithubRelease` and `:app:bundlePlayRelease`; a shipped phone update still requires the complete pair.

Release outputs are:

- GitHub APK: `app/build/outputs/apk/github/release/app-github-release.apk`
- Play Store AAB: `app/build/outputs/bundle/playRelease/app-play-release.aab`

Never upload a GitHub APK/AAB to the Play Store. Check the final merged manifest and package identity, APK/AAB signatures, and SHA-256 checksums before publishing. Release signing is configured by the ignored `signing.properties` file; signing keys, passwords, local SDK paths, caches, and device data must never be committed or included in public source archives. A source build without release signing configured is not a signed public release.

On Windows, `./scripts/package-phone-release.ps1` runs the paired build and these binary/signature checks, then writes both channel APKs, the Play AAB, and versioned checksums into the repository's ignored `builds/` directory. It refuses test labels, debug signatures, unsigned outputs, or overwriting different artifacts. Public CI runs paired build/test/lint checks without access to release signing keys; it does not automatically upload to Google Play.

### Moving from the old personal build

The former `personal` flavor is now the GitHub release. Its Android Auto source is part of this repository as `android-auto/`, not an optional external/private checkout. The old `icyLyrics.privateFeaturePath` and `ICY_LYRICS_PRIVATE_FEATURE_PATH` setup is no longer required.

Existing Play installs keep their package identity. The previous personal test APKs were debug-signed under `com.icy.lyrics.personal`; changing to a release signing key or a different package is not an in-place data migration. Keep that test installation until its TTML files and important creator work have been exported and transferred. Do not uninstall it just to try the GitHub release.

### Phone settings

Tap a tile in **Settings** to open a category. Scroll the tabs across the top to switch categories. Back returns to the grid, then to the player. The first-run overlay banner opens **Overlay** directly.

**Timing** includes live adjustments and Bluetooth profiles. **Display** changes the player, while **Overlay** controls the floating window separately. Manage providers in **Sources**, import saved files in **Library**, and open the lyric editor in **Creator**. **Diagnostics** contains logging and reports. **About** contains privacy, credits and licenses.

### Using Android Auto on the GitHub edition

1. Install the signed GitHub APK on a phone running Android 15 or newer. Open Icy Lyrics and grant notification access. In **Settings**, check that the edition says **GitHub**, then open **Android Auto**.
2. Tap **Preview car screen** to try the actual car layout on the phone. With no active track it uses a local, timed example. With Spotify playing, it controls the live session.
3. While parked, connect to Android Auto and open **Icy Lyrics** from the full app grid. With no active song, select **Try sample lyrics** to check the display without a Spotify session. Back closes the sample. Live playback replaces it automatically.
4. Tap either edge to switch between artwork, artwork with titles, the mixed player and fullscreen lyrics. Tap a timed line or drag the wave to seek. Tap the center in the artwork modes to show playback controls. The car display menu can swap the mixed layout, change the background or reload lyrics without navigating the phone away from its current screen.
5. The car remembers the last view, media side and background across receivers. To follow the phone defaults again, tap the gear outside the mixed view and select **Reset car layout**. Changing the phone preview or passenger view leaves the car layout alone.

The GitHub APK exposes one `CAR_LAUNCHER` activity with its own task. It shares the phone's playback session, lyrics cache and timing settings. Spotify remains the audio player. Android Auto can retain the previous media shortcut for the duration of a connection when upgrading from 1.3.1 or earlier.

#### Separate delays for each car

1. On the phone, open **Settings → Timing → Car timing → Manage cars → Add car**. Give each car a name.
2. For automatic selection, allow **Nearby devices** and choose the paired stereo or hands-free device. You can also save a **Manual only** profile without this permission.
3. Tap **Save car → Adjust timing**. Play a song and use the slider or the 10 ms arrows. Each car starts with global timing and remembers its own changes independently of regular Bluetooth playback.
4. When Android Auto connects, Icy selects a car if exactly one linked device is connected. If there is no clear match, ordinary timing continues until you choose **Use this trip** on the phone or select the car from the parked display's gear menu outside the mixed view. **Automatic** clears a manual choice. Disconnecting restores ordinary timing.

The car name, timing and optional hashed device identifier stay on the phone. A manual selection lasts for the current connected playback session. Restarting the app may require selecting a manual profile again.

#### If the car says Icy Lyrics is unavailable

1. Disconnect Android Auto completely. Open the GitHub app on the phone and make sure Android hasn't paused it. Reconnect while parked and select **Icy Lyrics** from the full grid. This refreshes the old shortcut without clearing the app's data.
2. On the phone, open **Settings → Android Auto → Missing in car?**. Use **Reset launch check** if a previous result is visible, leave the car app and reopen it from the grid. **Copy car check** copies the app and host versions, connection status, age of the last launch, window size, frame status and time until the screen stopped. It also works when the host never opened Icy. The check stays on the phone and ignores the phone preview. A submitted frame confirms rendering on the phone's car display surface. It cannot confirm what the receiver showed. A stop can indicate switching apps, disconnecting or leaving Park.
3. If no launch appears, check **Open Android Auto settings → Customize launcher** and the [sideloaded app setting](https://developer.android.com/training/cars/testing#unknown-sources). If available, compare another parked app such as GameSnacks. If both are greyed out while parked, check the vehicle's parking indication.

Android Auto controls [parked app availability](https://developer.android.com/training/cars/parked/auto). Its published parked category is games. The GitHub integration is experimental and a host may hide or suspend it, particularly when the vehicle reports motion. Neither using a sideloaded APK nor enabling [developer settings](https://developer.android.com/training/cars/testing) guarantees that a particular head unit will show it.

The GitHub instrumentation suite covers the player and Android media controls. On a disposable emulator with a secondary display, pass `-e icyCarTestDisplay <display-id>` to the instrumentation runner to exercise both activities at once. A secondary display checks layout and session sharing. Validate real launcher visibility and connection behavior separately on [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu) or a compatible car.

#### Passenger display (GitHub car test)

Use two Android 13+ phones or tablets with the same GitHub build. Keep the second screen with the passenger and out of the driver's view. Set up before driving.

1. Pair the devices in Android Bluetooth settings. No audio pairing, contacts, location permission or device discovery inside Icy Lyrics is needed.
2. On the phone playing Spotify, open **Settings → Android Auto → Open passenger display** or long-press the launcher icon and choose **Passenger display**. Select **Share from this phone**. To try the feature without notification access or music, choose **Share a sample song**.
3. Allow Nearby devices and the sharing notification. For live music the optional playback control switch starts off. Enabling it lets the passenger play, pause, seek or skip for this session only. Choose the passenger device from the paired list.
4. On the passenger device long-press the Icy Lyrics launcher icon, choose **Passenger display → Join as passenger**, grant Nearby devices and choose the sharing phone. No Spotify login or notification access is needed here. Compare the codes and confirm on both screens within 90 seconds.
5. Turn the passenger device sideways for all four car layouts. Tap either edge to switch views. The sharing phone can return to Spotify. With the sample active, choose **Try sample lyrics** on the parked receiver to compare the two screens. Live playback always takes precedence on the receiver.
6. Stop from the sharing notification or Icy settings. Leaving the viewer also ends the session. Pairing persists in Android, but Icy does not automatically reconnect.

The passenger link uses a secure Bluetooth Classic RFCOMM socket with the selected paired peer. It sends song titles, artists, covers, lyric text and timings and the effective playback offset. It does not stream audio or transmit notification extras, track IDs, account tokens or file paths. The passenger renderer keeps the song in memory and makes no lyrics requests. The sharing phone uses the same session as the phone, overlay and parked display. When a connection drops, start sharing again and rejoin. No new media browser or driving launcher is registered.

#### Windows phone and Desktop Head Unit check

Connect an unlocked phone with USB debugging authorized. From `android-v2`, run the first command to inspect the installed GitHub app, Android Auto version, launcher, media browser and notification access. Use `-Serial <device-id>` when multiple devices are connected.

```powershell
.\scripts\test-android-auto.ps1
```

Use `./scripts/test-android-auto.ps1 -CheckLaunch` soon after trying the car icon. It checks for duplicate car entries, a paused installation, cached media errors, observed host requests and display events. It prints a short summary without saving raw logs. History may be incomplete or include previous connections. Android Auto can reuse a display without a new launch request, or create a display for a system error dialog. Check the in-app result as well.

To test projection, install **Android Auto Desktop Head Unit Emulator** in Android Studio SDK Tools. On the phone, open Android Auto's developer menu and choose **Start head unit server**. Then run the following command and accept any first-run prompts on the phone.

```powershell
.\scripts\test-android-auto.ps1 -StartDhu
```

The script uses the SDK's 800 × 480 touchscreen configuration and a temporary ADB forward to the phone's port 5277. It removes its own forward when the head unit exits. It does not install an APK, grant permissions or change the phone's driving state.

## First run

1. Grant Icy Lyrics notification-listener access on the Android system page it opens.
2. Start playback in the Spotify Android app.
3. Optionally grant nearby-device access to identify the active Bluetooth output for per-device timing.
4. To save TTML, play its matching song, choose **Import TTML**, and select the file. Imports always persist across normal app/device restarts.

Installing v2 over the old prototype deliberately performs a fresh start: the legacy `lyrics_store` and `spotify_auth` preferences are cleared and never migrated. Only ordinary app settings participate in Android backup; TTML, cached network lyrics, diagnostics, and credentials do not.

## Adjust lyric timing on a phone

1. Play a song with synced lyrics. In **Settings → Timing**, enable **Remember Bluetooth devices** and choose **Allow Bluetooth devices** if prompted.
2. Check the output name, then tap **Adjust timing**. If two paired devices have the same name, a short identifier distinguishes them.
3. Drag the slider while watching the lyrics, or tap **−10** to show them 10 ms earlier and **+10** to show them 10 ms later. Releasing the slider or tapping an arrow saves the value. The song keeps its playback position.
4. Tap **Done** or press Back to close the controls. Switching outputs while the panel is open loads the new output's timing.

Each device starts with global timing. Its saved delay replaces the global value. **Use global timing** removes only that device's override. Turning **Remember Bluetooth devices** off keeps your saved delays and uses global timing until you turn it back on. The phone speaker, wired audio and unidentified outputs use global timing.

## Project layout

- `app/` — Android UI, MediaSession tracking, fullscreen/player behavior, and app integration.
- `app/src/main/java/com/icy/lyrics/creator/` — the shared mobile Lyric Creator used by both GitHub and Play Store builds.
- `android-auto/` and the app's GitHub-only source set — Android Auto integration, never included in the Play Store or TV artifacts.
- `core/lyrics/` — normalized models, parsers, provider orchestration, playback clock, and desktop animation/focus math.
- `core/platform/` — Room/DataStore persistence, providers, PKCE, Bluetooth timing, and diagnostics.

## License, source, and attribution

Icy Lyrics for Android is developed by Jackscurrie. The wider Icy Lyrics project includes modified portions of [Spicy Lyrics](https://github.com/spikerko/spicy-lyrics) by Spikerko. The original Spicy Lyrics work is Copyright (C) 2026 Spikerko; Icy Lyrics modifications made in 2026 are Copyright (C) 2026 Jackscurrie.

This distribution is licensed under the GNU Affero General Public License, version 3 or, at your option, any later version. The complete license and warranty disclaimer are in [`LICENSE`](LICENSE). Preserved Spicy Lyrics attribution and the Kawarp MIT notice are in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

The public source archive matching this release is linked from [Icy Lyrics legal and credits](https://jackscurrie.com/icy-lyrics/legal). Icy Lyrics is an independent project and is not affiliated with, endorsed by, or sponsored by Spicy Lyrics, Spikerko, Spotify, Apple, LRCLIB, or their respective owners or operators.
