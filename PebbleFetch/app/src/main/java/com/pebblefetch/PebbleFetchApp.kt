package com.pebblefetch

import android.app.Application
import com.pebblefetch.core.Prefs
import com.pebblefetch.net.Downloads
import com.pebblefetch.net.Http
import com.pebblefetch.net.Notifier
import com.pebblefetch.net.WebFetch
import com.pebblefetch.net.Torrents
import com.pebblefetch.service.FetchService

/**
 * Wires the process up once: the settings store, the download queue, and the rule that the service
 * runs exactly as long as something is moving.
 */
class PebbleFetchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Http.detectUa(this)
        WebFetch.init(this)
        Notifier.ensureChannels(this)
        Downloads.init(this)
        Torrents.init(this)
        Downloads.onActivityChanged = {
            // refresh() starts the service when it is not up yet, and only repaints when it is.
            if (Downloads.hasActive()) FetchService.refresh(this) else FetchService.stop(this)
        }
    }
}
