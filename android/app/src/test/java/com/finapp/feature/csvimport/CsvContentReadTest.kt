package com.finapp.feature.csvimport

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvContentReadTest {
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
