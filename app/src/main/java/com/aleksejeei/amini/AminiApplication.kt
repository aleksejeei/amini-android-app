package com.aleksejeei.amini

import android.app.Application
import com.aleksejeei.amini.di.AppContainer

class AminiApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.startBackgroundSynchronization()
    }
}
