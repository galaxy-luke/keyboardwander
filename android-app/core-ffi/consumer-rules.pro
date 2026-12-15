# Keep JNI native methods in :core-ffi (NativeCoreEngine & NativeCrypto)
-keep class com.fengkey.coreffi.NativeCoreEngine {
    native <methods>;
    private static native <methods>;
}
-keep class com.fengkey.coreffi.NativeCoreEngine$Companion { *; }
-keep class com.fengkey.coreffi.NativeCrypto {
    native <methods>;
    private static native <methods>;
}
