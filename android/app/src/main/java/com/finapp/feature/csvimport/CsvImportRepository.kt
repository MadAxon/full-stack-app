package com.finapp.feature.csvimport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.ImportBatchDto
import com.finapp.core.network.dto.ImportCsvResponse
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.setBody
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

interface CsvImportRepository {
    suspend fun getAccounts(): ApiResult<List<AccountDto>>

    suspend fun getImportHistory(): ApiResult<List<ImportBatchDto>>

    suspend fun importCsv(accountId: String, uriString: String): ApiResult<ImportCsvResponse>
}

internal sealed interface CsvContentReadResult {
    data class Success(val bytes: ByteArray) : CsvContentReadResult

    data object TooLarge : CsvContentReadResult

    data object Unavailable : CsvContentReadResult
}

private sealed interface CsvDocumentResult {
    data class Available(val fileName: String, val contentType: String, val bytes: ByteArray) : CsvDocumentResult

    data object TooLarge : CsvDocumentResult

    data object Unavailable : CsvDocumentResult
}

internal const val CSV_MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024

internal fun readCsvContent(openInputStream: () -> InputStream?, maxBytes: Int): CsvContentReadResult {
    require(maxBytes >= 0)
    return try {
        val input = openInputStream() ?: return CsvContentReadResult.Unavailable
        input.use { CsvContentReadResult.Success(it.readBoundedBytes(maxBytes)) }
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: CsvFileTooLargeException) {
        CsvContentReadResult.TooLarge
    } catch (_: Exception) {
        CsvContentReadResult.Unavailable
    }
}

private class CsvFileTooLargeException : Exception()

private fun InputStream.readBoundedBytes(maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream(minOf(maxBytes, DEFAULT_BUFFER_SIZE))
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var totalBytesRead = 0

    while (true) {
        val allowedReadSize = minOf(buffer.size, maxBytes - totalBytesRead + 1)
        val bytesRead = read(buffer, 0, allowedReadSize)
        if (bytesRead < 0) return output.toByteArray()

        if (bytesRead == 0) {
            val nextByte = read()
            if (nextByte < 0) return output.toByteArray()
            if (totalBytesRead == maxBytes) throw CsvFileTooLargeException()
            output.write(nextByte)
            totalBytesRead++
        } else {
            if (bytesRead > maxBytes - totalBytesRead) throw CsvFileTooLargeException()
            output.write(buffer, 0, bytesRead)
            totalBytesRead += bytesRead
        }
    }
}

private const val DEFAULT_FILE_NAME = "statement.csv"

private fun ContentResolver.displayName(uri: Uri): String =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0) cursor.getString(nameColumn) else null
        } else {
            null
        }
    } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: DEFAULT_FILE_NAME

private fun ContentResolver.readCsvDocument(uri: Uri): CsvDocumentResult = try {
    when (
        val content = readCsvContent(
            openInputStream = { openInputStream(uri) },
            maxBytes = CSV_MAX_FILE_SIZE_BYTES
        )
    ) {
        CsvContentReadResult.TooLarge -> CsvDocumentResult.TooLarge
        CsvContentReadResult.Unavailable -> CsvDocumentResult.Unavailable
        is CsvContentReadResult.Success -> CsvDocumentResult.Available(
            fileName = displayName(uri),
            contentType = getType(uri) ?: "text/csv",
            bytes = content.bytes
        )
    }
} catch (exception: CancellationException) {
    throw exception
} catch (_: Exception) {
    CsvDocumentResult.Unavailable
}

class KtorCsvImportRepository(private val clientFactory: KtorClientFactory, context: Context) : CsvImportRepository {
    private val contentResolver: ContentResolver = context.contentResolver

    override suspend fun getAccounts(): ApiResult<List<AccountDto>> = when (
        val result = clientFactory.client.apiCall<AccountsResponse>(clientFactory.serializer()) {
            get("/api/v1/accounts")
        }
    ) {
        is ApiResult.Success -> ApiResult.Success(result.value.accounts)
        is ApiResult.Error -> result
    }

    override suspend fun getImportHistory(): ApiResult<List<ImportBatchDto>> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/imports")
        }

    override suspend fun importCsv(accountId: String, uriString: String): ApiResult<ImportCsvResponse> =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(uriString)
            when (val document = contentResolver.readCsvDocument(uri)) {
                CsvDocumentResult.TooLarge -> ApiResult.Error(code = CSV_IMPORT_FILE_TOO_LARGE, message = "")
                CsvDocumentResult.Unavailable -> ApiResult.Error(code = CSV_IMPORT_FILE_UNAVAILABLE, message = "")
                is CsvDocumentResult.Available -> uploadCsv(accountId, document)
            }
        }

    private suspend fun uploadCsv(accountId: String, file: CsvDocumentResult.Available): ApiResult<ImportCsvResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            clientFactory.request(
                path = "/api/v1/imports/csv",
                method = HttpMethod.Post,
                timeoutMillis = KtorClientFactory.CSV_REQUEST_TIMEOUT_MILLIS
            ) {
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append("accountId", accountId)
                            append(
                                "file",
                                file.bytes,
                                Headers.build {
                                    append(HttpHeaders.ContentType, file.contentType)
                                    append(
                                        HttpHeaders.ContentDisposition,
                                        "form-data; name=\"file\"; filename=\"${file.fileName.replace(
                                            Regex("[\\r\\n\"]"),
                                            ""
                                        )}\""
                                    )
                                }
                            )
                        }
                    )
                )
            }
        }
}

val csvImportFeatureModule = module {
    single<CsvImportRepository> { KtorCsvImportRepository(get(), get()) }
    viewModelOf(::CsvImportViewModel)
}
