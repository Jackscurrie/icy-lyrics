package androidx.datastore.core;

/** Test-only JNI declarations with the exact upstream names and signatures. */
public final class NativeSharedCounter {
    static { System.loadLibrary("datastore_shared_counter"); }
    public native int nativeTruncateFile(int fd);
    public native long nativeCreateSharedCounter(int fd);
    public native int nativeGetCounterValue(long address);
    public native int nativeIncrementAndGetCounterValue(long address);
}
