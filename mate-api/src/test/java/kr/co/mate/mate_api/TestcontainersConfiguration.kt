package kr.co.mate.mate_api

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {
    /** Spring Context마다 독립된 PostgreSQL 데이터베이스를 발급합니다. */
    @Bean(destroyMethod = "close")
    fun isolatedPostgresDatabase(): IsolatedPostgresTestDatabase = SharedPostgresTestServers.application.createDatabase()

    /** 발급된 데이터베이스를 Spring JDBC 자동 설정에 연결합니다. */
    @Bean
    fun postgresConnectionDetails(database: IsolatedPostgresTestDatabase): JdbcConnectionDetails =
        object : JdbcConnectionDetails {
            override fun getUsername(): String = database.username

            override fun getPassword(): String = database.password

            override fun getJdbcUrl(): String = database.jdbcUrl
        }
}
