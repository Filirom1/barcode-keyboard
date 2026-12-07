package com.filirom1.barcodekeyboard;

/** JNI access to the shared Rust Iroh endpoint. */
public final class NativeIroh {
    static {
        System.loadLibrary("barcode_keyboard");
    }

    private NativeIroh() {}

    public static native boolean isValidEndpoint(String endpointId);
    public static native long createNode();
    public static native String connect(long handle, String endpointId, String payload);
    public static native void closeNode(long handle);
}
