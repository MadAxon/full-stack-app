package com.finapp.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

const val DEFAULT_SERVER_URL = "http://10.0.2.2:8080"

private val Context.appPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_preferences"
)

private object PreferenceKeys {
    val serverUrl = stringPreferencesKey("server_url")
    val authToken = stringPreferencesKey("auth_token")
    val currentUsername = stringPreferencesKey("current_username")
    val currentDisplayName = stringPreferencesKey("current_display_name")
}

data class AppPreferences(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val authToken: String? = null,
    val currentUsername: String? = null,
    val currentDisplayName: String? = null
)

interface AppPreferencesRepository {
    val preferencesFlow: Flow<AppPreferences>

    suspend fun updateServerUrl(serverUrl: String)

    suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String)

    suspend fun clearAuthToken()

    suspend fun clearSession()
}

class DataStoreAppPreferencesRepository internal constructor(private val dataStore: DataStore<Preferences>) :
    AppPreferencesRepository {
    constructor(context: Context) : this(context.applicationContext.appPreferencesDataStore)

    override val preferencesFlow: Flow<AppPreferences> = dataStore.data.map { preferences ->
        AppPreferences(
            serverUrl = preferences[PreferenceKeys.serverUrl] ?: DEFAULT_SERVER_URL,
            authToken = preferences[PreferenceKeys.authToken],
            currentUsername = preferences[PreferenceKeys.currentUsername],
            currentDisplayName = preferences[PreferenceKeys.currentDisplayName]
        )
    }

    override suspend fun updateServerUrl(serverUrl: String) {
        dataStore.edit { preferences ->
            preferences[PreferenceKeys.serverUrl] = serverUrl.trim().trimEnd('/')
        }
    }

    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) {
        dataStore.edit { preferences ->
            preferences[PreferenceKeys.authToken] = authToken
            preferences[PreferenceKeys.currentUsername] = currentUsername
            preferences[PreferenceKeys.currentDisplayName] = currentDisplayName
        }
    }

    override suspend fun clearAuthToken() {
        dataStore.edit { preferences ->
            preferences.remove(PreferenceKeys.authToken)
        }
    }

    override suspend fun clearSession() {
        dataStore.edit { preferences ->
            preferences.remove(PreferenceKeys.authToken)
            preferences.remove(PreferenceKeys.currentUsername)
            preferences.remove(PreferenceKeys.currentDisplayName)
        }
    }
}
