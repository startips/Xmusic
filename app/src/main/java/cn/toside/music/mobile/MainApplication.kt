package cn.toside.music.mobile

import android.app.Application
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.net.XmusicHttpClients
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory

class MainApplication : Application(), SingletonImageLoader.Factory {

  override fun onCreate() {
    super.onCreate()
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
