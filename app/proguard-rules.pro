# Project specific ProGuard rules for Xmusic v4.0

-keep class cn.toside.music.mobile.view.** { *; }

# Kotlin Coroutines & Native Services
-dontwarn kotlinx.coroutines.**
-keepattributes *Annotation*, InnerClasses

-keep class cn.toside.music.mobile.player.PlaybackRecoveryStore { *; }
-keep class cn.toside.music.mobile.player.XmusicPlaybackService { *; }
-keep class cn.toside.music.mobile.player.session.** { *; }
-keep class cn.toside.music.mobile.net.** { *; }
-keep class cn.toside.music.mobile.userApi.QuickJsConsole { *; }
-keep class com.whl.quickjs.** { *; }
-keep class cn.toside.music.mobile.widget.** { *; }
