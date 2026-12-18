package com.finapp.core.preferences

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataStoreAppPreferencesRepositoryTest {
    @Test
    fun defaultsToEmulatorServerAndNoSession() = runTest {
        val repository = DataStoreAppPreferencesRepository(InMemoryPreferencesDataStore())
        val preferences = repository.preferencesFlow.first()

        assertEquals(DEFAULT_SERVER_URL, preferences.serverUrl)
        assertNull(preferences.authToken)
    }

    @Test
    fun savesAndClearsSessionWithoutChangingServer() = runTest {
        val repository = DataStoreAppPreferencesRepository(InMemoryPreferencesDataStore())
        repository.updateServerUrl("http://192.168.1.10:8080/")
        repository.saveSession("jwt", "demo", "Демо")

        val signedIn = repository.preferencesFlow.first()
        assertEquals("http://192.168.1.10:8080", signedIn.serverUrl)
        assertEquals("jwt", signedIn.authToken)
        assertEquals("demo", signedIn.currentUsername)
        assertEquals("Демо", signedIn.currentDisplayName)

        repository.clearAuthToken()
        val signedOut = repository.preferencesFlow.first()
        assertNull(signedOut.authToken)
        assertEquals("demo", signedOut.currentUsername)
    }
}
