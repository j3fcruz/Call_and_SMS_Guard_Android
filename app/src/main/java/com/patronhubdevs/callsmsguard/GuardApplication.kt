package com.patronhubdevs.callsmsguard

import android.app.Application
import com.patronhubdevs.callsmsguard.di.AppContainer
import com.patronhubdevs.callsmsguard.platform.GuardGraph
import com.patronhubdevs.callsmsguard.platform.GuardGraphHolder
import com.patronhubdevs.callsmsguard.work.MaintenanceScheduler

class GuardApplication : Application(), GuardGraphHolder {
    lateinit var container: AppContainer
        private set

    override val graph: GuardGraph get() = container

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        MaintenanceScheduler.schedule(this)
    }
}
