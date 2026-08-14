package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class AccountBusinessConnectionMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()
            .also { it.clean() }
            .migrate()
    }

    @Test
    fun `V48은 번호-only connection request context enrichment schema와 active account unique index를 만든다`() {
        val tables =
            jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                String::class.java,
            )
        assertThat(tables).contains(
            "business_identities",
            "account_business_connections",
            "account_business_connection_requests",
            "account_business_connection_filter_contexts",
            "account_business_connection_enrichment_jobs",
        )
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'account_business_connections'",
                String::class.java,
            ),
        ).contains("uq_account_business_connections_active_account")
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'account_business_connection_enrichment_jobs'",
                String::class.java,
            ),
        ).contains(
            "idx_account_business_connection_enrichment_jobs_due",
            "idx_account_business_connection_enrichment_jobs_stale_lease",
        )
    }

    @Test
    fun `네 번째 만료 회수의 PROCESSING_TIMEOUT은 허용하고 알 수 없는 failure category는 거부한다`() {
        val fixture = insertActiveConnection()
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_enrichment_jobs
                (id, connection_id, status, attempt_count, next_attempt_at, lease_owner, lease_until,
                 last_attempt_started_at, last_failure_category, completed_at, created_at, updated_at)
            VALUES (?, ?, 'FAILED', 4, NULL, NULL, NULL, ?, 'PROCESSING_TIMEOUT', ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            fixture.connectionId,
            NOW.plusSeconds(1),
            NOW.plusSeconds(2),
            NOW,
            NOW.plusSeconds(2),
        )
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_failure_category FROM account_business_connection_enrichment_jobs WHERE connection_id = ?",
                String::class.java,
                fixture.connectionId,
            ),
        ).isEqualTo("PROCESSING_TIMEOUT")

        val second = insertActiveConnection("1111111119")
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO account_business_connection_enrichment_jobs
                    (id, connection_id, status, attempt_count, next_attempt_at, lease_owner, lease_until,
                     last_attempt_started_at, last_failure_category, completed_at, created_at, updated_at)
                VALUES (?, ?, 'FAILED', 4, NULL, NULL, NULL, ?, 'RAW_EXTERNAL_ERROR', ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                second.connectionId,
                NOW.plusSeconds(1),
                NOW.plusSeconds(2),
                NOW,
                NOW.plusSeconds(2),
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertActiveConnection(businessNumber: String = "1234567891"): Fixture {
        val accountId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "migration-${UUID.randomUUID()}@example.com",
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO business_identities (business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            """.trimIndent(),
            businessNumber,
            NOW,
            NOW,
        )
        val connectionId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            businessNumber,
            NOW,
            NOW,
            NOW,
        )
        return Fixture(connectionId)
    }

    private data class Fixture(
        val connectionId: UUID,
    )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2020-08-13T01:00:00Z")

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}
