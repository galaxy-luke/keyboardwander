# Keep NativePcmWipe JNI static methods
-keep class com.keyboardwander.offlineai.NativePcmWipe {
    native <methods>;
    private static native <methods>;
}

# CRITICAL: sherpa-onnx-2.0.4.aar ships an EMPTY proguard.txt!
# libsherpa-onnx-jni.so uses JNI FindClass / GetFieldID / GetMethodID on these classes.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Keep isolated :offline_ai services/activities bound by explicit string class name
-keep class com.keyboardwander.offlineai.OfflineVoiceService { *; }
-keep class com.keyboardwander.offlineai.OfflineHandwritingService { *; }
-keep class com.keyboardwander.offlineai.OfflineTranslateService { *; }
-keep class com.keyboardwander.offlineai.VoiceTrampolineActivity { *; }
