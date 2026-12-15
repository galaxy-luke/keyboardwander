# Keep JNI native methods in :core-ffi (NativeCoreEngine & NativeCrypto)
-keep class com.fongkey.coreffi.NativeCoreEngine {
    native <methods>;
    private static native <methods>;
}
-keep class com.fongkey.coreffi.NativeCoreEngine$Companion { *; }
-keep class com.fongkey.coreffi.NativeCrypto {
    native <methods>;
    private static native <methods>;
}
