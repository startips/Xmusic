# Project specific ProGuard rules for Xmusic v4.0

-keep class com.startips.xmusic.ui.view.** { *; }

# Kotlin Coroutines & Native Services
-dontwarn kotlinx.coroutines.**
-keepattributes *Annotation*, InnerClasses

-keep class com.startips.xmusic.playback.PlaybackRecoveryStore { *; }
-keep class com.startips.xmusic.playback.XmusicPlaybackService { *; }
-keep class com.startips.xmusic.playback.session.** { *; }
-keep class com.startips.xmusic.core.network.** { *; }
-keep class com.startips.xmusic.data.musicsdk.nativebridge.** { *; }
-keep class com.startips.xmusic.sdk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-keep class com.startips.xmusic.widget.** { *; }
