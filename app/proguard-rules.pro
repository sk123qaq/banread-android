# Preserve annotations, generics, and JS bridge attributes for R8
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, JavascriptInterface

# WebView @JavascriptInterface bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepnames class app.banread.reader.FoliateWebAdapter$NativeJsBridge
-keepnames class app.banread.viz.VizWebViewPool$LegacyVizJsBridge

# kotlinx.serialization DTOs, companions, and custom serializers
-keep,includedescriptorclasses class app.banread.**$$serializer { *; }
-keepclassmembers class app.banread.** {
    *** Companion;
}
-keepclasseswithmembers class app.banread.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class app.banread.model.AuditedArtifactSerializer { *; }
-keep class app.banread.model.ExtItemSerializer { *; }

# Room databases, generated _Impl classes, and TypeConverters
-keep class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep class * extends androidx.room.RoomDatabase_Impl { *; }
-keepclassmembers class app.banread.** {
    @androidx.room.TypeConverter <methods>;
}

# WorkManager reflection-instantiated workers (omit public so internal workers are preserved)
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# OkHttp optional platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Kotlin coroutines ServiceLoader / MainDispatcherFactory
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
