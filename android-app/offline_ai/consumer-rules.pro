# Keep NativePcmWipe JNI static methods
-keep class com.keyboardwander.offlineai.NativePcmWipe {
    native <methods>;
    private static native <methods>;
}

# Keep TinyAsrNative JNI static methods
-keep class com.keyboardwander.offlineai.TinyAsrNative {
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
-keep class com.keyboardwander.offlineai.OfflineRerankService { *; }
-keep class com.keyboardwander.offlineai.VoiceTrampolineActivity { *; }

# CRITICAL (AGP 8+/9+ R8 Full Mode):
# Legacy firebase-components (16.1.0), room-runtime (2.2.5), and work-runtime (2.7.0) AARs ship bare
# "-keep class ..." rules without member blocks. Under R8 Full Mode, bare rules strip default <init>()
# constructors, breaking Class.forName().newInstance() in MlKit ComponentDiscovery & Room WorkDatabase_Impl!
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
}
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.google.mlkit.common.internal.MlKitInitProvider {
    public <init>();
}
-keep class com.google.mlkit.common.internal.MlKitComponentDiscoveryService {
    public <init>();
}
-keep class * implements androidx.startup.Initializer {
    public <init>();
}
