package com.klipzu.app

import android.app.Application
import androidx.work.Configuration
import com.klipzu.app.data.History
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.Notifications
import com.klipzu.app.engine.Engine
import com.klipzu.app.library.Thumbs
import com.klipzu.app.update.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KlipzuApp : Application(), Configuration.Provider {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        // The queue and history come from the database (in the background); the queue resumes from it.
        History.load(this)
        Downloads.init(this)
        Engine.start(this)
        appScope.launch {
            SiteCookies.init(this@KlipzuApp)
            UpdateWorker.schedule(this@KlipzuApp)
            Engine.autoUpdateIfStale(this@KlipzuApp)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Thumbs.trimMemory(level)
    }
}
