# Keep ONNX Runtime Mobile & JNI bridges
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Keep ML Kit Bundled Latin OCR
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**

# Keep JEV Watcher services, receivers, and data classes
-keep class com.hawkii.jevwatcher.** { *; }

