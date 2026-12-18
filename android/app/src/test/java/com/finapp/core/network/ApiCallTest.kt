package com.finapp.core.network

import com.finapp.core.network.dto.LoginRequest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiCallTest {
    @Test
    fun mapsContractErrorMessageAndCode() = runBlocking {
        val preferences = TestNetworkPreferences()
        val engine = MockEngine {
            respond(
                content = """{"code":"INVALID_CREDENTIALS","message":"Invalid password"}""",
                status = io.ktor.http.HttpStatusCode.Unauthorized,
                headers = io.ktor.http.headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val factory = KtorClientFactory(preferences, engine)

        val result = factory.client.apiCall<String>(factory.serializer()) {
            post("/api/v1/auth/login") {
                header(HttpHeaders.ContentType, "application/json")
                setBody(factory.serializer().encodeToString(LoginRequest("demo", "wrong")))
            }
        }

        assertEquals(
            ApiResult.Error(
                code = "INVALID_CREDENTIALS",
                message = "Invalid password",
                httpStatus = 401
            ),
            result
        )
        assertNull(preferences.current.authToken)
        factory.client.close()
    }
}
