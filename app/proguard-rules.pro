# Filament and gltfio are driven through JNI: native code looks classes, fields and methods up by name.
-keep class com.google.android.filament.** { *; }
-dontwarn com.google.android.filament.**
