package com.klipzu.app

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.dj.DjStreamCache
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.Notifications
import com.klipzu.app.engine.Engine
import com.klipzu.app.library.Thumbs
import com.klipzu.app.net.NetClient
import com.klipzu.app.update.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath
import java.io.File

class KlipzuApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { NetClient.base }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(context.cacheDir, "image_cache").toOkioPath())
                    .maxSizeBytes(80L * 1024 * 1024)
                    .build()
            }
            .crossfade(false)
            .build()

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        // Bind context cheaply without booting Python/yt-dlp/FFmpeg on cold start.
        Engine.bind(this)
        History.load(this)
        Downloads.init(this)
        appScope.launch {
            SiteCookies.init(this@KlipzuApp)
            val s = runCatching { Settings(this@KlipzuApp).current() }.getOrNull()
            if (s != null) {
                DjStreamCache.setLimitMb(this@KlipzuApp, s.djCacheLimitMb)
            }
            // Defer WorkManager initialization until after the first frame settles.
            delay(3_000L)
            UpdateWorker.schedule(this@KlipzuApp)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Thumbs.trimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
        }
    }
}
