package com.icy.lyrics.buildlogic;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DatastoreCounterAarTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void onlyRecognizesUpstreamDatastoreClassesNotReplacementModule() throws Exception {
        File ordinary = temporary.newFile("counter.aar");
        writeZip(ordinary, Map.of("classes.jar", zipBytes(Map.of("com/icy/Native.class", new byte[]{1})),
                "jni/arm64-v8a/libdatastore_shared_counter.so", new byte[]{2}));
        assertFalse(DatastoreCounterAar.containsDatastoreClasses(ordinary));
        assertTrue(DatastoreCounterAar.containsDatastoreClasses(upstream()));
    }

    @Test public void preservesAllKotlinAndMetadataBytesAndOnlyRemovesFourCounterLibraries() throws Exception {
        File original = upstream();
        File output = temporary.newFile("stripped.aar");
        DatastoreCounterAar.stripWithExpectedHash(original, output, DatastoreCounterAar.sha256(original));
        try (ZipFile before = new ZipFile(original); ZipFile after = new ZipFile(output)) {
            for (String removed : DatastoreCounterAar.COUNTER_ENTRIES) assertNull(after.getEntry(removed));
            for (String kept : new String[]{"classes.jar", "proguard.txt", "AndroidManifest.xml", "jni/x86/libother.so"}) {
                assertArrayEquals(before.getInputStream(before.getEntry(kept)).readAllBytes(),
                        after.getInputStream(after.getEntry(kept)).readAllBytes());
            }
        }
    }

    @Test public void rejectsChangedDependencyRatherThanSilentlyRemovingAnotherVersion() throws Exception {
        File original = upstream();
        IOExceptionCheck.run(() -> DatastoreCounterAar.stripVerifiedOriginal(original, temporary.newFile()));
    }

    @Test public void rejectsAbiMismatch() throws Exception {
        File original = temporary.newFile();
        writeZip(original, Map.of("jni/arm64-v8a/libdatastore_shared_counter.so", new byte[]{1}));
        IOExceptionCheck.run(() -> DatastoreCounterAar.stripWithExpectedHash(original, temporary.newFile(),
                DatastoreCounterAar.sha256(original)));
    }

    private File upstream() throws Exception {
        File file = temporary.newFile();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("classes.jar", zipBytes(Map.of("androidx/datastore/core/NativeSharedCounter.class", new byte[]{1,2,3})));
        entries.put("proguard.txt", "keep native members".getBytes(StandardCharsets.UTF_8));
        entries.put("AndroidManifest.xml", new byte[]{6,7});
        entries.put("jni/x86/libother.so", new byte[]{8,9});
        for (String name : DatastoreCounterAar.COUNTER_ENTRIES) entries.put(name, new byte[]{4,5});
        writeZip(file, entries);
        return file;
    }

    private static byte[] zipBytes(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void writeZip(File file, Map<String, byte[]> entries) throws Exception {
        Files.write(file.toPath(), zipBytes(entries));
    }

    private interface IOExceptionCheck {
        void execute() throws Exception;
        static void run(IOExceptionCheck action) throws Exception {
            try { action.execute(); fail("Expected an audit failure"); }
            catch (java.io.IOException expected) { assertFalse(expected.getMessage().isBlank()); }
        }
    }
}
