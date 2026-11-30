package com.example.airgesture

import android.app.Application
import com.example.airgesture.service.TrackingStateBus

class AirGestureApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        TrackingStateBus.init(this)
    }
}
