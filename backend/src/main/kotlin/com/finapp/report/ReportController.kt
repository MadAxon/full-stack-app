package com.finapp.report

import java.util.UUID
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/reports")
class ReportController(private val monthlyReportService: MonthlyReportService) {
    @GetMapping("/monthly")
    fun getMonthlyReport(
        @AuthenticationPrincipal userId: UUID,
        @RequestParam(required = false) month: String?,
        @RequestParam(required = false) accountId: UUID?
    ): MonthlyReportResponse = monthlyReportService.getMonthlyReport(userId, month, accountId)
}
