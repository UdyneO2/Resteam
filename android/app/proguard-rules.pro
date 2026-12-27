# Keep JNA classes required by UniFFI Kotlin bindings
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
}
-keepclassmembers class * extends com.sun.jna.Callback { *; }

# Keep UniFFI generated bindings for reanime_core
-keep class uniffi.reanime_core.** { *; }
-keepclassmembers class uniffi.reanime_core.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
