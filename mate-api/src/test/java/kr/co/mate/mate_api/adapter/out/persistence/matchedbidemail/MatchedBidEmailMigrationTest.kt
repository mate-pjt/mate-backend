package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.OffsetDateTime
import java.util.UUID

class MatchedBidEmailMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private val now = OffsetDateTime.parse("2026-09-06T08:30:00+09:00")

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(104)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `V104에서 V108 적용은 기존 공개 시각을 보존하고 새 행에는 저장 시각 기본값을 준다`() {
        val old = notice()
        val oldTime = now.minusYears(1)
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", old, oldTime)
        migrate()
        assertThat(
            jdbc.queryForObject(
                "SELECT first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                OffsetDateTime::class.java,
                old,
            ),
        ).isEqualTo(oldTime)
        assertThat(
            jdbc.queryForObject(
                "SELECT published_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                OffsetDateTime::class.java,
                old,
            ),
        ).isEqualTo(oldTime)
        val fresh = notice()
        val before = requireNotNull(jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime::class.java))
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", fresh, oldTime)
        val available =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                    OffsetDateTime::class.java,
                    fresh,
                ),
            )
        assertThat(available.toInstant()).isAfterOrEqualTo(before.toInstant())
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?) ON CONFLICT DO NOTHING", old, now)
        assertThat(
            jdbc.queryForObject(
                "SELECT first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                OffsetDateTime::class.java,
                old,
            ),
        ).isEqualTo(oldTime)
        assertThat(migrate()).isZero()
        // 다른 기능의 이관 이력과 무관하게 V108이 성공적으로 한 번만 적용됐는지 확인한다.
        assertThat(
            jdbc.queryForList("SELECT success FROM flyway_schema_history WHERE version = '108'", Boolean::class.java),
        ).containsExactly(true)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_matched_bid_email_settings", Long::class.java)).isZero()
        assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE indexname LIKE 'idx_mbe_%'", String::class.java))
            .contains("idx_mbe_publication_window", "idx_mbe_job_retry", "idx_mbe_job_claim_lease", "idx_mbe_job_sending")
    }

    @Test
    fun `회차와 계정 작업 unique 및 공개행 FK가 중복과 미공개 후보를 거부한다`() {
        migrate()
        val campaign = campaign()
        assertIntegrity { campaign() }
        val owner = account()
        job(campaign, owner)
        assertIntegrity { job(campaign, owner) }
        val unpublished = notice()
        assertIntegrity { jdbc.update("INSERT INTO matched_bid_email_campaign_notices VALUES (?,?)", campaign, unpublished) }
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", unpublished, now)
        jdbc.update("INSERT INTO matched_bid_email_campaign_notices VALUES (?,?)", campaign, unpublished)
        assertIntegrity { jdbc.update("INSERT INTO matched_bid_email_campaign_notices VALUES (?,?)", campaign, unpublished) }
        assertIntegrity { jdbc.update("UPDATE matched_bid_email_campaigns SET window_start=window_end WHERE id=?", campaign) }
        assertIntegrity {
            jdbc.update(
                "UPDATE matched_bid_email_campaigns SET account_cursor=account_id_upper_bound+1 WHERE id=?",
                campaign,
            )
        }
    }

    @Test
    fun `domain의 모든 작업 상태는 저장 가능하며 claim과 terminal 필드 조합은 강제한다`() {
        migrate()
        val campaign = campaign()
        MatchedBidEmailJobStatus.entries.forEach { state ->
            val job = job(campaign, account())
            val terminal =
                state in
                    setOf(
                        MatchedBidEmailJobStatus.SENT,
                        MatchedBidEmailJobStatus.UNKNOWN,
                        MatchedBidEmailJobStatus.FAILED,
                        MatchedBidEmailJobStatus.INELIGIBLE,
                        MatchedBidEmailJobStatus.SKIPPED_EMPTY,
                        MatchedBidEmailJobStatus.EXPIRED,
                    )
            val tokenNeeded =
                state in
                    setOf(
                        MatchedBidEmailJobStatus.CLAIMED,
                        MatchedBidEmailJobStatus.SENDING,
                        MatchedBidEmailJobStatus.SENT,
                        MatchedBidEmailJobStatus.UNKNOWN,
                    )
            val attempted =
                state in
                    setOf(
                        MatchedBidEmailJobStatus.SENDING,
                        MatchedBidEmailJobStatus.SENT,
                        MatchedBidEmailJobStatus.UNKNOWN,
                        MatchedBidEmailJobStatus.RETRY_WAIT,
                    )
            jdbc.update(
                """
                UPDATE account_matched_bid_email_jobs SET status=?,filter_snapshot='{"schemaVersion":1}',recommendation_queried_at=?,
                    claim_token=?,claim_expires_at=?,attempt_count=?,next_attempt_at=?,completed_at=? WHERE id=?
                """.trimIndent(),
                state.name,
                now,
                if (tokenNeeded) UUID.randomUUID() else null,
                if (state == MatchedBidEmailJobStatus.CLAIMED) now.plusMinutes(1) else null,
                if (attempted) 1 else 0,
                if (state == MatchedBidEmailJobStatus.RETRY_WAIT) now.plusSeconds(30) else null,
                if (terminal) now else null,
                job,
            )
            if (tokenNeeded) assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET claim_token=NULL WHERE id=?", job) }
            if (terminal) assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET completed_at=NULL WHERE id=?", job) }
        }
        val pending = job(campaign, account())
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET status='READY' WHERE id=?", pending) }
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET attempt_count=4 WHERE id=?", pending) }
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET status='UNRECOGNIZED' WHERE id=?", pending) }
        assertIntegrity {
            jdbc.update(
                "UPDATE account_matched_bid_email_jobs SET filter_snapshot='{}',recommendation_queried_at=? WHERE id=?",
                now,
                pending,
            )
        }
    }

    @Test
    fun `UNKNOWN 작업의 늦은 성공 정리는 token 유지로 가능하고 RETRY_WAIT는3회를 초과하지 못한다`() {
        migrate()
        val id = job(campaign(), account())
        val token = UUID.randomUUID()
        jdbc.update(
            """
            UPDATE account_matched_bid_email_jobs SET status='SENDING', filter_snapshot='{"schemaVersion":1}', recommendation_queried_at=?,
                claim_token=?,attempt_count=1 WHERE id=?
            """.trimIndent(),
            now,
            token,
            id,
        )
        jdbc.update("UPDATE account_matched_bid_email_jobs SET status='UNKNOWN',completed_at=? WHERE id=?", now, id)
        jdbc.update("UPDATE account_matched_bid_email_jobs SET status='SENT' WHERE id=? AND claim_token=?", id, token)
        assertThat(
            jdbc.queryForObject("SELECT status FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, id),
        ).isEqualTo("SENT")
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET claim_expires_at=? WHERE id=?", now.plusMinutes(1), id) }
        val retry =
            job(
                requireNotNull(
                    jdbc.queryForObject("SELECT campaign_id FROM account_matched_bid_email_jobs WHERE id=?", Long::class.java, id),
                ),
                account(),
            )
        jdbc.update(
            """
            UPDATE account_matched_bid_email_jobs SET status='RETRY_WAIT',filter_snapshot='{"schemaVersion":1}',recommendation_queried_at=?,
                attempt_count=2,next_attempt_at=? WHERE id=?
            """.trimIndent(),
            now,
            now.plusMinutes(2),
            retry,
        )
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET attempt_count=3 WHERE id=?", retry) }
    }

    @Test
    fun `시도번호 token 결과시각과 내용 snapshot 제약은 접수 여부 기록을 보존한다`() {
        migrate()
        val campaign = campaign()
        MatchedBidEmailSendOutcome.entries.forEach { outcome ->
            val id = job(campaign, account())
            attempt(id, 1, UUID.randomUUID())
            jdbc.update("UPDATE matched_bid_email_attempts SET status=?,finished_at=? WHERE job_id=?", outcome.name, now, id)
            assertIntegrity { jdbc.update("UPDATE matched_bid_email_attempts SET finished_at=NULL WHERE job_id=?", id) }
        }
        val id = job(campaign, account())
        val token = UUID.randomUUID()
        attempt(id, 1, token)
        assertIntegrity { attempt(id, 1, UUID.randomUUID()) }
        assertIntegrity { attempt(id, 2, token) }
        assertIntegrity { attempt(id, 4, UUID.randomUUID()) }
        assertIntegrity {
            jdbc.update("UPDATE matched_bid_email_attempts SET recipient_email=? WHERE job_id=?", "a@example.com\r\nBcc: b@example.com", id)
        }
        assertIntegrity {
            jdbc.update(
                "UPDATE matched_bid_email_attempts SET payload_snapshot='{" + "\"schemaVersion\":1,\"cards\":[]}' WHERE job_id=?",
                id,
            )
        }
        assertIntegrity { jdbc.update("UPDATE matched_bid_email_attempts SET payload_snapshot='{}' WHERE job_id=?", id) }
    }

    @Test
    fun `공고 카드 snapshot은 분류 배열과 version이 필요하고 작업 공고 중복을 거부한다`() {
        migrate()
        val job = job(campaign(), account())
        val notice = notice()
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", notice, now)
        jdbc.update(
            """INSERT INTO account_matched_bid_email_items VALUES (?, ?, '{"schemaVersion":1,"classifications":[]}')""",
            job,
            notice,
        )
        assertIntegrity {
            jdbc.update(
                """INSERT INTO account_matched_bid_email_items VALUES (?, ?, '{"schemaVersion":1,"classifications":[]}')""",
                job,
                notice,
            )
        }
        listOf(
            "{}",
            "[]",
            "null",
            """{"schemaVersion":2,"classifications":[]}""",
            """{"schemaVersion":1,"classifications":{}}""",
        ).forEach { invalid ->
            assertIntegrity {
                jdbc.update(
                    "UPDATE account_matched_bid_email_items SET notice_snapshot=?::jsonb WHERE job_id=?",
                    invalid,
                    job,
                )
            }
        }
    }

    @Test
    fun `재확보에는 token과 유효 lease가 함께 필요하고 외부 시도중에는 완료시각을 두지 않는다`() {
        migrate()
        val job = job(campaign(), account())
        val token = UUID.randomUUID()
        jdbc.update(
            """UPDATE account_matched_bid_email_jobs SET status='READY',filter_snapshot='{"schemaVersion":1}',recommendation_queried_at=? WHERE id=?""",
            now,
            job,
        )
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET status='CLAIMED',claim_token=? WHERE id=?", token, job) }
        assertIntegrity {
            jdbc.update(
                "UPDATE account_matched_bid_email_jobs SET status='CLAIMED',claim_token=?,claim_expires_at=? WHERE id=?",
                token,
                now,
                job,
            )
        }
        jdbc.update(
            "UPDATE account_matched_bid_email_jobs SET status='CLAIMED',claim_token=?,claim_expires_at=? WHERE id=?",
            token,
            now.plusMinutes(1),
            job,
        )
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET status='SENDING',attempt_count=1 WHERE id=?", job) }
        jdbc.update("UPDATE account_matched_bid_email_jobs SET status='SENDING',attempt_count=1,claim_expires_at=NULL WHERE id=?", job)
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET completed_at=? WHERE id=?", now, job) }
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET attempt_count=0 WHERE id=?", job) }
        assertIntegrity { jdbc.update("UPDATE account_matched_bid_email_jobs SET status='RETRY_WAIT',claim_token=NULL WHERE id=?", job) }
        attempt(job, 1, token)
        assertIntegrity { jdbc.update("UPDATE matched_bid_email_attempts SET finished_at=? WHERE job_id=?", now, job) }
    }

    private fun migrate(): Int =
        Flyway
            .configure()
            .dataSource(
                jdbc.dataSource,
            ).locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("108"))
            .load()
            .migrate()
            .migrationsExecuted

    private fun notice(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES (?, '00', '격리 검증 공고', 'CONSTRUCTION', 'NORMAL') RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString().take(20),
            ),
        )

    private fun account(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            ),
        )

    private fun campaign(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO matched_bid_email_campaigns(delivery_date,window_start,window_end,prepared_at,account_id_upper_bound) VALUES ('2026-09-06',?,?,?,1000000) RETURNING id",
                Long::class.java,
                now.minusDays(1),
                now,
                now,
            ),
        )

    private fun job(
        campaign: Long,
        owner: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,created_at,updated_at) VALUES (?,?,?,?) RETURNING id",
                Long::class.java,
                campaign,
                owner,
                now,
                now,
            ),
        )

    private fun attempt(
        job: Long,
        number: Int,
        token: UUID,
    ) {
        jdbc.update(
            """
            INSERT INTO matched_bid_email_attempts(job_id,attempt_no,token,recipient_email,payload_snapshot,started_at)
            VALUES (?,?,?,'safe@example.com','{"schemaVersion":1,"cards":[{"title":"격리 검증"}]}',?)
            """.trimIndent(),
            job,
            number,
            token,
            now,
        )
    }

    private fun assertIntegrity(block: () -> Unit) {
        assertThatThrownBy { block() }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
