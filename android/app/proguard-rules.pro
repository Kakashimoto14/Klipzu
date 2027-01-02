# Klipzu R8 / ProGuard keep rules

# Keep kotlinx.serialization generated serializers & @Serializable companion objects
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.klipzu.app.**$$serializer { *; }
-keep @kotlinx.serialization.Serializable class com.klipzu.app.** {
    *;
}
-keepclassmembers class com.klipzu.app.** {
    static *** Companion;
}
-keepclasseswithmembers class com.klipzu.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room database, entities, and DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# Keep WebView @JavascriptInterface bridges (BrowserActivity, HeadlessMediaSniffer, YoutubePoTokenProvider)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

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

# Keep custom Media3 AudioProcessors & dynamic factories (Media3 AARs ship their own consumer rules)
-keep class * implements androidx.media3.common.audio.AudioProcessor { *; }
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { *; }
-keep class androidx.media3.datasource.okhttp.OkHttpDataSource$Factory { *; }
-dontwarn androidx.media3.**

# Keep System-Wide Global Equalizer Service
-keep class com.klipzu.app.eq.** { *; }

# OkHttp / Conscrypt / BouncyCastle optional platform references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.invoke.**
