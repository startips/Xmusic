package com.startips.xmusic

import android.app.Application
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.network.XmusicHttpClients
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
