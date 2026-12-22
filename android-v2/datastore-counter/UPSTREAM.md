# AndroidX DataStore native counter rebuild

This module rebuilds only the native counter shipped in
`androidx.datastore:datastore-core-android:1.2.0`. It does not replace DataStore's
Kotlin bytecode, API, settings format, synchronization algorithm, or database.

The official 1.2.0 AAR has SHA-256
`f30eba14b55a924db7ced577b9c38eb4b6701081002a495388005efda07c36d5`.
Its arm64 and x86_64 ELF files are 16 KB aligned but identify NDK r20. The official
1.2.1 AAR still identifies r20; the stable 1.3.0 AAR identifies r27. A dependency
version bump alone therefore does not prove that Google's older-NDK warning is
resolved.

## Provenance

Source: Android Open Source Project, Apache License 2.0.
Release: AndroidX DataStore 1.2.0 (November 19, 2025).
Pinned upstream commit: `9c556fd714d249b153cbe3ddce61e9eb43f77ffc`.

Base URL:
<https://android.googlesource.com/platform/frameworks/support/+/9c556fd714d249b153cbe3ddce61e9eb43f77ffc/datastore/datastore-core/src/androidMain/cpp/>

The three upstream sources under `src/main/cpp/upstream` are unchanged except
for adding a final newline. Copyright headers are retained; the complete license
is in `src/main/cpp/upstream/LICENSE.txt` and is also packaged as an app asset.

Upstream SHA-256 (before final-newline normalization):

- `shared_counter.h`: `81a607d69505f760d51cc1c4477ffb6f5269eda72811b3e9d71c7f1117a5a158`
- `shared/shared_counter.cc`: `b92af1d21a5e9813a3887144476d6571c4accbce94bb3acce9e572233f6e9597`
- `jni/androidx_datastore_core_SharedCounter.cc`: `adde5c7d79854f584e413277a03bd25ba4055c110d70c327d42f496e8fc4ce93`

## Build and dependency boundary

NDK `28.2.13676358` (r28c), CMake `3.22.1`, and C++17 are pinned. Both ELF linker
page-size flags are explicitly 16384. The upstream implementation maps a four-byte
atomic counter at file offset zero; it contains no PAGE_SIZE or 4096 assumptions.
The C++ runtime is linked statically, so no additional `libc++_shared.so` is added.
All original ABIs are rebuilt: armeabi-v7a, arm64-v8a, x86, and x86_64.

The `icy.datastore-native` buildSrc plugin applies an AAR artifact transform.
Unrelated AARs (including this module's AAR) are returned untouched. DataStore's
original AAR must match the pinned SHA-256 and exact four native entries before
those entries are removed. All other ZIP entry contents, including classes.jar
and consumer ProGuard rules, are retained. This module then supplies the native
libraries through the normal Android dependency graph. There is no pickFirst
rule, and no name-only exclusion applied to final APKs or AABs.

A future DataStore dependency change fails the transform instead of silently
combining incompatible native code. Re-audit the matching source before updating
the pinned artifact/hash, or remove this replacement once official artifacts meet
the release's toolchain requirements.

## Verification

- `gradlew -p buildSrc test`: hash/ABI guards and byte preservation.
- `gradlew :datastore-counter:connectedDebugAndroidTest`: actual JNI load, file
  mapping, and atomic increment visibility through two shared mappings.
- Build all three release variants and inspect each packaged ELF with
  `llvm-readelf --notes --program-headers`: NDK r28c and PT_LOAD alignment 0x4000.
- Check generated APKs with `zipalign -c -P 16 -v 4` and the AAB configuration
  with bundletool. Exercise the release APKs on both 4 KB and 16 KB devices.

Relevant Android guidance: <https://developer.android.com/guide/practices/page-sizes>.
