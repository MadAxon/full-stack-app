package com.finapp

import android.app.Application
import com.finapp.core.di.appCoreModule
import com.finapp.core.di.appFeatureModules
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class FinAppApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@FinAppApplication)
            modules(listOf(appCoreModule) + appFeatureModules)
        }
    }
}
