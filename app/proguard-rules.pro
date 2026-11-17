# SQLCipher loads native code and uses JNI callbacks by name.
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }
# Components referenced only from the manifest are kept automatically by AAPT.
