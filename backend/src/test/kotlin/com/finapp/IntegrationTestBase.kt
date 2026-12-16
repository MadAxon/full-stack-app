package com.finapp

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class IntegrationTestBase {
    private class TestPostgresContainer(image: String) : PostgreSQLContainer<TestPostgresContainer>(image)

    companion object {
        private val postgres =
            TestPostgresContainer("postgres:16-alpine")
                .withDatabaseName("finapp")
                .withUsername("finapp")
                .withPassword("finapp_dev_password")
                .apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun registerPostgresProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
        }
    }
}
