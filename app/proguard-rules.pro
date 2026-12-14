# Preserve source file names and line numbers for CrashHandler stack traces
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep sherpa-onnx JNI classes and native callbacks
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }

# Keep Android entry points (Application, Service, BroadcastReceiver, Activity, Workers)
-keep class com.sentinel.recorder.SentinelApplication { *; }
-keep class com.sentinel.recorder.service.SentinelService { *; }
-keep class com.sentinel.recorder.service.BootReceiver { *; }
-keep class com.sentinel.recorder.MainActivity { *; }
-keep class com.sentinel.recorder.download.ModelDownloadWorker { *; }
-keep class com.sentinel.recorder.update.AppUpdateWorker { *; }
-keep class com.sentinel.recorder.download.DownloadActionReceiver { *; }

# Keep kotlinx.serialization @Serializable classes, Companion objects, and $$serializer
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.sentinel.recorder.**$$serializer { *; }
-keepclassmembers class com.sentinel.recorder.** {
    *** Companion;
}
-keepclasseswithmembers class com.sentinel.recorder.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.sentinel.recorder.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.sentinel.recorder.** { *; }
-keep,includedescriptorclasses class com.sentinel.recorder.download.**$$serializer { *; }
-keep @kotlinx.serialization.Serializable class com.sentinel.recorder.download.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.sentinel.recorder.download.** { *; }
-keep,includedescriptorclasses class com.sentinel.recorder.update.**$$serializer { *; }
-keep @kotlinx.serialization.Serializable class com.sentinel.recorder.update.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.sentinel.recorder.update.** { *; }
-dontwarn kotlinx.serialization.**

# Keep Room database, entities, DAOs, and KSP-generated *_Impl classes
-keep class * extends androidx.room.RoomDatabase
-keep class com.sentinel.recorder.storage.AppDatabase { *; }
-keep class com.sentinel.recorder.storage.AppDatabase_Impl { *; }
-keep class com.sentinel.recorder.storage.*Dao_Impl { *; }
-keep @androidx.room.Entity class com.sentinel.recorder.storage.** { *; }
-keep @androidx.room.Dao class com.sentinel.recorder.storage.** { *; }
-keepclassmembers @androidx.room.Entity class com.sentinel.recorder.storage.** { *; }
-keepclassmembers @androidx.room.Dao class com.sentinel.recorder.storage.** { *; }
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**
