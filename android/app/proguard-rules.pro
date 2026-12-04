# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /usr/local/Cellar/android-sdk/24.3.3/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

-keep class com.reactnativenavigation.views.element.animators.** { *; }

-keep class cn.toside.music.mobile.view.** { *; }


-keep class org.jaudiotagger.** { *; }


-keep public class * implements com.bumptech.glide.module.GlideModule
-keep public class * extends com.bumptech.glide.module.AppGlideModule
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}

# Kotlin Coroutines & Native Bridge Modules
-dontwarn kotlinx.coroutines.**
-keep class cn.toside.music.mobile.**Module { *; }
-keep class cn.toside.music.mobile.**Package { *; }
-keep class cn.toside.music.mobile.player.PlaybackRecoveryStore { *; }
-keep class cn.toside.music.mobile.player.XmusicPlaybackService { *; }
-keep class cn.toside.music.mobile.player.session.** { *; }
-keep class cn.toside.music.mobile.net.** { *; }
-keep class cn.toside.music.mobile.userApi.QuickJsConsole { *; }
-keep class com.whl.quickjs.** { *; }
-keep class cn.toside.music.mobile.widget.** { *; }
