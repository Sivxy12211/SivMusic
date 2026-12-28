# InnerTube / JSON is parsed with org.json from the platform; nothing to keep here.
# Keep Media3 session service classes that are referenced from the manifest.
-keep class com.sivmusic.android.playback.PlaybackService { *; }
# Kotlin coroutines debug metadata is stripped.
-dontwarn org.jetbrains.annotations.**
# OkHttp / Okio platform warnings.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
