package com.finapp.core.di

import com.finapp.core.network.KtorClientFactory
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.preferences.DataStoreAppPreferencesRepository
import com.finapp.feature.accounts.accountsFeatureModule
import com.finapp.feature.auth.AuthRepository
import com.finapp.feature.auth.AuthViewModel
import com.finapp.feature.auth.KtorAuthRepository
import com.finapp.feature.budgets.budgetsFeatureModule
import com.finapp.feature.csvimport.csvImportFeatureModule
import com.finapp.feature.report.reportFeatureModule
import com.finapp.feature.settings.settingsFeatureModule
import com.finapp.feature.transactions.transactionsFeatureModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appCoreModule = module {
    single<AppPreferencesRepository> { DataStoreAppPreferencesRepository(androidContext()) }
    single { KtorClientFactory(get()) }
    single { get<KtorClientFactory>().client }
    single<AuthRepository> { KtorAuthRepository(get()) }
    viewModelOf(::AuthViewModel)
}

val appFeatureModules =
    listOf(
        accountsFeatureModule,
        transactionsFeatureModule,
        csvImportFeatureModule,
        budgetsFeatureModule,
        reportFeatureModule,
        settingsFeatureModule
    )
