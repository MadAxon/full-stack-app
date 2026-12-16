package com.finapp.csvimport

import java.util.UUID
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

@RestController
@RequestMapping("/api/v1/imports")
class CsvImportController(private val csvImportService: CsvImportService) {
    @PostMapping("/csv", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun importCsv(
        @AuthenticationPrincipal userId: UUID,
        @RequestParam("accountId") accountId: UUID,
        @RequestParam("file") file: MultipartFile
    ): ImportCsvResponse = csvImportService.importCsv(userId, accountId, file)

    @GetMapping
    fun getImportHistory(@AuthenticationPrincipal userId: UUID): List<ImportBatchDto> =
        csvImportService.getImportHistory(userId)
}
