package kr.co.mate.mate_api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.sql.DriverManager

/** Version snapshot 복제가 migration 이력과 테스트 데이터 격리를 함께 보존하는지 검증합니다. */
class SharedPostgresSnapshotMigrationTest {
    @Test
    fun `same version reset restores an immutable migration snapshot`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(15)
        connection().use { connection ->
            connection.createStatement().use { statement -> statement.execute("CREATE TABLE snapshot_probe(id BIGINT)") }
        }

        server.resetMigrationDatabase(15)

        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT MAX(version::INTEGER) FROM flyway_schema_history").use { result ->
                    assertThat(result.next()).isTrue()
                    assertThat(result.getInt(1)).isEqualTo(15)
                }
                statement.executeQuery("SELECT to_regclass('public.snapshot_probe')").use { result ->
                    assertThat(result.next()).isTrue()
                    assertThat(result.getString(1)).isNull()
                }
            }
        }
    }

    @Test
    fun `later version snapshot advances the shared builder without replaying earlier migrations`() {
        val server = SharedPostgresTestServers.migration

        server.resetMigrationDatabase(17)

        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT MAX(version::INTEGER) FROM flyway_schema_history").use { result ->
                    assertThat(result.next()).isTrue()
                    assertThat(result.getInt(1)).isEqualTo(17)
                }
            }
        }
    }

    private fun connection() =
        DriverManager.getConnection(
            SharedPostgresTestServers.migration.container.jdbcUrl,
            SharedPostgresTestServers.migration.container.username,
            SharedPostgresTestServers.migration.container.password,
        )
}
