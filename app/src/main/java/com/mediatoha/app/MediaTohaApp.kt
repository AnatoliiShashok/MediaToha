package com.mediatoha.app

import android.app.Application
import org.schabi.newpipe.extractor.NewPipe

class MediaTohaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        NewPipe.init(NpDownloader())
    }
}
