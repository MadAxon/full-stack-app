package com.finapp.account

import jakarta.validation.Valid
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController(private val accountService: AccountService) {
    @GetMapping
    fun getAccounts(@AuthenticationPrincipal userId: UUID): AccountsListResponse = accountService.getAccounts(userId)

    @PostMapping
    fun createAccount(
        @AuthenticationPrincipal userId: UUID,
        @Valid @RequestBody request: CreateAccountRequest
    ): ResponseEntity<AccountDto> =
        ResponseEntity.status(HttpStatus.CREATED).body(accountService.createAccount(userId, request))

    @PutMapping("/{id}")
    fun updateAccount(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdateAccountRequest
    ): AccountDto = accountService.updateAccount(userId, id, request)

    @DeleteMapping("/{id}")
    fun deleteAccount(@AuthenticationPrincipal userId: UUID, @PathVariable id: UUID): ResponseEntity<Void> {
        accountService.deleteAccount(userId, id)
        return ResponseEntity.noContent().build()
    }
}
