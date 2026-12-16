package com.kana.meta

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.kana.meta.core.util.CrashCaptureHandler
import com.kana.meta.data.MetaContainer

class MetaApplication : Application(), SingletonImageLoader.Factory {

    lateinit var container: MetaContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashCaptureHandler.install(this)
        container = MetaContainer.get(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) {
            container.onTrimMemory(level)
        }
    }

    override fun newImageLoader(context: Context): ImageLoader {
        return MetaContainer.get(context).httpProvider.imageLoader
    }
}
