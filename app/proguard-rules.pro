# ML Kit / MediaPipe ship their own consumer rules; keep entry points safe.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text** { *; }
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.mediapipe.**
-keepclassmembers class * implements java.io.Serializable { *; }
