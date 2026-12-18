package com.finapp.core.di

import com.finapp.core.network.KtorClientFactory
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.preferences.DataStoreAppPreferencesRepository
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val appCoreModule = module {
    single<AppPreferencesRepository> { DataStoreAppPreferencesRepository(androidContext()) }
    single { KtorClientFactory(get()) }
    single { get<KtorClientFactory>().client }
}
