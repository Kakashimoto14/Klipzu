package com.klipzu.app

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import com.klipzu.app.data.History
import com.klipzu.app.download.Notifications
import com.klipzu.app.engine.Engine
import com.klipzu.app.update.UpdateWorker

class KlipzuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        History.load(this)
        com.klipzu.app.data.SiteCookies.init(this)
        Engine.start(this)
        WorkManager.initialize(this, Configuration.Builder().build())
        UpdateWorker.schedule(this)
    }
}
