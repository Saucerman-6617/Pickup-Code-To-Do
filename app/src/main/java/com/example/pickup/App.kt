package com.example.pickup

import android.app.Application
import com.example.pickup.work.CleanupWorker

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CleanupWorker.schedule(this)
    }
}
