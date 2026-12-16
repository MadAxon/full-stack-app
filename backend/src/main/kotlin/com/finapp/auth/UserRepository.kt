package com.finapp.auth

import java.util.UUID
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository

interface UserRepository : ListCrudRepository<UserEntity, UUID> {
    @Query("SELECT * FROM users WHERE LOWER(username) = LOWER(:username)")
    fun findByUsernameIgnoreCase(username: String): UserEntity?
}
