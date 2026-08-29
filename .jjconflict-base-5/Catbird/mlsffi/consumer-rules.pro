# Consumer ProGuard rules for MLSFFI module
# These rules are applied to consumers of this library

# Keep all public API classes
-keep public class blue.catbird.mls.** { public *; }

# Keep JNA classes
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
