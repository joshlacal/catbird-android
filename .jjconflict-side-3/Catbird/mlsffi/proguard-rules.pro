# ProGuard rules for MLSFFI module

# Keep UniFFI-generated code
-keep class blue.catbird.mls.** { *; }

# Keep JNA classes used by UniFFI
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }

# Keep native methods
-keepclasseswithmembernames class * {
    native <methods>;
}

# Preserve line numbers for debugging
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
