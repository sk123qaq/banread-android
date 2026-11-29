# Preserve annotations, generics, and JS bridge attributes for R8
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, JavascriptInterface

# WebView @JavascriptInterface bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.banread.reader.FoliateWebAdapter$NativeJsBridge { *; }
-keep class app.banread.viz.VizWebViewPool$LegacyVizJsBridge { *; }

# kotlinx.serialization DTOs, companions, and custom serializers
-keep,includedescriptorclasses class app.banread.**$$serializer { *; }
-keepclassmembers class app.banread.** {
    *** Companion;
}
-keepclasseswithmembers class app.banread.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class app.banread.** { *; }
-keep class app.banread.model.AuditedArtifactSerializer { *; }
-keep class app.banread.model.ExtItemSerializer { *; }

# Room databases, generated _Impl classes, Entities, DAOs, and TypeConverters
-keep class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep class * extends androidx.room.RoomDatabase_Impl { *; }
-keep @androidx.room.Entity class app.banread.** { *; }
-keep @androidx.room.Dao interface app.banread.** { *; }
-keepclassmembers class app.banread.** {
    @androidx.room.TypeConverter <methods>;
}

# WorkManager reflection-instantiated workers
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class app.banread.sync.internal.SyncPendingWorker { *; }

# Google Tink & Android Keystore crypto primitives
-keep class com.google.crypto.tink.** { *; }
-keep class app.banread.ai.TinkKeystoreVaultAdapter { *; }

# OkHttp optional platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Lifecycle ViewModel constructors
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    <init>(...);
}

# Kotlin coroutines ServiceLoader / MainDispatcherFactory
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
