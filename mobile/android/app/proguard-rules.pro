# UniFFI generated Kotlin classes & native library interfaces
-keep class xyz.damt.eqho.ffi.** { *; }

# sherpa-onnx Kotlin API (JNI data classes consumed via JNI from libsherpa-onnx-jni.so)
-keep class com.k2fsa.sherpa.onnx.** { *; }

# JNA preservation
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-keep class * extends com.sun.jna.Structure { *; }
-keep class * extends com.sun.jna.Callback { *; }
-keep interface * extends com.sun.jna.Library { *; }
-keep interface * extends com.sun.jna.NativeMapped { *; }
-keep class com.sun.jna.Structure$ByReference { *; }
-keep class com.sun.jna.Structure$ByValue { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Android Services & WorkManager Workers
-keep class xyz.damt.eqho.ime.EqhoInputMethodService { *; }
-keep class xyz.damt.eqho.overlay.EqhoOverlayService { *; }
-keep class xyz.damt.eqho.overlay.EqhoTileService { *; }
-keep class xyz.damt.eqho.models.ModelDownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
