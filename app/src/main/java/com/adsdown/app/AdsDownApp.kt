package com.adsdown.app

import android.app.Application
import com.adsdown.app.data.AppRepository
import com.adsdown.app.data.CertificateManager
import com.adsdown.app.data.FilterRepository
import com.adsdown.app.data.Settings
import com.adsdown.app.data.StatsStore
import com.adsdown.app.data.db.StatsDb
import com.adsdown.app.data.db.TrackerDb

/** Process-wide singletons shared by the UI, the VPN service, the tile and the boot receiver. */
class AdsDownApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
    }
}

object Graph {
    lateinit var settings: Settings
        private set
    lateinit var filters: FilterRepository
        private set
    lateinit var apps: AppRepository
        private set
    lateinit var stats: StatsStore
        private set
    lateinit var trackers: TrackerDb
        private set
    lateinit var statsDb: StatsDb
        private set
    lateinit var certs: CertificateManager
        private set

    fun init(app: Application) {
        settings = Settings(app)
        certs = CertificateManager(app)
        filters = FilterRepository(app, settings)
        apps = AppRepository(app)
        stats = StatsStore(app)
        trackers = TrackerDb(app)
        statsDb = StatsDb(app, trackers, filters::classOfList)
        Thread { trackers.load() }.start()
    }
}
