# Project specific ProGuard rules for Xmusic v4.0

-keep class cn.toside.music.mobile.view.** { *; }

-keep class org.jaudiotagger.** { *; }

-keep public class * implements com.bumptech.glide.module.GlideModule
-keep public class * extends com.bumptech.glide.module.AppGlideModule
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}

# Kotlin Coroutines, Serialization & Native Services
-dontwarn kotlinx.coroutines.**
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keep class cn.toside.music.mobile.player.PlaybackRecoveryStore { *; }
-keep class cn.toside.music.mobile.player.XmusicPlaybackService { *; }
-keep class cn.toside.music.mobile.player.session.** { *; }
-keep class cn.toside.music.mobile.net.** { *; }
-keep class cn.toside.music.mobile.userApi.QuickJsConsole { *; }
-keep class com.whl.quickjs.** { *; }
-keep class cn.toside.music.mobile.widget.** { *; }
