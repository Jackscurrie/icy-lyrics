package com.icy.lyrics.buildlogic;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Pure ZIP operation, separately tested so dependency changes fail closed. */
final class DatastoreCounterAar {
    // Official datastore-core-android:1.2.0 AAR from Google's Maven repository.
    static final String UPSTREAM_SHA256 =
            "f30eba14b55a924db7ced577b9c38eb4b6701081002a495388005efda07c36d5";
    static final Set<String> COUNTER_ENTRIES = Set.of(
            "jni/arm64-v8a/libdatastore_shared_counter.so",
            "jni/armeabi-v7a/libdatastore_shared_counter.so",
            "jni/x86/libdatastore_shared_counter.so",
            "jni/x86_64/libdatastore_shared_counter.so");

    static boolean containsDatastoreClasses(File input) throws IOException {
        try (ZipFile aar = new ZipFile(input)) {
            ZipEntry classes = aar.getEntry("classes.jar");
            if (classes == null) return false;
            try (ZipInputStream jar = new ZipInputStream(aar.getInputStream(classes))) {
                for (ZipEntry entry; (entry = jar.getNextEntry()) != null;) {
                    if (entry.getName().equals("androidx/datastore/core/NativeSharedCounter.class")) return true;
                }
            }
        }
        return false;
    }

    static void stripVerifiedOriginal(File input, File output) throws IOException {
        stripWithExpectedHash(input, output, UPSTREAM_SHA256);
    }

    static void stripWithExpectedHash(File input, File output, String expectedHash) throws IOException {
        String actualHash = sha256(input);
        if (!actualHash.equals(expectedHash)) {
            throw new IOException("DataStore core AAR changed (SHA-256 " + actualHash + "). "
                    + "Audit the new upstream JNI source/version before updating this replacement.");
        }
        try (ZipFile aar = new ZipFile(input)) {
            Set<String> found = new HashSet<>();
            aar.stream().filter(entry -> entry.getName().endsWith("/libdatastore_shared_counter.so"))
                    .forEach(entry -> found.add(entry.getName()));
            if (!found.equals(COUNTER_ENTRIES)) {
                throw new IOException("Upstream counter ABIs differ from the four rebuilt ABIs: " + found);
            }
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output.toPath()))) {
                var entries = aar.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (COUNTER_ENTRIES.contains(entry.getName())) continue;
                    ZipEntry copied = new ZipEntry(entry.getName());
                    copied.setTime(0L);
                    zip.putNextEntry(copied);
                    if (!entry.isDirectory()) {
                        try (var stream = aar.getInputStream(entry)) { stream.transferTo(zip); }
                    }
                    zip.closeEntry();
                }
            }
        }
    }

    static String sha256(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(file.toPath())) {
                byte[] buffer = new byte[16384];
                for (int count; (count = input.read(buffer)) != -1;) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
