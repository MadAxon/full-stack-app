package com.finapp.feature.csvimport

import io.ktor.client.request.forms.formData
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvContentReadTest {
    @Test
    fun `builds a valid single Content-Disposition header for uploaded file`() {
        val part = formData {
            append("file", byteArrayOf(1), csvFilePartHeaders("bank_transactions.csv", "text/csv"))
        }.single()
        val dispositionValues = part.headers.getAll(HttpHeaders.ContentDisposition).orEmpty()
        val wireDisposition = dispositionValues.joinToString("; ")
        val disposition = ContentDisposition.parse(wireDisposition)

        assertEquals("file", disposition.name)
        assertEquals("bank_transactions.csv", disposition.parameter(ContentDisposition.Parameters.FileName))
    }

    @Test
    fun `sanitizes uploaded filename for Content-Disposition`() {
        val part = formData {
            append("file", byteArrayOf(1), csvFilePartHeaders("bad\"name\r\n.csv", "text/csv"))
        }.single()
        val dispositionValues = part.headers.getAll(HttpHeaders.ContentDisposition).orEmpty()
        val disposition = ContentDisposition.parse(dispositionValues.joinToString("; "))

        assertEquals("badname.csv", disposition.parameter(ContentDisposition.Parameters.FileName))
    }

    @Test
    fun `accepts file exactly at maximum size`() {
        val expectedBytes = byteArrayOf(1, 2, 3, 4)

        val result = readCsvContent(
            openInputStream = { ByteArrayInputStream(expectedBytes) },
            maxBytes = expectedBytes.size
        )

        assertTrue(result is CsvContentReadResult.Success)
        assertArrayEquals(expectedBytes, (result as CsvContentReadResult.Success).bytes)
    }

    @Test
    fun `rejects content larger than maximum size`() {
        val result = readCsvContent(
            openInputStream = { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)) },
            maxBytes = 4
        )

        assertEquals(CsvContentReadResult.TooLarge, result)
    }

    @Test
    fun `returns unavailable when document provider returns null`() {
        val result = readCsvContent(openInputStream = { null }, maxBytes = 4)

        assertEquals(CsvContentReadResult.Unavailable, result)
    }

    @Test
    fun `returns unavailable when document provider throws`() {
        val result = readCsvContent(
            openInputStream = { throw IOException("Document unavailable") },
            maxBytes = 4
        )

        assertEquals(CsvContentReadResult.Unavailable, result)
    }

    @Test
    fun `does not consume more than one byte over configured maximum`() {
        var consumedBytes = 0
        val source = object : ByteArrayInputStream(ByteArray(20)) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                val readCount = super.read(bytes, offset, length)
                if (readCount > 0) consumedBytes += readCount
                return readCount
            }

            override fun read(): Int {
                val value = super.read()
                if (value >= 0) consumedBytes++
                return value
            }
        }

        val result = readCsvContent(openInputStream = { source }, maxBytes = 4)

        assertEquals(CsvContentReadResult.TooLarge, result)
        assertEquals(5, consumedBytes)
    }
}
