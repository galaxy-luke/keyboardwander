# Keep JNI native methods in :core-ffi (NativeCoreEngine & NativeCrypto)
-keep class com.keyboardwander.coreffi.NativeCoreEngine {
    native <methods>;
    private static native <methods>;
}
-keep class com.keyboardwander.coreffi.NativeCoreEngine$Companion { *; }
-keep class com.keyboardwander.coreffi.NativeCrypto {
    native <methods>;
    private static native <methods>;
}
