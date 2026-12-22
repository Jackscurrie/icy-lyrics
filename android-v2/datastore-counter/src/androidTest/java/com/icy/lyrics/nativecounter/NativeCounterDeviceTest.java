package com.icy.lyrics.nativecounter;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.ParcelFileDescriptor;
import androidx.datastore.core.NativeSharedCounter;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class NativeCounterDeviceTest {
    @Test public void nativeCounterLoadsAndBothMappingsObserveAtomicUpdates() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File counterFile = File.createTempFile("icy-native-counter-test-", ".counter", context.getCacheDir());
        var pool = Executors.newFixedThreadPool(4);
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(counterFile,
                ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE)) {
            NativeSharedCounter counter = new NativeSharedCounter();
            assertEquals(0, counter.nativeTruncateFile(descriptor.getFd()));
            long first = counter.nativeCreateSharedCounter(descriptor.getFd());
            long second = counter.nativeCreateSharedCounter(descriptor.getFd());
            assertNotEquals(0, first);
            assertNotEquals(0, second);
            assertEquals(0, counter.nativeGetCounterValue(first));
            assertEquals(1, counter.nativeIncrementAndGetCounterValue(first));
            assertEquals(1, counter.nativeGetCounterValue(second));
            List<Callable<Void>> increments = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) {
                long address = worker % 2 == 0 ? first : second;
                increments.add(() -> {
                    for (int iteration = 0; iteration < 100; iteration++) {
                        counter.nativeIncrementAndGetCounterValue(address);
                    }
                    return null;
                });
            }
            for (var result : pool.invokeAll(increments)) result.get();
            assertEquals(401, counter.nativeGetCounterValue(first));
            assertEquals(401, counter.nativeGetCounterValue(second));
        } finally {
            pool.shutdownNow();
            assertTrue("Only the isolated test-created file is removed", counterFile.delete());
        }
    }
}
