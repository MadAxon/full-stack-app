package com.finapp.feature.accounts

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val accountsFeatureModule = module {
    single<AccountsRepository> { KtorAccountsRepository(get()) }
    viewModelOf(::AccountsViewModel)
}
