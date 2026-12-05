package com.guochuang.fai

import android.app.Application
import com.guochuang.fai.data.local.AppDatabase
import com.guochuang.fai.data.local.PrefsManager
import com.guochuang.fai.sync.SyncWorker

class FaiApp : Application() {
    lateinit var db: AppDatabase
        private set
    lateinit var prefs: PrefsManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        db = AppDatabase.getInstance(this)
        prefs = PrefsManager(this)
        SyncWorker.schedulePeriodic(this)
    }

    companion object {
        lateinit var instance: FaiApp
            private set
    }
}
