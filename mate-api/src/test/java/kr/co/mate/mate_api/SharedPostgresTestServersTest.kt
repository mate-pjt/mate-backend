package kr.co.mate.mate_api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.sql.DriverManager

/** JVM 공유 PostgreSQL이 Spring Context별 데이터 격리를 유지하는지 검증합니다. */
class SharedPostgresTestServersTest {
    /** 각 Context database가 같은 Flyway schema를 가지면서 데이터는 공유하지 않는지 확인합니다. */
    @Test
    fun `application databases share schema but isolate data`() {
        val first = SharedPostgresTestServers.application.createDatabase()
        try {
            DriverManager.getConnection(first.jdbcUrl, first.username, first.password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE TABLE mat83_isolation_probe (id INTEGER PRIMARY KEY)")
                }
            }

            val second = SharedPostgresTestServers.application.createDatabase()
            try {
                assertThat(first.jdbcUrl).isNotEqualTo(second.jdbcUrl)
                DriverManager.getConnection(first.jdbcUrl, first.username, first.password).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT to_regclass('public.mat83_isolation_probe') IS NOT NULL").use { result ->
                            assertThat(result.next()).isTrue()
                            assertThat(result.getBoolean(1)).isTrue()
                        }
                    }
                }
                DriverManager.getConnection(second.jdbcUrl, second.username, second.password).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT to_regclass('public.mat83_isolation_probe') IS NOT NULL").use { result ->
                            assertThat(result.next()).isTrue()
                            assertThat(result.getBoolean(1)).isFalse()
                        }
                        statement.executeQuery("SELECT COUNT(*) FROM flyway_schema_history").use { result ->
                            assertThat(result.next()).isTrue()
                            assertThat(result.getInt(1)).isPositive()
                        }
                    }
                }
            } finally {
                second.close()
            }
        } finally {
            first.close()
        }
    }
}
