package kr.co.mate.mate_api

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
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
                assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("15"))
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

        assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("17"))
    }

    @Test
    fun `default reset includes fractional latest and reuses uncontaminated version snapshots`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(130)
        assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("130"))
        assertThat(hasColumn("contract_method_grade")).isTrue()
        assertThat(hasColumn("contract_method_detail_source_version_at")).isFalse()

        server.resetMigrationDatabase()
        val latest = discoveredLatest()
        assertThat(latest).isGreaterThan(MigrationVersion.fromVersion("130"))
        assertThat(currentVersion()).isEqualTo(latest)
        assertThat(hasColumn("contract_method_detail_source_version_at")).isTrue()
        val snapshots = snapshotIdentities()
        connection().use { connection ->
            connection.createStatement().use { it.execute("CREATE TABLE fractional_snapshot_probe(id BIGINT)") }
        }

        server.resetMigrationDatabase(130)
        assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("130"))
        assertThat(hasColumn("contract_method_detail_source_version_at")).isFalse()
        assertProbeAbsent()
        server.resetMigrationDatabase()
        assertThat(currentVersion()).isEqualTo(latest)
        assertThat(hasColumn("contract_method_detail_source_version_at")).isTrue()
        assertProbeAbsent()
        assertThat(snapshotIdentities()).isEqualTo(snapshots)
    }

    @Test
    fun `integer zero and historical targets keep their public reset meaning`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(0)
        connection().use { connection ->
            connection.createStatement().use { statement ->
                val sql = "SELECT to_regclass('public.flyway_schema_history'), to_regclass('public.bid_notices')"
                statement.executeQuery(sql).use { rows ->
                    assertThat(rows.next()).isTrue()
                    assertThat(rows.getString(1)).isNull()
                    assertThat(rows.getString(2)).isNull()
                }
            }
        }
        server.resetMigrationDatabase(129)
        assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("129"))
        assertThat(hasColumn("contract_method_grade")).isFalse()
        server.resetMigrationDatabase(130)
        assertThat(currentVersion()).isEqualTo(MigrationVersion.fromVersion("130"))
        assertThat(hasColumn("contract_method_grade")).isTrue()
        assertThat(hasColumn("contract_method_detail_source_version_at")).isFalse()
    }

    private fun currentVersion(): MigrationVersion =
        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL").use { rows ->
                    buildList { while (rows.next()) add(MigrationVersion.fromVersion(rows.getString(1))) }.max()
                }
            }
        }

    private fun discoveredLatest(): MigrationVersion {
        val container = SharedPostgresTestServers.migration.container
        return Flyway
            .configure()
            .dataSource(container.jdbcUrl, container.username, container.password)
            .locations("classpath:db/migration")
            .load()
            .info()
            .all()
            .mapNotNull { it.version }
            .max()
    }

    private fun hasColumn(name: String): Boolean =
        connection().use { connection ->
            connection
                .prepareStatement(
                    "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'bid_notices' AND column_name = ?)",
                ).use { statement ->
                    statement.setString(1, name)
                    statement.executeQuery().use { rows ->
                        rows.next()
                        rows.getBoolean(1)
                    }
                }
        }

    private fun assertProbeAbsent() {
        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT to_regclass('public.fractional_snapshot_probe')").use { rows ->
                    assertThat(rows.next()).isTrue()
                    assertThat(rows.getString(1)).isNull()
                }
            }
        }
    }

    private fun snapshotIdentities(): Map<String, Long> =
        connection().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT datname, oid FROM pg_database WHERE datname LIKE 'mate_migration_snapshot_%'").use { rows ->
                    buildMap { while (rows.next()) put(rows.getString(1), rows.getLong(2)) }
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
