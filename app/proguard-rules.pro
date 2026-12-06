# ZhijianTheater Release R8 / ProGuard Rules

# Preserve readable stack traces for local diagnostics
-keepattributes SourceFile,LineNumberTable
-keepnames class com.ye.zhijiantheater.** extends java.lang.Throwable
-renamesourcefileattribute SourceFile
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod

# Kotlinx Serialization: keep @Serializable classes, generated $serializer and Companion.serializer()
-keepclassmembers,includedescriptorclasses @kotlinx.serialization.Serializable class com.ye.zhijiantheater.data.model.** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.backup.** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.CoreEventPayload** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.CoreWireOp** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.RenderedTurnParts** { *; }
-keep,includedescriptorclasses enum com.ye.zhijiantheater.data.local.CoreFactCategory { *; }
-keep,includedescriptorclasses enum com.ye.zhijiantheater.data.local.CoreEventOp { *; }
-keep,includedescriptorclasses enum com.ye.zhijiantheater.data.local.CoreEventOrigin { *; }
-keep,includedescriptorclasses enum com.ye.zhijiantheater.data.local.CoreEventStatus { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.EpisodePayload** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.EpisodeEvidence** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.vault.EpisodeRef** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.StoredReceipt** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.StreamSendOptions** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.network.ModelsEnvelope** { *; }
-keep,includedescriptorclasses class com.ye.zhijiantheater.data.network.CaffeinateEnvelope** { *; }
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ye.zhijiantheater.**$$serializer { *; }
-keepclassmembers class com.ye.zhijiantheater.** {
    *** Companion;
}
-keepclasseswithmembers class com.ye.zhijiantheater.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database, Entities, DAOs, and KSP generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *
-keep @androidx.room.Dao class *
-keep class com.ye.zhijiantheater.data.local.*_Impl { *; }

# Keep enum values/valueOf used by Kotlin serialization and state restoration
-keepclassmembers enum com.ye.zhijiantheater.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# OkHttp / Okio optional JVM TLS providers not present on Android
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement

# Coil image loading components
-keep class coil.util.DecoderServiceLoaderTarget { *; }
-keep class coil.util.FetcherServiceLoaderTarget { *; }
-dontwarn coil.**

# Android Service / Activity reflection entry points
-keep class com.ye.zhijiantheater.ZhijianApp
-keep class com.ye.zhijiantheater.MainActivity
-keep class com.ye.zhijiantheater.service.GenerationMonitorService
