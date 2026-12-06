package cn.toside.music.mobile

import android.app.Application
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.net.OkHttpGlideModelLoaderFactory
import cn.toside.music.mobile.net.XmusicHttpClients
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.bumptech.glide.Glide
import com.bumptech.glide.load.model.GlideUrl
import java.io.InputStream

class MainApplication : Application(), SingletonImageLoader.Factory {

  override fun onCreate() {
    super.onCreate()
    try {
      Glide.get(this).registry.replace(
        GlideUrl::class.java,
        InputStream::class.java,
        OkHttpGlideModelLoaderFactory(XmusicHttpClients.artworkClient),
      )
    } catch (_: Exception) {}
    AppGraph.init(this)
  }

  override fun newImageLoader(context: PlatformContext): ImageLoader {
    return ImageLoader.Builder(context)
      .components {
        add(
          OkHttpNetworkFetcherFactory(
            callFactory = { XmusicHttpClients.artworkClient },
          ),
        )
      }
      .build()
  }
}
