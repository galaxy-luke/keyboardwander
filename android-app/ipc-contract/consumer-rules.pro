# Keep AIDL Binder interfaces, Stub, Proxy, and DESCRIPTOR across :ime / :app-settings / :offline_ai
-keep interface com.fengkey.ipc.I*Service { *; }
-keep interface com.fengkey.ipc.I*Callback { *; }
-keep class com.fengkey.ipc.I*Service$** { *; }
-keep class com.fengkey.ipc.I*Callback$** { *; }
-keep class * extends android.os.Binder { *; }

# Defense-in-depth on top of sqlcipher-android AAR consumer rules
-keep class net.zetetic.database.sqlcipher.** { *; }
