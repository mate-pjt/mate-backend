package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.OffsetDateTime
import java.util.UUID

class FinalizedCompanyMergeCleanupMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private val now = OffsetDateTime.parse("2026-09-10T00:00:00Z")

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(109)
        jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
        Flyway
            .configure()
            .dataSource(server.jdbcUrl, server.username, server.password)
            .locations("classpath:db/migration")
            .target("123")
            .load()
            .migrate()
    }

    @Test
    fun `성공 정리는 기존 job과 분리되고 잘못된 소유와 수명주기를 거부한다`() {
        val caseId = fixture("7200000001")
        val source = jdbc.queryForObject("SELECT source_company_id FROM company_merge_cases WHERE id=?", Long::class.java, caseId)!!
        val id =
            jdbc.queryForObject(
                "INSERT INTO company_merge_finalized_cleanup_jobs(case_id,source_company_id,state,attempt_count,next_attempt_at,created_at,updated_at) VALUES (?,?,'PENDING',0,?,?,?) RETURNING id",
                Long::class.java,
                caseId,
                source,
                now,
                now,
                now,
            )!!
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs", Int::class.java)).isZero()
        fails("UPDATE company_merge_finalized_cleanup_jobs SET next_attempt_at=NULL WHERE id=?", id)
        fails("UPDATE company_merge_finalized_cleanup_jobs SET attempt_count=-1 WHERE id=?", id)
        fails("UPDATE company_merge_finalized_cleanup_jobs SET state='PROCESSING' WHERE id=?", id)
        fails("UPDATE company_merge_finalized_cleanup_jobs SET state='RETRY_WAIT' WHERE id=?", id)
        fails("UPDATE company_merge_finalized_cleanup_jobs SET state='COMPLETED',completed_at=? WHERE id=?", now, id)
        fails(
            "INSERT INTO company_merge_finalized_cleanup_jobs(case_id,source_company_id,state,attempt_count,next_attempt_at,created_at,updated_at) VALUES (?,?,'PENDING',0,?,?,?)",
            caseId,
            source,
            now,
            now,
            now,
        )
        fails("DELETE FROM company_merge_cases WHERE id=?", caseId)
        jdbc.update(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='PROCESSING',attempt_count=1,next_attempt_at=NULL,lease_owner=?,lease_until=?,last_started_at=? WHERE id=?",
            UUID.randomUUID(),
            now.plusMinutes(5),
            now,
            id,
        )
        fails(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='COMPLETED',lease_owner=NULL,lease_until=NULL,completed_at=? WHERE id=?",
            now,
            id,
        )
        fails("UPDATE company_merge_finalized_cleanup_jobs SET last_failure_code='secret' WHERE id=?", id)
        jdbc.update("UPDATE company_merge_finalized_cleanup_jobs SET documents_scheduled_at=? WHERE id=?", now, id)
        jdbc.update(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='RETRY_WAIT',lease_owner=NULL,lease_until=NULL,last_failed_at=?,last_failure_code='DOCUMENTS_PENDING',next_attempt_at=? WHERE id=?",
            now,
            now.plusMinutes(1),
            id,
        )
        fails("UPDATE company_merge_finalized_cleanup_jobs SET next_attempt_at=last_failed_at WHERE id=?", id)
        jdbc.update(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='PROCESSING',attempt_count=2,next_attempt_at=NULL,lease_owner=?,lease_until=?,last_started_at=?,updated_at=? WHERE id=?",
            UUID.randomUUID(),
            now.plusMinutes(6),
            now.plusMinutes(1),
            now.plusMinutes(1),
            id,
        )
        jdbc.update(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='COMPLETED',lease_owner=NULL,lease_until=NULL,completed_at=?,updated_at=? WHERE id=?",
            now.plusMinutes(2),
            now.plusMinutes(2),
            id,
        )
        assertThat(
            jdbc.queryForObject("SELECT state FROM company_merge_finalized_cleanup_jobs WHERE id=?", String::class.java, id),
        ).isEqualTo("COMPLETED")
    }

    private fun fails(
        sql: String,
        vararg args: Any?,
    ) {
        assertThatThrownBy { jdbc.update(sql, *args) }.isInstanceOf(DataAccessException::class.java)
    }

    private fun fixture(
        number: String,
        requested: Boolean = false,
        inPlace: Boolean = false,
    ): Long {
        fun company(status: String): Long =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,verification_status,representative_name) VALUES ('CONSTRUCTION','migration',?,?,'대표자') RETURNING id",
                    Long::class.java,
                    number,
                    status,
                ),
            )

        fun member(companyId: Long): Pair<Long, Long> {
            val accountId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO accounts(email,name,status) VALUES (?,'migration','ACTIVE') RETURNING id",
                        Long::class.java,
                        "${UUID.randomUUID()}@example.com",
                    ),
                )
            val positionId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','사원') RETURNING id",
                        Long::class.java,
                        companyId,
                    ),
                )
            val memberId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO company_memberships(account_id,company_id,position_id,status,joined_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE',?,?,?) RETURNING id",
                        Long::class.java,
                        accountId,
                        companyId,
                        positionId,
                        now,
                        now,
                        now,
                    ),
                )
            return accountId to memberId
        }
        val target = company("LEGACY")
        val source = if (inPlace) target else company("UNVERIFIED")
        val actor = member(target)
        val sourceActor = if (inPlace) actor else member(source)
        jdbc
            .update(
                "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,?,?,?)",
                number,
                target,
                source
                    .takeUnless {
                        inPlace
                    },
                now,
                now,
            )
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,initiator_membership_id,revision,decision_due_at,manual_settings_decision,review_requested_by_account_id,review_requested_by_membership_id,review_requested_at,created_at,updated_at)
                VALUES (?,?,'REVIEW_PENDING',?,?,?,?,1,?,?,?,?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                number,
                if (inPlace) "IN_PLACE_MEMBER_REVIEW" else "CROSS_COMPANY",
                target,
                source,
                actor.first,
                actor.second,
                now.plusDays(7).takeUnless { inPlace },
                if (inPlace) "NOT_APPLICABLE" else "SKIP",
                sourceActor.first.takeIf {
                    requested
                },
                sourceActor.second.takeIf { requested },
                now.takeIf { requested },
                now,
                now,
            ),
        )
    }

    private companion object {
        val server = SharedPostgresTestServers.migration.container
    }
}
