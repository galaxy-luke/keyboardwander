# Keyboard-Wander Release R8 / ProGuard Rules
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# Keep Android entrypoints across modules
-keep class com.keyboardwander.app.KeyboardWanderApplication { *; }
-keep class com.keyboardwander.ime.KeyboardWanderImeService { *; }
-keep class com.keyboardwander.settings.SettingsActivity { *; }

# Keep all JNI native method signatures everywhere
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Strip verbose/debug Android log calls in Release builds (preserve Log.w / Log.e)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
