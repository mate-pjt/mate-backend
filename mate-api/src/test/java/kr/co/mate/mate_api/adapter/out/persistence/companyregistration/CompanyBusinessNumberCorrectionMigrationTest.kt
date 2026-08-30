package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime
import java.util.UUID

/** V98이 과거 등록 번호를 보존하면서 현재 회사 번호만 바로잡을 수 있게 하는지 검증한다. */
@Testcontainers
class CompanyBusinessNumberCorrectionMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(96)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `V98은 등록 당시 번호를 그대로 두고 같은 회사의 현재 번호 변경을 허용한다`() {
        val companyId = insertPastRegistration()
        val before = registrationRecord()

        jdbc.update(
            "UPDATE business_identities SET unverified_company_id = NULL, updated_at = ? WHERE business_number = ?",
            NOW.plusSeconds(1),
            OLD_NUMBER,
        )
        assertThatThrownBy {
            jdbc.update("UPDATE companies SET business_number = ? WHERE id = ?", NEW_NUMBER, companyId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        migrateToV98()

        assertThat(registrationRecord()).isEqualTo(before)
        assertThat(
            jdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?",
                String::class.java,
                "fk_unverified_company_registration_requests_company",
            ),
        ).isEqualTo("FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT")

        assertThat(jdbc.update("UPDATE companies SET business_number = ? WHERE id = ?", NEW_NUMBER, companyId))
            .isEqualTo(1)
        assertThat(registrationRecord()["business_number"]).isEqualTo(OLD_NUMBER)
    }

    private fun insertPastRegistration(): Long {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('v97@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type,company_name,business_number,verification_status,created_at,updated_at)
                    VALUES ('CLIENT','과거 등록 회사',?,'UNVERIFIED',?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    OLD_NUMBER,
                    NOW,
                    NOW,
                ),
            )
        val positionId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_positions(company_id,type,name,version,created_at,updated_at)
                    VALUES (?,'REPRESENTATIVE','대표자',1,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    NOW,
                    NOW,
                ),
            )
        val membershipId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_memberships
                        (account_id,company_id,position_id,status,version,joined_at,created_at,updated_at)
                    VALUES (?,?,?,'ACTIVE',1,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    accountId,
                    companyId,
                    positionId,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number,status,unverified_company_id,created_at,updated_at)
            VALUES (?,'UNVERIFIED',?,?,?)
            """.trimIndent(),
            OLD_NUMBER,
            companyId,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO account_business_connections
                (id,account_id,business_number,status,source,connected_at,claimed_at,created_at,updated_at)
            VALUES (?,?,?,'CLAIMED','NUMBER_ONLY',?,?,?,?)
            """.trimIndent(),
            CONNECTION_ID,
            accountId,
            OLD_NUMBER,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO unverified_company_registration_requests
                (account_id,idempotency_key,request_digest,connection_id,business_number,
                 company_id,membership_id,created_at,completed_at)
            VALUES (?,?,?,?,?,?,?,?,?)
            """.trimIndent(),
            accountId,
            IDEMPOTENCY_KEY,
            "a".repeat(64),
            CONNECTION_ID,
            OLD_NUMBER,
            companyId,
            membershipId,
            NOW,
            NOW,
        )
        return companyId
    }

    private fun registrationRecord(): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT account_id,idempotency_key,request_digest,connection_id,business_number,
                   company_id,membership_id,created_at,completed_at
            FROM unverified_company_registration_requests
            """.trimIndent(),
        )

    private fun migrateToV98() {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("98"))
            .load()
            .migrate()
    }

    private companion object {
        const val OLD_NUMBER = "1234567890"
        const val NEW_NUMBER = "0987654321"
        val CONNECTION_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000097")
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("20000000-0000-0000-0000-000000000097")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T00:00:00Z")
    }
}
