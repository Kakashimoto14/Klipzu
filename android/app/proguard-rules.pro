# Klipzu R8 / ProGuard keep rules

# Keep kotlinx.serialization generated serializers & companion objects
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.klipzu.app.**$$serializer { *; }
-keepclassmembers class com.klipzu.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.klipzu.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room database & entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep youtubedl-android / ffmpeg / aria2c native wrappers, archive unzipper, and JSON models
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keep class org.apache.commons.compress.** { *; }
-keep class org.apache.commons.io.** { *; }
-dontwarn com.yausername.**
-dontwarn org.apache.commons.**
-dontwarn java.beans.**
-dontwarn org.w3c.dom.bootstrap.**

# Keep Glance AppWidget
-keep class com.klipzu.app.widget.** { *; }

# Keep Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep System-Wide Global Equalizer Service & AudioFX
-keep class com.klipzu.app.eq.** { *; }
-keep class android.media.audiofx.** { *; }

# OkHttp / Conscrypt / BouncyCastle optional platform references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.invoke.**
